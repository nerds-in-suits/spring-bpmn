package de.nemeses.spring.bpmn;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import de.nemeses.spring.bpmn.repository.DefinitionNodes;
import de.nemeses.spring.bpmn.repository.NoSuchProcessInstanceException;
import de.nemeses.spring.bpmn.repository.NoSuchProcessStepException;
import de.nemeses.spring.bpmn.repository.ProcessInstance;
import de.nemeses.spring.bpmn.repository.ProcessStep;
import de.nemeses.spring.bpmn.repository.ProcessStepPage;
import de.nemeses.spring.bpmn.repository.ProcessStepRepository;
import de.nemeses.spring.bpmn.repository.ProcessStepSort;

/**
 * Keeps created process steps in memory, in creation order.
 */
public class InMemoryProcessStepRepository implements ProcessStepRepository {

    private final InMemoryProcessInstanceRepository instances;
    private final List<ProcessStep> created = new ArrayList<>();

    public InMemoryProcessStepRepository(final InMemoryProcessInstanceRepository instances) {
        this.instances = instances;
    }

    @Override
    public ProcessStep create(final UUID instanceId, final String nodeId, final String incomingFlowId,
            final UUID parentStepId, final Integer loopCounter, final Object loopItem)
            throws NoSuchProcessInstanceException {
        this.instances.retrieve(instanceId);
        final ProcessStep step = new Step(UUID.randomUUID(), instanceId, nodeId, incomingFlowId, parentStepId,
                loopCounter, loopItem, new Date(), null, null, null, null, null);
        this.created.add(step);
        return step;
    }

    @Override
    public ProcessStep retrieve(final UUID id) throws NoSuchProcessStepException {
        return this.created.get(this.index(id));
    }

    @Override
    public List<ProcessStep> pending(final UUID instanceId, final String nodeId) {
        return this.created.stream()
                .filter(step -> step.processInstanceId().equals(instanceId) && step.nodeId().equals(nodeId)
                        && step.endDate() == null)
                .toList();
    }

    @Override
    public List<ProcessStep> pending(final UUID instanceId) {
        return this.created.stream()
                .filter(step -> step.processInstanceId().equals(instanceId) && step.endDate() == null)
                .toList();
    }

    @Override
    public Collection<ProcessStep> children(final UUID parentStepId) {
        return this.created.stream().filter(step -> parentStepId.equals(step.parentStepId())).toList();
    }

    @Override
    public long countPending(final UUID instanceId) {
        return this.created.stream()
                .filter(step -> step.processInstanceId().equals(instanceId) && step.endDate() == null)
                .count();
    }

    /**
     * Matches the definition of the filter with {@code equals}, so the same object or an equal record.
     */
    @Override
    public ProcessStepPage queryPending(final Collection<DefinitionNodes> nodes, final ProcessStepSort sort,
            final boolean ascending, final int offset, final int limit) {
        final Map<UUID, ProcessInstance> running = this.instances.created().stream()
                .filter(instance -> instance.endDate() == null)
                .collect(Collectors.toMap(ProcessInstance::id, Function.identity()));
        final Comparator<ProcessStep> byStart = Comparator.comparing(ProcessStep::startDate)
                .thenComparing(ProcessStep::id);
        Comparator<ProcessStep> order = byStart;
        if (sort == ProcessStepSort.PROCESS_DEFINITION) {
            order = Comparator.<ProcessStep, String>comparing(
                    step -> running.get(step.processInstanceId()).processDefinition().name()).thenComparing(byStart);
        } else if (sort == ProcessStepSort.NODE_ID) {
            order = Comparator.comparing(ProcessStep::nodeId).thenComparing(byStart);
        }
        final List<ProcessStep> matching = this.created.stream()
                .filter(step -> step.endDate() == null && running.containsKey(step.processInstanceId()))
                .filter(step -> nodes.stream().anyMatch(filter -> filter.nodeIds().contains(step.nodeId())
                        && filter.definition().equals(running.get(step.processInstanceId()).processDefinition())))
                .sorted(ascending ? order : order.reversed())
                .toList();
        return new ProcessStepPage(matching.stream().skip(offset).limit(limit).toList(), matching.size());
    }

    @Override
    public void complete(final Collection<UUID> ids, final Date endDate) throws NoSuchProcessStepException {
        for (final UUID id : ids) {
            final int index = this.index(id);
            final ProcessStep old = this.created.get(index);
            this.created.set(index, new Step(id, old.processInstanceId(), old.nodeId(), old.incomingFlowId(),
                    old.parentStepId(), old.loopCounter(), old.loopItem(), old.startDate(), endDate,
                    old.errorDate(), old.errorMessage(), old.errorStackTrace(), old.joinDate()));
        }
    }

    @Override
    public void join(final Collection<UUID> ids, final Date joinDate) throws NoSuchProcessStepException {
        for (final UUID id : ids) {
            final int index = this.index(id);
            final ProcessStep old = this.created.get(index);
            this.created.set(index, new Step(id, old.processInstanceId(), old.nodeId(), old.incomingFlowId(),
                    old.parentStepId(), old.loopCounter(), old.loopItem(), old.startDate(), old.endDate(),
                    old.errorDate(), old.errorMessage(), old.errorStackTrace(), joinDate));
        }
    }

    @Override
    public void updateLoop(final UUID id, final Integer loopCounter, final Object loopItem)
            throws NoSuchProcessStepException {
        final int index = this.index(id);
        final ProcessStep old = this.created.get(index);
        this.created.set(index, new Step(id, old.processInstanceId(), old.nodeId(), old.incomingFlowId(),
                old.parentStepId(), loopCounter, loopItem, old.startDate(), old.endDate(),
                old.errorDate(), old.errorMessage(), old.errorStackTrace(), old.joinDate()));
    }

    @Override
    public void fail(final UUID id, final Date errorDate, final String errorMessage, final String errorStackTrace)
            throws NoSuchProcessStepException {
        final int index = this.index(id);
        final ProcessStep old = this.created.get(index);
        this.created.set(index, new Step(id, old.processInstanceId(), old.nodeId(), old.incomingFlowId(),
                old.parentStepId(), old.loopCounter(), old.loopItem(), old.startDate(), old.endDate(),
                errorDate, errorMessage, errorStackTrace, old.joinDate()));
    }

    @Override
    public List<ProcessStep> steps(final UUID instanceId) {
        return this.created.stream().filter(step -> step.processInstanceId().equals(instanceId)).toList();
    }

    private int index(final UUID id) throws NoSuchProcessStepException {
        for (int i = 0; i < this.created.size(); i++) {
            if (this.created.get(i).id().equals(id)) {
                return i;
            }
        }
        throw new NoSuchProcessStepException(id);
    }

    /**
     * A created step.
     *
     * @param id the id
     * @param processInstanceId the instance id
     * @param nodeId the node id
     * @param incomingFlowId the incoming flow id
     * @param parentStepId the parent step id
     * @param loopCounter the loop counter
     * @param loopItem the loop item
     * @param startDate the start date
     * @param endDate the end date
     * @param errorDate the time of the last failure
     * @param errorMessage the message of the last failure
     * @param errorStackTrace the stack trace of the last failure
     * @param joinDate the time a complex gateway joined the step
     */
    record Step(UUID id, UUID processInstanceId, String nodeId, String incomingFlowId, UUID parentStepId,
            Integer loopCounter, Object loopItem, Date startDate, Date endDate, Date errorDate, String errorMessage,
            String errorStackTrace, Date joinDate) implements ProcessStep {
    }
}
