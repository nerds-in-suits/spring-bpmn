package de.nemeses.spring.bpmn.rest;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.repository.ProcessInstance;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;
import de.nemeses.spring.bpmn.repository.ProcessStep;
import de.nemeses.spring.bpmn.repository.ProcessStepRepository;

/**
 * Reads the steps of a process instance with their flow nodes and, for {@code callActivity} steps, the child instance.
 * Nothing about a child is stored on its parent: whether it has failed is looked up in the child, and in its own
 * children, on every read, so the failure disappears from the parent as soon as the child has recovered.
 */
@Component
class ProcessStepReader {

    private final ProcessInstanceRepository instances;
    private final ProcessStepRepository steps;
    private final ProcessNodes nodes;

    ProcessStepReader(final ProcessInstanceRepository instances, final ProcessStepRepository steps,
            final ProcessNodes nodes) {
        this.instances = instances;
        this.steps = steps;
        this.nodes = nodes;
    }

    /**
     * @param instance a process instance
     * @return all its steps
     * @throws ProcessEngineException if the BPMN document of the instance cannot be read
     */
    Collection<ProcessStepDto> read(final ProcessInstance instance) throws ProcessEngineException {
        final Map<String, ProcessNodes.Node> model = this.nodes.nodes(instance.processDefinition());
        return this.steps.steps(instance.id()).stream()
                .map(step -> this.step(step, model.get(step.nodeId())))
                .toList();
    }

    private ProcessStepDto step(final ProcessStep step, final ProcessNodes.Node node) {
        final Optional<ProcessInstance> child = node != null && "callActivity".equals(node.type())
                ? this.instances.retrieveChild(step.id())
                : Optional.empty();
        return ProcessStepDto.from(step, node, child.map(ProcessInstance::id).orElse(null),
                child.filter(this::failed).isPresent());
    }

    /**
     * @param instance a process instance
     * @return whether it is running and the execution of one of its pending steps, or of a child instance started by
     *         one of them, has failed
     */
    private boolean failed(final ProcessInstance instance) {
        if (instance.endDate() != null) {
            return false;
        }
        final Collection<ProcessStep> pending = this.steps.steps(instance.id()).stream()
                .filter(step -> step.endDate() == null).toList();
        // only call activity steps have a child
        return pending.stream().anyMatch(step -> step.errorDate() != null)
                || pending.stream().anyMatch(step -> this.instances.retrieveChild(step.id())
                        .filter(this::failed).isPresent());
    }
}
