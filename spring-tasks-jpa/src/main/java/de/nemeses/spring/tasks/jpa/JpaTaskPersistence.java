package de.nemeses.spring.tasks.jpa;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.OptionalLong;

import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import de.nemeses.spring.tasks.TaskPersistence;
import jakarta.annotation.PostConstruct;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

/**
 * {@link TaskPersistence} backed by table {@code spring_tasks} ({@link TaskEntity}).
 * On startup it registers itself as {@link TaskInstanceEntity} and takes that id, from a database sequence, as its
 * instance id.
 * {@link #next()} claims up to {@code spring.tasks.jpa.max-results} of the oldest due tasks at once (pessimistic lock,
 * {@code running_on} set to the instance id) and serves them from memory; while none is due it polls the database
 * every second.
 * A task is due if its {@code execution} is not in the future and it is not claimed ({@code running_on} null); a task
 * with {@code execution} null is never claimed.
 * A task waiting for an event is stored with {@code execution} null and the event name in {@code waiting_for};
 * {@link #deliver(String)} sets {@code execution} to the current date on all unclaimed tasks waiting for that event
 * whose {@code execution} is still null in one update statement, joining the caller's transaction or starting one.
 * {@link #remove(String, String)} deletes the unclaimed tasks of a key in one statement, joining the caller's
 * transaction or starting one.
 * {@link TaskInfo#complete()} and {@link TaskInfo#fail(Exception)} delete the task; failed tasks are not retried.
 */
public class JpaTaskPersistence implements TaskPersistence {
    private static final long POLL_INTERVAL_MILLIS = 1000L;

    private final EntityManager entityManager;
    private final TransactionTemplate transactions;
    private final int maxResults;
    /** Already claimed tasks that are served without querying the database. */
    private final Deque<TaskInfo> buffer;
    /** Id of the {@link TaskInstanceEntity} of this persistence, the claim owner of its tasks. */
    private volatile Long instance;

    JpaTaskPersistence(final EntityManager entityManager, final TransactionTemplate transactions,
            final int maxResults) {
        this.entityManager = entityManager;
        this.transactions = transactions;
        this.maxResults = maxResults;
        this.buffer = new ArrayDeque<>(maxResults);
    }

    /**
     * Registers this persistence as {@link TaskInstanceEntity} and keeps its id as instance id.
     */
    @PostConstruct
    void register() {
        this.instance = this.transactions.execute(_ -> {
            final TaskInstanceEntity registered = new TaskInstanceEntity(new Date());
            this.entityManager.persist(registered);
            return registered.getId();
        });
        LoggerFactory.getLogger(this.getClass()).info("Claiming tasks as instance {}.", this.instance);
    }

    /**
     * @return the instance id written to {@code running_on} of the claimed tasks.
     */
    Long instanceId() {
        return this.instance;
    }

    @Override
    @Transactional
    public void persist(final String beanName, final String payload, final Date earliestExecution) {
        this.persist(beanName, payload, earliestExecution, null);
    }

    @Override
    @Transactional
    public void persist(final String beanName, final String payload, final Date earliestExecution,
            final String key) {
        LoggerFactory.getLogger(this.getClass()).debug("Persisting task {} with key {}", beanName, key);
        this.entityManager.persist(new TaskEntity(beanName, payload, earliestExecution, null, key));
    }

    @Override
    public int remove(final String beanName, final String key) {
        final Integer removed = this.transactions.execute(_ -> this.entityManager
                .createQuery("delete from TaskEntity t where t.beanName = :beanName and t.taskKey = :key"
                        + " and t.runningOn is null")
                .setParameter("beanName", beanName)
                .setParameter("key", key)
                .executeUpdate());
        LoggerFactory.getLogger(this.getClass()).debug("Removed {} tasks {} with key {}", removed, beanName, key);
        return removed == null ? 0 : removed;
    }

    @Override
    @Transactional
    public void persistWaiting(final String beanName, final String payload, final String event) {
        this.persistWaiting(beanName, payload, event, null);
    }

    @Override
    @Transactional
    public void persistWaiting(final String beanName, final String payload, final String event, final String key) {
        LoggerFactory.getLogger(this.getClass()).debug("Persisting task {} waiting for event {} with key {}",
                beanName, event, key);
        this.entityManager.persist(new TaskEntity(beanName, payload, null, event, key));
    }

    @Override
    public int deliver(final String event) {
        final Integer delivered = this.transactions.execute(_ -> this.entityManager
                .createQuery("update TaskEntity t set t.execution = :now where t.waitingFor = :event"
                        + " and t.execution is null and t.runningOn is null")
                .setParameter("now", new Date())
                .setParameter("event", event)
                .executeUpdate());
        LoggerFactory.getLogger(this.getClass()).debug("Event {} made {} tasks due", event, delivered);
        return delivered == null ? 0 : delivered;
    }

    @Override
    public TaskInfo next() throws InterruptedException {
        while (true) {
            final TaskInfo task = this.pollBuffered();
            if (task != null) {
                return task;
            }
            Thread.sleep(JpaTaskPersistence.POLL_INTERVAL_MILLIS);
        }
    }

    /**
     * Counts the due tasks of table {@code spring_tasks}; claimed tasks are not counted, even if they still wait in
     * memory for a worker.
     */
    @Override
    public OptionalLong countDue() {
        return OptionalLong.of(this.entityManager
                .createQuery("select count(t) from TaskEntity t where t.runningOn is null"
                        + " and t.execution is not null and t.execution <= :now", Long.class)
                .setParameter("now", new Date())
                .getSingleResult());
    }

    /**
     * Serves the next task from the in-memory list; queries the database only if that list is empty.
     * @return the next task or <code>null</code> if none is due.
     */
    private synchronized TaskInfo pollBuffered() {
        if (this.buffer.isEmpty()) {
            final List<TaskInfo> claimed = this.transactions.execute(_ -> this.claimNext());
            if (claimed != null) {
                this.buffer.addAll(claimed);
            }
        }
        return this.buffer.poll();
    }

    /**
     * Claims up to the configured number of the oldest due tasks by setting their {@code running_on} to the
     * instance id.
     * @return the claimed tasks, empty if none is due.
     */
    private List<TaskInfo> claimNext() {
        final List<TaskEntity> due = this.entityManager
                .createQuery("select t from TaskEntity t where t.runningOn is null"
                        + " and t.execution is not null and t.execution <= :now"
                        + " order by t.execution asc, t.id asc", TaskEntity.class)
                .setParameter("now", new Date())
                .setMaxResults(this.maxResults)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList();
        final List<TaskInfo> claimed = new ArrayList<>(due.size());
        for (final TaskEntity entity : due) {
            entity.setRunningOn(this.instance);
            claimed.add(new JpaTaskInfo(entity.getId(), entity.getBeanName(), entity.getPayload(),
                    entity.getExecution(), entity.getWaitingFor()));
        }
        return claimed;
    }

    /**
     * Deletes a finished task.
     */
    private void remove(final Long id) {
        this.transactions.executeWithoutResult(_ -> {
            final TaskEntity entity = this.entityManager.find(TaskEntity.class, id);
            if (entity != null) {
                this.entityManager.remove(entity);
            }
        });
    }

    private final class JpaTaskInfo implements TaskInfo {
        private final Long id;
        private final String task;
        private final String data;
        private final Date due;
        private final String event;

        JpaTaskInfo(final Long id, final String task, final String data, final Date due, final String event) {
            this.id = id;
            this.task = task;
            this.data = data;
            this.due = due;
            this.event = event;
        }

        @Override
        public String waitingFor() {
            return this.event;
        }

        @Override
        public String beanName() {
            return this.task;
        }

        @Override
        public String payload() {
            return this.data;
        }

        @Override
        public Date earliestExecution() {
            return this.due;
        }

        @Override
        public void complete() {
            JpaTaskPersistence.this.remove(this.id);
        }

        @Override
        public void fail(final Exception error) {
            JpaTaskPersistence.this.remove(this.id);
        }
    }
}
