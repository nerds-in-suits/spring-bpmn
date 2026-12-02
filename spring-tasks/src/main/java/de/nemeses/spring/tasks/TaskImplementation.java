package de.nemeses.spring.tasks;

/**
 * A task type, registered as Spring bean and referenced by its bean name.
 * <p>
 * A task is executed once: after {@link #execute(Object)} returned or threw, the {@link TaskPersistence} removes it.
 * A failed task is not retried by the backend; {@link #failed(Object, Exception)} lets the implementation handle the
 * failure, for example by recording it or by scheduling a new task with the {@link TaskService}.
 */
public interface TaskImplementation<T> {

    void execute(T payload) throws TaskException;

    /**
     * Deserializes the given payload and executes this task with it.
     * @param serializedPayload the payload as returned by {@link #serializePayload(Object)}.
     * @throws TaskException if the execution failed.
     */
    default void executeSerialized(final String serializedPayload) throws TaskException {
        this.execute(this.deserializePayload(serializedPayload));
    }

    /**
     * Handles the failure of a task of this type.
     * The {@link TaskService} calls it after it logged the exception and before it reports the task as failed
     * ({@link TaskPersistence.TaskInfo#fail(Exception)}), which removes the task.
     * The implementation may schedule a new task, e.g. a retry, with the {@link TaskService}; the failed task itself is
     * removed in any case, also if this method throws, which is only logged.
     * The default does nothing, so the failure is only logged.
     * @param payload the payload of the failed task.
     * @param error the exception the execution threw.
     */
    default void failed(final T payload, final Exception error) {
        // nothing to do: the TaskService has logged the error
    }

    /**
     * Deserializes the given payload and handles the failure of this task with it ({@link #failed(Object, Exception)}).
     * @param serializedPayload the payload as returned by {@link #serializePayload(Object)}.
     * @param error the exception the execution threw.
     */
    default void failedSerialized(final String serializedPayload, final Exception error) {
        this.failed(this.deserializePayload(serializedPayload), error);
    }

    @SuppressWarnings("unchecked")
    default String serializePayloadObj(final Object payload) {
        return this.serializePayload((T) payload);
    }

    String serializePayload(T payload);

    T deserializePayload(String serializedPayload);
}
