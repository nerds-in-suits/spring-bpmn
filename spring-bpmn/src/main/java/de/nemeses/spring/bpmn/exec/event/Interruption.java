package de.nemeses.spring.bpmn.exec.event;

import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import de.nemeses.spring.bpmn.exec.NodeExecution;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.exec.loop.MultiInstanceLoop;
import de.nemeses.spring.bpmn.model.bpmn20.CallActivity;
import de.nemeses.spring.bpmn.model.bpmn20.FlowNode;
import de.nemeses.spring.bpmn.repository.NoSuchProcessInstanceException;
import de.nemeses.spring.bpmn.repository.NoSuchProcessStepException;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;
import de.nemeses.spring.bpmn.repository.ProcessStep;
import de.nemeses.spring.bpmn.repository.ProcessStepRepository;

/**
 * Interrupts a pending activity, e.g. for an interrupting boundary event: completes the activity step and all pending
 * steps inside it (those of an embedded sub-process or the instances of a multi-instance activity, also nested ones),
 * and records on each an error date and a message naming the cause ({@link ProcessStepRepository#fail}, without stack
 * trace). Their tasks are skipped by the {@code BpmnNodeExecutor}.
 * <p>
 * The internal variable {@code <activity id>}{@value MultiInstanceLoop#OUTPUTS_SUFFIX} of an interrupted
 * multi-instance activity is removed, so a later run of the activity starts without old results.
 * <p>
 * A pending {@code callActivity} step among them cannot be interrupted yet, because its called process instance would
 * have to end, too (#118); the interruption then fails with {@link ProcessEngineException}.
 */
@Component
class Interruption {

    private final ProcessInstanceRepository instances;
    private final ProcessStepRepository steps;

    Interruption(final ProcessInstanceRepository instances, final ProcessStepRepository steps) {
        this.instances = instances;
        this.steps = steps;
    }

    /**
     * @param steps all steps of an instance
     * @param scope the step of a sub-process or multi-instance activity, {@code null} for the top level
     * @return the steps in that scope, each followed by the steps in its own scope
     */
    static Stream<ProcessStep> inScope(final Collection<ProcessStep> steps, final UUID scope) {
        return steps.stream()
                .filter(step -> Objects.equals(scope, step.parentStepId()))
                .flatMap(step -> Stream.concat(Stream.of(step), Interruption.inScope(steps, step.id())));
    }

    /**
     * Interrupts the activity of the step being executed.
     *
     * @param execution the execution of the pending activity step, under the lock of its instance
     * @param cause what interrupts the activity, for the error message, e.g. {@code "boundary event 'b'"}
     * @throws ProcessEngineException if a pending call activity step would be interrupted, or a step or the instance
     *             does not exist
     */
    void interrupt(final NodeExecution execution, final String cause) throws ProcessEngineException {
        try {
            final ProcessStep activity = execution.step();
            final Collection<ProcessStep> all = this.steps.steps(execution.instance().id());
            final List<ProcessStep> interrupted = Stream.concat(Stream.of(activity),
                    Interruption.inScope(all, activity.id()))
                    .filter(step -> step.endDate() == null)
                    .toList();
            for (final ProcessStep step : interrupted) {
                final FlowNode node = execution.flowNode(step.nodeId());
                if (node instanceof CallActivity) {
                    throw new ProcessEngineException("The " + cause + " cannot interrupt call activity '"
                            + node.getId() + "' (step " + step.id() + "), ending its called process instance is not"
                            + " supported yet.");
                }
            }
            final Date now = new Date();
            final List<UUID> ids = interrupted.stream().map(ProcessStep::id).toList();
            execution.complete(ids);
            final String message = "Interrupted by " + cause + ".";
            for (final UUID id : ids) {
                this.steps.fail(id, now, message, null);
            }
            this.removeLoopOutputs(execution, interrupted);
            LoggerFactory.getLogger(this.getClass()).info("Interrupted activity {} (step {}) of process instance {}"
                    + " with {} steps by {}", activity.nodeId(), activity.id(), execution.instance().id(), ids.size(),
                    cause);
        } catch (final NoSuchProcessStepException | NoSuchProcessInstanceException e) {
            throw new ProcessEngineException("Cannot interrupt step " + execution.step().id() + " of process instance "
                    + execution.instance().id() + ".", e);
        }
    }

    private void removeLoopOutputs(final NodeExecution execution, final Collection<ProcessStep> interrupted)
            throws NoSuchProcessInstanceException {
        final Map<String, Object> variables = new LinkedHashMap<>(execution.instance().variables());
        final boolean removed = variables.keySet().removeAll(interrupted.stream()
                .map(step -> step.nodeId() + MultiInstanceLoop.OUTPUTS_SUFFIX)
                .toList());
        if (removed) {
            this.instances.updateVariables(execution.instance().id(), variables);
        }
    }
}
