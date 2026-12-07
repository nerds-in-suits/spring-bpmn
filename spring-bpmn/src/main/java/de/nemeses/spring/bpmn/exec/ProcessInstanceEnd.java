package de.nemeses.spring.bpmn.exec;

import java.util.Date;

import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import de.nemeses.spring.bpmn.model.bpmn20.EndEvent;
import de.nemeses.spring.bpmn.repository.NoSuchProcessInstanceException;
import de.nemeses.spring.bpmn.repository.ProcessInstance;
import de.nemeses.spring.bpmn.repository.ProcessInstanceRepository;
import de.nemeses.spring.bpmn.repository.ProcessStep;
import de.nemeses.spring.bpmn.repository.ProcessStepRepository;
import de.nemeses.spring.tasks.TaskService;

/**
 * Ends process instances: sets the end date of an instance once a top-level end event was reached and none of its
 * steps is pending any more. If the ended instance was started by a {@code callActivity}, triggers a
 * {@value BpmnNodeExecutor#BEAN_NAME} task for the waiting call activity step of the parent instance; that step runs
 * in its own task, which locks the parent instance.
 * <p>
 * Usually the top-level end event ends the instance ({@link #endIfDone}). A step that completes the last pending
 * steps without taking a flow ends it, too, if an end event was reached before ({@link #endIfEndEventReached}), e.g. a
 * {@code complexGateway} finishing its reset.
 */
@Component
public class ProcessInstanceEnd {

    private final ProcessInstanceRepository instances;
    private final ProcessStepRepository steps;
    private final TaskService taskService;

    ProcessInstanceEnd(final ProcessInstanceRepository instances, final ProcessStepRepository steps,
            final TaskService taskService) {
        this.instances = instances;
        this.steps = steps;
        this.taskService = taskService;
    }

    /**
     * Ends the instance if none of its steps is pending any more; called when a top-level end event was reached.
     *
     * @param instance the process instance
     * @param nodeId the id of the end event reached, for logging
     * @throws ProcessEngineException if the instance does not exist
     */
    public void endIfDone(final ProcessInstance instance, final String nodeId) throws ProcessEngineException {
        final long pending = this.steps.countPending(instance.id());
        if (pending > 0) {
            LoggerFactory.getLogger(this.getClass()).debug(
                    "Reached end event {} of process instance {}, which still has {} pending steps",
                    nodeId, instance.id(), pending);
            return;
        }
        this.end(instance, nodeId);
    }

    /**
     * Ends the instance if none of its steps is pending any more and a step at an end event at the top level of the
     * process is completed; called by a step that completes steps without taking a flow.
     *
     * @param execution the step being executed
     * @throws ProcessEngineException if the instance does not exist
     */
    public void endIfEndEventReached(final NodeExecution execution) throws ProcessEngineException {
        final ProcessInstance instance = execution.instance();
        if (this.steps.countPending(instance.id()) > 0) {
            return;
        }
        for (final ProcessStep step : this.steps.steps(instance.id())) {
            if (step.parentStepId() == null && step.endDate() != null
                    && execution.flowNode(step.nodeId()) instanceof EndEvent) {
                this.end(instance, step.nodeId());
                return;
            }
        }
    }

    private void end(final ProcessInstance instance, final String nodeId) throws ProcessEngineException {
        try {
            this.instances.updateEndDate(instance.id(), new Date());
            LoggerFactory.getLogger(this.getClass()).info("Process instance {} ended at {}", instance.id(), nodeId);
            final ProcessStep parentStep = instance.parentStep();
            if (parentStep != null) {
                this.taskService.trigger(BpmnNodeExecutor.BEAN_NAME, parentStep.id());
            }
        } catch (final NoSuchProcessInstanceException e) {
            throw new ProcessEngineException("Cannot end process instance " + instance.id() + ".", e);
        }
    }
}
