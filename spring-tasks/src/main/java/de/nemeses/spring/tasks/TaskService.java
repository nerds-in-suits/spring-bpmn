package de.nemeses.spring.tasks;

import java.util.Arrays;
import java.util.Date;
import java.util.OptionalLong;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.BeanNotOfRequiredTypeException;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.context.SmartLifecycle;

/**
 * Schedules tasks and executes them.
 * On application start a pool of {@code spring.tasks.pool-size} worker threads (default 10) is started;
 * with a pool size of <code>0</code> no worker is started and tasks are only scheduled.
 * Each worker repeatedly takes the next due task from the {@link TaskPersistence}, executes it with the
 * {@link TaskImplementation} bean of the task's bean name and reports the outcome via
 * {@link TaskPersistence.TaskInfo#complete()} or, after {@link TaskImplementation#failed(Object, Exception)} handled
 * the failure, {@link TaskPersistence.TaskInfo#fail(Exception)}; either removes the task, failed tasks are not retried.
 * A task may also wait for an event ({@link #waitFor(String, Object, String)}); it is executed like any other task
 * once that event is delivered ({@link #deliver(String)}), events carry only their name.
 * The workers are interrupted and awaited when the application context stops.
 * All settings are bound from {@link TaskProperties}.
 * <p>
 * Registered by {@link TaskConfiguration}.
 * The {@link TaskImplementation} beans are looked up by name in the bean factory each time a task is scheduled or
 * executed, not injected, so a task implementation may itself depend on this service.
 */
public class TaskService implements SmartLifecycle {

    private final TaskPersistence persistence;
    private final ListableBeanFactory beanFactory;
    private final TaskProperties properties;
    private boolean running;
    private ExecutorService workers;

    TaskService(final TaskPersistence persistence, final ListableBeanFactory beanFactory,
            final TaskProperties properties) {
        this.persistence = persistence;
        LoggerFactory.getLogger(this.getClass()).info("Using task persistence {}.", persistence);
        this.beanFactory = beanFactory;
        LoggerFactory.getLogger(this.getClass()).debug("Registered tasks: {}",
            Arrays.asList(beanFactory.getBeanNamesForType(TaskImplementation.class, true, false)));
        this.properties = properties;
    }

    /**
     * Schedules a task for immediate execution.
     *
     * @param beanName the bean name of the {@link TaskImplementation}
     * @param payload the payload, serialized by that implementation
     * @throws IllegalArgumentException if there is no bean of that name or it is no {@link TaskImplementation}
     */
    public void trigger(final String beanName, final Object payload) {
        this.schedule(beanName, payload, new Date());
    }

    /**
     * Schedules a task.
     *
     * @param beanName the bean name of the {@link TaskImplementation}
     * @param payload the payload, serialized by that implementation
     * @param earliestExecution the earliest time to execute the task; a time in the past executes it right away
     * @throws IllegalArgumentException if there is no bean of that name or it is no {@link TaskImplementation}, or if
     *         the earliest execution is <code>null</code> (use {@link #trigger(String, Object)} for immediately)
     */
    public void schedule(final String beanName, final Object payload, final Date earliestExecution) {
        this.schedule(beanName, payload, earliestExecution, null);
    }

    /**
     * Schedules a task with a key, by which it can be removed ({@link #remove(String, String)}) if the
     * {@link TaskPersistence} supports it; otherwise the key is ignored.
     *
     * @param beanName the bean name of the {@link TaskImplementation}
     * @param payload the payload, serialized by that implementation
     * @param earliestExecution the earliest time to execute the task; a time in the past executes it right away
     * @param key the key of the task, <code>null</code> for none; several tasks may have the same key
     * @throws IllegalArgumentException if there is no bean of that name or it is no {@link TaskImplementation}, or if
     *         the earliest execution is <code>null</code>
     */
    public void schedule(final String beanName, final Object payload, final Date earliestExecution,
            final String key) {
        if (earliestExecution == null) {
            throw new IllegalArgumentException("No earliest execution given for task '" + beanName + "'.");
        }
        final String serializedPayload = this.taskImplementation(beanName).serializePayloadObj(payload);
        this.persistence.persist(beanName, serializedPayload, earliestExecution, key);
    }

    /**
     * Removes all tasks of a bean name and key that no worker has claimed yet.
     *
     * @param beanName the bean name of the {@link TaskImplementation}
     * @param key the key the tasks were scheduled with
     * @return the number of removed tasks
     * @throws UnsupportedOperationException if the {@link TaskPersistence} cannot remove tasks
     */
    public int remove(final String beanName, final String key) {
        return this.persistence.remove(beanName, key);
    }

    /**
     * Stores a task that waits for an event; it is executed once the event is delivered via {@link #deliver(String)}.
     *
     * @param beanName the bean name of the {@link TaskImplementation}
     * @param payload the payload, serialized by that implementation
     * @param event the name of the event the task waits for
     * @throws IllegalArgumentException if the event name is blank, or if there is no bean of that name or it is no
     *         {@link TaskImplementation}
     * @throws UnsupportedOperationException if the {@link TaskPersistence} cannot hold a task back until an event
     */
    public void waitFor(final String beanName, final Object payload, final String event) {
        TaskService.requireEvent(event);
        final String serializedPayload = this.taskImplementation(beanName).serializePayloadObj(payload);
        this.persistence.persistWaiting(beanName, serializedPayload, event);
    }

    /**
     * Stores a task that waits for an event with a key, by which it can be removed ({@link #remove(String, String)})
     * if the {@link TaskPersistence} supports it; otherwise the key is ignored.
     *
     * @param beanName the bean name of the {@link TaskImplementation}
     * @param payload the payload, serialized by that implementation
     * @param event the name of the event the task waits for
     * @param key the key of the task, <code>null</code> for none; several tasks may have the same key
     * @throws IllegalArgumentException if the event name is blank, or if there is no bean of that name or it is no
     *         {@link TaskImplementation}
     * @throws UnsupportedOperationException if the {@link TaskPersistence} cannot hold a task back until an event
     */
    public void waitFor(final String beanName, final Object payload, final String event, final String key) {
        TaskService.requireEvent(event);
        final String serializedPayload = this.taskImplementation(beanName).serializePayloadObj(payload);
        this.persistence.persistWaiting(beanName, serializedPayload, event, key);
    }

    /**
     * Delivers an event: every task waiting for it and not yet due becomes due now.
     * Delivering an event twice does not execute a task twice; tasks waiting for other events stay waiting.
     *
     * @param event the name of the event
     * @return the number of tasks made due, <code>0</code> if no task waits for the event
     * @throws IllegalArgumentException if the event name is blank
     * @throws UnsupportedOperationException if the {@link TaskPersistence} cannot hold a task back until an event
     */
    public int deliver(final String event) {
        TaskService.requireEvent(event);
        return this.persistence.deliver(event);
    }

    /**
     * Counts the tasks that are due but not yet handed out to a worker.
     *
     * @return the number of due tasks, empty if the {@link TaskPersistence} cannot count them
     */
    public OptionalLong countDue() {
        return this.persistence.countDue();
    }

    /**
     * Starts the worker threads, none if the pool size is <code>0</code>.
     */
    @Override
    public synchronized void start() {
        if (this.running) {
            return;
        }
        this.running = true;
        final int poolSize = this.properties.poolSize();
        LoggerFactory.getLogger(this.getClass()).info("Starting {} task worker threads.", poolSize);
        if (poolSize == 0) {
            return;
        }
        this.workers = Executors.newFixedThreadPool(poolSize,
            Thread.ofPlatform().name("spring-tasks-worker-", 1).factory());
        for (int i = 0; i < poolSize; i++) {
            this.workers.execute(this::work);
        }
    }

    /**
     * Interrupts the worker threads and waits for them to terminate.
     */
    @Override
    public synchronized void stop() {
        if (!this.running) {
            return;
        }
        this.running = false;
        if (this.workers == null) {
            return;
        }
        try {
            LoggerFactory.getLogger(this.getClass()).info("Stopping task worker threads.");
            this.workers.shutdownNow();
            if (!this.workers.awaitTermination(this.properties.shutdownTimeout().toMillis(), TimeUnit.MILLISECONDS)) {
                LoggerFactory.getLogger(this.getClass()).warn("Task worker threads did not terminate within {}.",
                    this.properties.shutdownTimeout());
            }
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        this.workers = null;
    }

    @Override
    public synchronized boolean isRunning() {
        return this.running;
    }

    /**
     * Worker loop: executes tasks until the thread is interrupted.
     * {@link #execute(TaskPersistence.TaskInfo)} handles and reports every failure of the task itself, so a
     * {@link RuntimeException} caught here always comes from {@link TaskPersistence#next()}.
     */
    @SuppressWarnings({"checkstyle:IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private void work() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                final TaskPersistence.TaskInfo info = this.persistence.next();
                this.execute(info);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (final RuntimeException e) {
                LoggerFactory.getLogger(this.getClass()).error("Failed to retrieve the next task.", e);
                this.pause();
            }
        }
        LoggerFactory.getLogger(this.getClass()).info("Task worker stopped.");
    }

    /**
     * Executes the task and reports its outcome. Never throws: every exception of the task is logged as error, handed
     * to {@link TaskImplementation#failed(Object, Exception)} and reported via
     * {@link TaskPersistence.TaskInfo#fail(Exception)}; failures to handle or report are logged.
     * A task whose implementation cannot be looked up is only logged and reported.
     */
    @SuppressWarnings({"checkstyle:IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private void execute(final TaskPersistence.TaskInfo info) {
        TaskImplementation<?> implementation = null;
        try {
            LoggerFactory.getLogger(this.getClass()).debug("Executing task {}.", info.beanName());
            implementation = this.taskImplementation(info.beanName());
            implementation.executeSerialized(info.payload());
            this.report(info, null);
        } catch (final Exception e) {
            LoggerFactory.getLogger(this.getClass()).error("Task {} failed.", info.beanName(), e);
            if (implementation != null) {
                this.handleFailure(implementation, info, e);
            }
            this.report(info, e);
        }
    }

    /**
     * Lets the task implementation handle the failure of its task. Never throws, failures are logged.
     */
    @SuppressWarnings({"checkstyle:IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private void handleFailure(final TaskImplementation<?> implementation, final TaskPersistence.TaskInfo info,
            final Exception error) {
        try {
            implementation.failedSerialized(info.payload(), error);
        } catch (final RuntimeException e) {
            LoggerFactory.getLogger(this.getClass()).error("Failed to handle the failure of task {}.",
                info.beanName(), e);
        }
    }

    /**
     * Reports the outcome of a task. Never throws, failures are logged.
     */
    @SuppressWarnings({"checkstyle:IllegalCatch", "PMD.AvoidCatchingGenericException"})
    private void report(final TaskPersistence.TaskInfo info, final Exception error) {
        try {
            if (error == null) {
                info.complete();
            } else {
                info.fail(error);
            }
        } catch (final RuntimeException e) {
            LoggerFactory.getLogger(this.getClass()).error("Failed to report the outcome of task {}.",
                info.beanName(), e);
        }
    }

    /**
     * Pauses for {@code spring.tasks.error-backoff}; an interrupt ends the pause and is kept as interrupt flag,
     * which ends the worker loop.
     */
    private void pause() {
        try {
            Thread.sleep(this.properties.errorBackoff());
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * @throws IllegalArgumentException if the event name is blank
     */
    private static void requireEvent(final String event) {
        if (event == null || event.isBlank()) {
            throw new IllegalArgumentException("No event name given.");
        }
    }

    /**
     * Looks up the task implementation in the bean factory.
     *
     * @throws IllegalArgumentException if there is no bean of that name or it is no {@link TaskImplementation}
     */
    private TaskImplementation<?> taskImplementation(final String beanName) {
        try {
            return this.beanFactory.getBean(beanName, TaskImplementation.class);
        } catch (final NoSuchBeanDefinitionException e) {
            throw new IllegalArgumentException("No task implementation registered for bean name '" + beanName + "'.",
                e);
        } catch (final BeanNotOfRequiredTypeException e) {
            throw new IllegalArgumentException("Bean '" + beanName + "' is no task implementation.", e);
        }
    }
}
