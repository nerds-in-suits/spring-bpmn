package de.nemeses.spring.tasks;

import java.util.Date;

/**
 * Stores tasks and hands due ones to the workers of the {@link TaskService}.
 * A task is due once its earliest execution has come; a task without earliest execution is stored but not executed.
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
     * Queries this {@link TaskPersistence} for the next Task due for execution.
     * This call blocks until a Task is due for execution.
     * @return the next task.
     * @throws InterruptedException if the current {@link Thread} got interrupted while waiting for the next task.
     */
    TaskInfo next() throws InterruptedException;

    interface TaskInfo {
        String beanName();
        String payload();
        Date earliestExecution();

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
