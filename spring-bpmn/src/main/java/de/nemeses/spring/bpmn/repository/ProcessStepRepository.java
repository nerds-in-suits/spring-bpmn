package de.nemeses.spring.bpmn.repository;

import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * Stores the {@link ProcessStep}s of process instances. Steps are never deleted.
 */
public interface ProcessStepRepository {

    /**
     * Persists a new pending step. The repository assigns its id and start date (now).
     *
     * @param instanceId the id of the owning process instance
     * @param nodeId the id of the flow node to execute
     * @param incomingFlowId the id of the sequence flow the step arrived on, {@code null} for a start event
     * @param parentStepId the id of the step of the embedded sub-process the new step runs in, {@code null} at the
     *            top level of the process
     * @return the persisted step
     * @throws NoSuchProcessInstanceException if no instance with that id exists
     */
    default ProcessStep create(final UUID instanceId, final String nodeId, final String incomingFlowId,
            final UUID parentStepId) throws NoSuchProcessInstanceException {
        return this.create(instanceId, nodeId, incomingFlowId, parentStepId, null, null);
    }

    /**
     * Persists a new pending step with loop data ({@link ProcessStep#loopCounter()}, {@link ProcessStep#loopItem()}).
     * The repository assigns its id and start date (now).
     *
     * @param instanceId the id of the owning process instance
     * @param nodeId the id of the flow node to execute
     * @param incomingFlowId the id of the sequence flow the step arrived on, {@code null} for a start event
     * @param parentStepId the id of the parent step (embedded sub-process or multi-instance activity), {@code null}
     *            at the top level of the process
     * @param loopCounter the loop counter, may be {@code null}
     * @param loopItem the loop item, may be {@code null}; must be serializable by the repository (the JPA repository
     *            stores it as JSON)
     * @return the persisted step
     * @throws NoSuchProcessInstanceException if no instance with that id exists
     */
    ProcessStep create(UUID instanceId, String nodeId, String incomingFlowId, UUID parentStepId, Integer loopCounter,
            Object loopItem) throws NoSuchProcessInstanceException;

    /**
     * Sets the loop data of a step, e.g. of a multi-instance activity once its instances are created.
     *
     * @param id the id of the step
     * @param loopCounter the new {@link ProcessStep#loopCounter()}
     * @param loopItem the new {@link ProcessStep#loopItem()}
     * @throws NoSuchProcessStepException if no step with that id exists
     */
    void updateLoop(UUID id, Integer loopCounter, Object loopItem) throws NoSuchProcessStepException;

    /**
     * @param id the id of the step
     * @return the stored step
     * @throws NoSuchProcessStepException if no step with that id exists
     */
    ProcessStep retrieve(UUID id) throws NoSuchProcessStepException;

    /**
     * Reads the pending steps from the store, so steps completed by a transaction that committed after they were
     * read before are not returned.
     *
     * @param instanceId the id of the process instance
     * @param nodeId the id of the flow node
     * @return the pending steps of the instance at that node, oldest first
     */
    List<ProcessStep> pending(UUID instanceId, String nodeId);

    /**
     * Reads all pending steps of an instance from the store, like {@link #pending(UUID, String)}, e.g. to decide
     * whether a token can still arrive at the join of an inclusive gateway.
     *
     * @param instanceId the id of the process instance
     * @return the pending steps of the instance at all nodes and in all scopes, oldest first
     */
    List<ProcessStep> pending(UUID instanceId);

    /**
     * Reads the steps that ran or run inside an embedded sub-process from the store, like {@link #pending}.
     *
     * @param parentStepId the id of the step of the sub-process
     * @return the steps whose {@link ProcessStep#parentStepId()} is that id (pending and completed)
     */
    Collection<ProcessStep> children(UUID parentStepId);

    /**
     * @param instanceId the id of the process instance
     * @return the number of pending steps of the instance
     */
    long countPending(UUID instanceId);

    /**
     * Lists the pending steps of running instances at given flow nodes, across all instances, one page at a time,
     * e.g. the open user tasks. A step matches if its instance was started from the definition version of one of the
     * filters and its node id is one of the node ids of that filter. Steps with the same sort value are ordered by
     * start date, then by id, so the pages are stable.
     *
     * @param nodes the definition versions and their node ids; empty matches no step
     * @param sort the sort order
     * @param ascending {@code true} ascending, {@code false} descending (also for the ties)
     * @param offset the number of matching steps to skip, not negative
     * @param limit the maximum number of steps to return, positive
     * @return the page and the total number of matching steps
     */
    ProcessStepPage queryPending(Collection<DefinitionNodes> nodes, ProcessStepSort sort, boolean ascending,
            int offset, int limit);

    /**
     * Completes steps by setting their end date.
     *
     * @param ids the ids of the steps
     * @param endDate the time the steps were completed
     * @throws NoSuchProcessStepException if one of the steps does not exist
     */
    void complete(Collection<UUID> ids, Date endDate) throws NoSuchProcessStepException;

    /**
     * Marks pending steps as joined by a {@code complexGateway} by setting their {@link ProcessStep#joinDate()}; they
     * stay pending until the reset of the gateway completes them.
     *
     * @param ids the ids of the steps
     * @param joinDate the time the steps were joined
     * @throws NoSuchProcessStepException if one of the steps does not exist
     */
    void join(Collection<UUID> ids, Date joinDate) throws NoSuchProcessStepException;

    /**
     * Records a failed execution of a step ({@link ProcessStep#errorDate()}, {@link ProcessStep#errorMessage()},
     * {@link ProcessStep#errorStackTrace()}), replacing an earlier failure. It is called after the transaction of the
     * failed execution was rolled back, or, without stack trace, in the transaction that interrupts the step, e.g. by
     * a boundary event.
     *
     * @param id the id of the step
     * @param errorDate the time the execution failed
     * @param errorMessage the message of the failure, may be {@code null}
     * @param errorStackTrace the stack trace of the failure with all its causes, {@code null} for an interruption
     * @throws NoSuchProcessStepException if no step with that id exists
     */
    void fail(UUID id, Date errorDate, String errorMessage, String errorStackTrace) throws NoSuchProcessStepException;

    /**
     * @param instanceId the id of the process instance
     * @return all steps of the instance, ordered by start date
     */
    List<ProcessStep> steps(UUID instanceId);
}
