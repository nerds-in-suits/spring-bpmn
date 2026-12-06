package de.nemeses.spring.bpmn;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import de.nemeses.spring.tasks.TaskPersistence;

/**
 * Records persisted tasks instead of storing them; delivering an event only sets the earliest execution of the
 * recorded tasks waiting for it.
 */
public class RecordingTaskPersistence implements TaskPersistence {

    private final List<Recorded> persisted = Collections.synchronizedList(new ArrayList<>());

    @Override
    public void persist(final String beanName, final String payload, final Date earliestExecution) {
        this.persist(beanName, payload, earliestExecution, null);
    }

    @Override
    public void persist(final String beanName, final String payload, final Date earliestExecution,
            final String key) {
        this.persisted.add(new Recorded(beanName, payload, earliestExecution, key, null));
    }

    @Override
    public int remove(final String beanName, final String key) {
        final int before = this.persisted.size();
        this.persisted.removeIf(task -> task.beanName().equals(beanName) && key.equals(task.key()));
        return before - this.persisted.size();
    }

    @Override
    public void persistWaiting(final String beanName, final String payload, final String event) {
        this.persistWaiting(beanName, payload, event, null);
    }

    @Override
    public void persistWaiting(final String beanName, final String payload, final String event, final String key) {
        this.persisted.add(new Recorded(beanName, payload, null, key, event));
    }

    /**
     * Recorded tasks are never executed, so delivering an event only sets the earliest execution of the tasks waiting
     * for it that have none yet.
     */
    @Override
    public int deliver(final String event) {
        synchronized (this.persisted) {
            int delivered = 0;
            for (int i = 0; i < this.persisted.size(); i++) {
                final Recorded task = this.persisted.get(i);
                if (event.equals(task.waitingFor()) && task.earliestExecution() == null) {
                    this.persisted.set(i, new Recorded(task.beanName(), task.payload(), new Date(), task.key(),
                            task.waitingFor()));
                    delivered++;
                }
            }
            return delivered;
        }
    }

    @Override
    public TaskInfo next() throws InterruptedException {
        // Recorded tasks are never delivered: block the TaskService worker until it is interrupted on shutdown.
        new CountDownLatch(1).await();
        throw new InterruptedException("Tasks are only recorded.");
    }

    public List<Recorded> persisted() {
        return this.persisted;
    }

    /**
     * A recorded task.
     *
     * @param beanName the task bean name
     * @param payload the serialized payload
     * @param earliestExecution the earliest execution time
     * @param key the key to remove the task by
     * @param waitingFor the event the task waits for, {@code null} for none
     */
    public record Recorded(String beanName, String payload, Date earliestExecution, String key, String waitingFor) {
    }
}
