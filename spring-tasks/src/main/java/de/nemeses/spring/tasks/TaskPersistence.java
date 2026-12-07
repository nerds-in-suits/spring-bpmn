package de.nemeses.spring.tasks;

import java.util.Date;
import java.util.OptionalLong;

/**
 * Stores tasks and hands due ones to the workers of the {@link TaskService}.
 * A task is due once its earliest execution has come; a task without earliest execution is stored but not executed.
 * A task may instead wait for an event ({@link #persistWaiting}): it is stored without earliest execution and becomes
 * due with the current date as earliest execution when that event is delivered ({@link #deliver}).
 * Events carry only their name, no data.
 * A task handed out by {@link #next()} is removed when the worker reports it as completed or failed; failed tasks are
 * not retried, their {@link TaskImplementation} handles the failure ({@link TaskImplementation#failed}).
 */
public interface TaskPersistence {

    /**
     * Persists the given task for execution.
     * @param beanName the TaskImplementation bean name to execute.
     * @param payload optional additional payload (preferably as Json string).
     * @param earliestExecution the earliest execution time, the current time to execute it right away, or
     *        <code>null</code> to store it without executing it; a backend that cannot hold a task back without
     *        execution time rejects <code>null</code> with {@link UnsupportedOperationException}.
     */
    void persist(String beanName, String payload, Date earliestExecution);

    /**
     * Like {@link #persist(String, String, Date)}, with a key by which the task can be removed
     * ({@link #remove(String, String)}).
     * The default ignores the key, for backends that cannot remove tasks.
     * @param beanName the TaskImplementation bean name to execute.
     * @param payload optional additional payload (preferably as Json string).
     * @param earliestExecution the earliest execution time.
     * @param key the key of the task, <code>null</code> for none; several tasks may have the same key.
     */
    default void persist(final String beanName, final String payload, final Date earliestExecution,
            final String key) {
        this.persist(beanName, payload, earliestExecution);
    }

    /**
     * Removes all tasks of the given bean name and key that no worker has claimed yet.
     * @param beanName the TaskImplementation bean name of the tasks.
     * @param key the key the tasks were persisted with.
     * @return the number of removed tasks.
     * @throws UnsupportedOperationException if the backend cannot remove tasks (the default).
     */
    default int remove(final String beanName, final String key) {
        throw new UnsupportedOperationException("Cannot remove tasks " + beanName + " with key " + key);
    }

    /**
     * Persists the given task waiting for an event; it is not executed before that event is delivered.
     * @param beanName the TaskImplementation bean name to execute.
     * @param payload optional additional payload (preferably as Json string).
     * @param event the name of the event the task waits for.
     * @throws UnsupportedOperationException if the backend cannot hold a task back until an event is delivered.
     */
    void persistWaiting(String beanName, String payload, String event);

    /**
     * Like {@link #persistWaiting(String, String, String)}, with a key by which the task can be removed
     * ({@link #remove(String, String)}).
     * The default ignores the key, for backends that cannot remove tasks.
     * @param beanName the TaskImplementation bean name to execute.
     * @param payload optional additional payload (preferably as Json string).
     * @param event the name of the event the task waits for.
     * @param key the key of the task, <code>null</code> for none; several tasks may have the same key.
     * @throws UnsupportedOperationException if the backend cannot hold a task back until an event is delivered.
     */
    default void persistWaiting(final String beanName, final String payload, final String event, final String key) {
        this.persistWaiting(beanName, payload, event);
    }

    /**
     * Delivers an event: every stored task waiting for it that has no earliest execution yet gets the current date as
     * earliest execution and so becomes due.
     * Tasks that are already due or handed out are left untouched, so delivering an event twice does not execute a
     * task twice; tasks waiting for other events stay waiting.
     * @param event the name of the delivered event.
     * @return the number of tasks made due, <code>0</code> if no task waits for the event.
     * @throws UnsupportedOperationException if the backend cannot hold a task back until an event is delivered.
     */
    int deliver(String event);

    /**
     * Queries this {@link TaskPersistence} for the next Task due for execution.
     * This call blocks until a Task is due for execution.
     * @return the next task.
     * @throws InterruptedException if the current {@link Thread} got interrupted while waiting for the next task.
     */
    TaskInfo next() throws InterruptedException;

    /**
     * Counts the tasks that are due but not yet handed out to a worker.
     * @return the number of due tasks, empty if the backend cannot count them (the default).
     */
    default OptionalLong countDue() {
        return OptionalLong.empty();
    }

    interface TaskInfo {
        String beanName();
        String payload();
        Date earliestExecution();

        /**
         * @return the name of the event the task waited for, <code>null</code> if it did not wait for an event.
         */
        String waitingFor();

        /**
         * Callback to mark the Task as completed; removes it.
         */
        void complete();

        /**
         * Callback to mark the Task as failed; removes it without retry.
         * @param error the causing exception.
         */
        void fail(Exception error);
    }
}
