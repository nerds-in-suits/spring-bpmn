package de.nemeses.spring.tasks.jpa;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.List;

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
        LoggerFactory.getLogger(this.getClass()).debug("Persisting task {}", beanName);
        this.entityManager.persist(new TaskEntity(beanName, payload, earliestExecution));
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
                    entity.getExecution()));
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

        JpaTaskInfo(final Long id, final String task, final String data, final Date due) {
            this.id = id;
            this.task = task;
            this.data = data;
            this.due = due;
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
