package de.nemeses.spring.bpmn.exec.event;

import java.time.Instant;
import java.util.Collection;
import java.util.Date;

import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import de.nemeses.spring.bpmn.exec.FlowSelector;
import de.nemeses.spring.bpmn.exec.Invoker;
import de.nemeses.spring.bpmn.exec.NodeExecution;
import de.nemeses.spring.bpmn.exec.NodeTrigger;
import de.nemeses.spring.bpmn.exec.ProcessDefinitionModelCache;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.model.bpmn20.IntermediateCatchEvent;
import de.nemeses.spring.bpmn.model.bpmn20.SequenceFlow;
import de.nemeses.spring.bpmn.repository.ProcessInstance;
import de.nemeses.spring.bpmn.repository.ProcessStep;

/**
 * Triggers and executes an {@code intermediateCatchEvent} with a {@code timerEventDefinition}, which waits until its
 * time.
 * <p>
 * Reaching the event evaluates its timer ({@link TimerEvaluator}) and creates its step, whose task is scheduled at the
 * first occurrence: a {@code timeDate}, even if it has passed (then the task is due at once), or a
 * {@code timeDuration} after the event was reached. A {@code timeCycle}, an invalid time and every other event
 * definition fail the step that takes the flow to the event. Until its time, the step is pending and keeps the instance
 * running; executing it completes it and takes all outgoing flows, which must not have a condition.
 */
@Component
class IntermediateCatchEventInvoker implements Invoker<IntermediateCatchEvent> {

    private final ProcessDefinitionModelCache models;
    private final TimerEvaluator timers;

    IntermediateCatchEventInvoker(final ProcessDefinitionModelCache models, final TimerEvaluator timers) {
        this.models = models;
        this.timers = timers;
    }

    @Override
    public Class<IntermediateCatchEvent> nodeType() {
        return IntermediateCatchEvent.class;
    }

    /**
     * Creates the step of the event and schedules its task at the time of the timer.
     *
     * @param node the event
     * @param trigger how the event is reached
     * @return the pending step
     * @throws ProcessEngineException if the event has no timer or another event definition, or its time is invalid or
     *             a cycle
     */
    @Override
    public ProcessStep trigger(final IntermediateCatchEvent node, final NodeTrigger trigger)
            throws ProcessEngineException {
        final ProcessInstance instance = trigger.instance();
        final TimerEvaluator.EvaluatedTimer timer = this.timers.evaluate(node,
                this.models.document(instance.processDefinition()), trigger.language(), instance.variables(),
                Instant.now(), false);
        final ProcessStep step = trigger.schedule(trigger.createStep(), Date.from(timer.first()));
        LoggerFactory.getLogger(this.getClass()).debug("Event {} of process instance {} waits in step {} until {}",
                node.getId(), instance.id(), step.id(), timer.first());
        return step;
    }

    @Override
    public Collection<SequenceFlow> execute(final IntermediateCatchEvent node, final NodeExecution execution)
            throws ProcessEngineException {
        final Collection<SequenceFlow> taken = FlowSelector.unconditional(execution.outgoing());
        execution.complete();
        return taken;
    }
}
