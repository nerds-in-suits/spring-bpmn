package de.nemeses.spring.bpmn.exec.event;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;

import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import de.nemeses.spring.bpmn.exec.Invoker;
import de.nemeses.spring.bpmn.exec.InvokerEnhancer;
import de.nemeses.spring.bpmn.exec.NodeExecution;
import de.nemeses.spring.bpmn.exec.NodeTrigger;
import de.nemeses.spring.bpmn.exec.ProcessDefinitionModelCache;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.model.bpmn20.Activity;
import de.nemeses.spring.bpmn.model.bpmn20.BoundaryEvent;
import de.nemeses.spring.bpmn.model.bpmn20.Definitions;
import de.nemeses.spring.bpmn.model.bpmn20.FlowNode;
import de.nemeses.spring.bpmn.model.bpmn20.SequenceFlow;
import de.nemeses.spring.bpmn.repository.ProcessInstance;
import de.nemeses.spring.bpmn.repository.ProcessStep;
import de.nemeses.spring.tasks.TaskService;

/**
 * Enhances the invoker of every activity type so that reaching an activity schedules the timers of its boundary
 * events.
 * <p>
 * When the activity is reached, the timer of each {@code boundaryEvent} attached to it is evaluated once against the
 * process variables ({@link TimerEvaluator}) and, after the activity step is created, a {@value BoundaryTimerTask#BEAN_NAME}
 * task is scheduled at its first occurrence, counted from that moment. An interrupting event
 * ({@code cancelActivity="true"}, the default) allows {@code timeDate} and {@code timeDuration}, a non-interrupting one
 * also {@code timeCycle}. A boundary event without timer, with another event definition, or with an invalid or
 * forbidden time fails the step that takes the flow to the activity.
 * <p>
 * It is applied after the multi-instance loop ({@value #ORDER}), so a multi-instance activity has one timer per
 * boundary event for its activity step, not one per instance. The timers are not removed when the activity completes;
 * the task then does nothing.
 */
@Component
@Order(BoundaryTimerEnhancer.ORDER)
class BoundaryTimerEnhancer implements InvokerEnhancer {

    /** The {@code @Order} of this enhancer, after that of the multi-instance loop. */
    static final int ORDER = 100;

    private final ProcessDefinitionModelCache models;
    private final TimerEvaluator timers;
    private final TaskService taskService;

    BoundaryTimerEnhancer(final ProcessDefinitionModelCache models, final TimerEvaluator timers,
            final TaskService taskService) {
        this.models = models;
        this.timers = timers;
        this.taskService = taskService;
    }

    @Override
    public <T extends FlowNode> Invoker<T> enhance(final Invoker<T> invoker) {
        if (!Activity.class.isAssignableFrom(invoker.nodeType())) {
            return invoker;
        }
        return new BoundaryTimers<>(invoker, this);
    }

    /**
     * Evaluates the timers of the boundary events of an activity, triggers it through the delegate and schedules the
     * timers for the created step.
     */
    private <T extends FlowNode> ProcessStep trigger(final Invoker<T> delegate, final T node, final NodeTrigger trigger)
            throws ProcessEngineException {
        final List<BoundaryEvent> events = trigger.boundaryEvents();
        if (events.isEmpty()) {
            return delegate.trigger(node, trigger);
        }
        final ProcessInstance instance = trigger.instance();
        final Definitions document = this.models.document(instance.processDefinition());
        final Instant reached = Instant.now();
        final Collection<BoundaryTimerTask.BoundaryTimer> scheduled = new ArrayList<>();
        final List<BoundaryEvent> withoutOccurrence = new ArrayList<>();
        for (final BoundaryEvent event : events) {
            final TimerEvaluator.EvaluatedTimer timer = this.timers.evaluate(event, document, trigger.language(),
                    instance.variables(), reached, !event.isCancelActivity());
            if (timer.first() == null) {
                withoutOccurrence.add(event);
            } else {
                scheduled.add(new BoundaryTimerTask.BoundaryTimer(null, event.getId(), timer.timer().kind(),
                        timer.timer().value(), reached, timer.first()));
            }
        }
        final ProcessStep step = delegate.trigger(node, trigger);
        for (final BoundaryTimerTask.BoundaryTimer timer : scheduled) {
            this.taskService.schedule(BoundaryTimerTask.BEAN_NAME, timer.forStep(step.id()),
                    Date.from(timer.occurrence()));
            LoggerFactory.getLogger(this.getClass()).debug("Scheduled boundary event {} of step {} (activity {}) at {}",
                    timer.boundaryEvent(), step.id(), node.getId(), timer.occurrence());
        }
        for (final BoundaryEvent event : withoutOccurrence) {
            LoggerFactory.getLogger(this.getClass()).warn("The timer of boundary event {} of step {} (activity {}) has"
                    + " no occurrence.", event.getId(), step.id(), node.getId());
        }
        return step;
    }

    /**
     * The invoker of an activity type that schedules the timers of the boundary events when an activity is reached.
     *
     * @param <T> the type of activity
     */
    private static final class BoundaryTimers<T extends FlowNode> implements Invoker<T> {

        private final Invoker<T> delegate;
        private final BoundaryTimerEnhancer enhancer;

        BoundaryTimers(final Invoker<T> delegate, final BoundaryTimerEnhancer enhancer) {
            this.delegate = delegate;
            this.enhancer = enhancer;
        }

        @Override
        public Class<T> nodeType() {
            return this.delegate.nodeType();
        }

        @Override
        public ProcessStep trigger(final T node, final NodeTrigger trigger) throws ProcessEngineException {
            return this.enhancer.trigger(this.delegate, node, trigger);
        }

        @Override
        public Collection<SequenceFlow> execute(final T node, final NodeExecution execution)
                throws ProcessEngineException {
            return this.delegate.execute(node, execution);
        }
    }
}
