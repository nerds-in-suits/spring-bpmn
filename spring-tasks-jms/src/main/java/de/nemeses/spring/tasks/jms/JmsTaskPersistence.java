package de.nemeses.spring.tasks.jms;

import java.util.Date;

import org.slf4j.LoggerFactory;

import de.nemeses.spring.tasks.TaskPersistence;
import jakarta.annotation.PreDestroy;
import jakarta.jms.Connection;
import jakarta.jms.ConnectionFactory;
import jakarta.jms.JMSException;
import jakarta.jms.Message;
import jakarta.jms.MessageConsumer;
import jakarta.jms.MessageProducer;
import jakarta.jms.Session;
import jakarta.jms.TextMessage;

/**
 * {@link TaskPersistence} backed by a JMS queue.
 * Tasks are sent as text messages, the earliest execution time is mapped to the JMS 2.0 delivery delay
 * (<code>JMSDeliveryTime</code>).
 * A queue cannot hold a message back without delivery time, so tasks without earliest execution are rejected.
 * For the same reason, and because a sent message cannot be updated, tasks waiting for an event and delivering events
 * are rejected with {@link UnsupportedOperationException}; received tasks never waited for an event.
 * A sent message cannot be removed either, so the key of a task is ignored and removing tasks is rejected with
 * {@link UnsupportedOperationException}.
 * Received tasks are acknowledged, and so removed, on {@link TaskInfo#complete()} and on
 * {@link TaskInfo#fail(Exception)}; failed tasks are not redelivered.
 */
public class JmsTaskPersistence implements TaskPersistence {

    static final String PROPERTY_BEAN_NAME = "beanName";
    static final String PROPERTY_EARLIEST_EXECUTION = "earliestExecution";

    private static final long POLL_TIMEOUT_MILLIS = 500;

    private final ConnectionFactory connectionFactory;
    private final String queueName;
    private Connection sharedConnection;

    JmsTaskPersistence(final ConnectionFactory connectionFactory, final String queueName) {
        this.connectionFactory = connectionFactory;
        this.queueName = queueName;
    }

    /**
     * {@inheritDoc}
     * @throws UnsupportedOperationException if the earliest execution is <code>null</code>.
     */
    @Override
    public void persist(final String beanName, final String payload, final Date earliestExecution) {
        if (earliestExecution == null) {
            throw new UnsupportedOperationException("JMS cannot hold back task " + beanName + " without execution time");
        }
        try (Session session = this.openConnection().createSession(Session.AUTO_ACKNOWLEDGE);
                MessageProducer producer = session.createProducer(session.createQueue(this.queueName))) {
            final TextMessage message = session.createTextMessage(payload);
            message.setStringProperty(PROPERTY_BEAN_NAME, beanName);
            message.setLongProperty(PROPERTY_EARLIEST_EXECUTION, earliestExecution.getTime());
            final long delay = earliestExecution.getTime() - System.currentTimeMillis();
            if (delay > 0) {
                producer.setDeliveryDelay(delay);
            }
            producer.send(message);
        } catch (final JMSException e) {
            throw new JmsTaskException("Failed to send task " + beanName + " to JMS queue " + this.queueName, e);
        }
    }

    /**
     * Not supported: a JMS queue cannot hold a message back until an event is delivered.
     * @throws UnsupportedOperationException always.
     */
    @Override
    public void persistWaiting(final String beanName, final String payload, final String event) {
        throw new UnsupportedOperationException("JMS cannot hold back task " + beanName + " until event " + event);
    }

    /**
     * Not supported: JMS holds no tasks waiting for an event.
     * @throws UnsupportedOperationException always.
     */
    @Override
    public int deliver(final String event) {
        throw new UnsupportedOperationException("JMS cannot deliver event " + event + " to waiting tasks");
    }

    /**
     * Not supported: a sent JMS message cannot be removed.
     * @throws UnsupportedOperationException always.
     */
    @Override
    public int remove(final String beanName, final String key) {
        throw new UnsupportedOperationException("JMS cannot remove tasks " + beanName + " with key " + key);
    }

    @Override
    @SuppressWarnings("PMD.CloseResource")
    public TaskInfo next() throws InterruptedException {
        Session session = null;
        try {
            session = this.openConnection().createSession(Session.CLIENT_ACKNOWLEDGE);
            final MessageConsumer consumer = session.createConsumer(session.createQueue(this.queueName));
            while (!Thread.currentThread().isInterrupted()) {
                final Message message = consumer.receive(POLL_TIMEOUT_MILLIS);
                if (message instanceof TextMessage text) {
                    return new JmsTaskInfo(session, text);
                }
                if (message != null) {
                    LoggerFactory.getLogger(JmsTaskPersistence.class)
                        .warn("Ignoring unsupported JMS message {}", message.getJMSMessageID());
                    message.acknowledge();
                }
            }
            closeQuietly(session);
            throw new InterruptedException("Interrupted while waiting for the next task");
        } catch (final JMSException e) {
            closeQuietly(session);
            if (isInterruption(e)) {
                Thread.currentThread().interrupt();
                final InterruptedException interruption =
                    new InterruptedException("Interrupted while waiting for the next task");
                interruption.initCause(e);
                throw interruption;
            }
            throw new JmsTaskException("Failed to receive task from JMS queue " + this.queueName, e);
        }
    }

    private static boolean isInterruption(final Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current instanceof InterruptedException) {
                return true;
            }
        }
        return false;
    }

    private void closeQuietly(final Session session) {
        if (session != null) {
            try {
                session.close();
            } catch (final JMSException e) {
                LoggerFactory.getLogger(JmsTaskPersistence.class).warn("Failed to close JMS session", e);
            }
        }
    }

    @SuppressWarnings("PMD.CloseResource")
    private synchronized Connection openConnection() throws JMSException {
        if (this.sharedConnection == null) {
            final Connection created = this.connectionFactory.createConnection();
            created.start();
            this.sharedConnection = created;
        }
        return this.sharedConnection;
    }

    /**
     * Closes the shared JMS connection on bean destruction.
     */
    @PreDestroy
    synchronized void shutdown() {
        if (this.sharedConnection != null) {
            try {
                this.sharedConnection.close();
            } catch (final JMSException e) {
                LoggerFactory.getLogger(JmsTaskPersistence.class).warn("Failed to close JMS connection", e);
            }
            this.sharedConnection = null;
        }
    }

    /**
     * {@link TaskInfo} of a received JMS message, owning the session the message was received with.
     */
    private final class JmsTaskInfo implements TaskInfo {

        private final Session session;
        private final TextMessage message;
        private final String name;
        private final String body;
        private final Date notBefore;

        JmsTaskInfo(final Session session, final TextMessage message) throws JMSException {
            this.session = session;
            this.message = message;
            this.name = message.getStringProperty(PROPERTY_BEAN_NAME);
            this.body = message.getText();
            this.notBefore = message.propertyExists(PROPERTY_EARLIEST_EXECUTION)
                ? new Date(message.getLongProperty(PROPERTY_EARLIEST_EXECUTION)) : null;
        }

        @Override
        public String beanName() {
            return this.name;
        }

        @Override
        public String payload() {
            return this.body;
        }

        @Override
        public Date earliestExecution() {
            return this.notBefore;
        }

        /**
         * @return always <code>null</code>, tasks waiting for an event are rejected.
         */
        @Override
        public String waitingFor() {
            return null;
        }

        @Override
        public void complete() {
            try {
                this.message.acknowledge();
                this.session.close();
            } catch (final JMSException e) {
                throw new JmsTaskException("Failed to acknowledge task " + this.name, e);
            }
        }

        @Override
        public void fail(final Exception error) {
            try {
                this.message.acknowledge();
                this.session.close();
            } catch (final JMSException e) {
                throw new JmsTaskException("Failed to acknowledge failed task " + this.name, e);
            }
        }
    }
}
