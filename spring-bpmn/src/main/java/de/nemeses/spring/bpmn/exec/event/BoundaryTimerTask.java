package de.nemeses.spring.bpmn.exec.event;

import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import de.nemeses.spring.bpmn.exec.BpmnNodeExecutor;
import de.nemeses.spring.bpmn.exec.NodeExecution;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.model.bpmn20.BoundaryEvent;
import de.nemeses.spring.bpmn.model.bpmn20.FlowNode;
import de.nemeses.spring.bpmn.repository.NoSuchProcessStepException;
import de.nemeses.spring.bpmn.repository.ProcessStep;
import de.nemeses.spring.bpmn.repository.ProcessStepRepository;
import de.nemeses.spring.tasks.JsonPayloadTaskImplementation;
import de.nemeses.spring.tasks.TaskException;
import de.nemeses.spring.tasks.TaskService;

/**
 * Fires the timer of a {@code boundaryEvent}; the task bean {@value #BEAN_NAME}, scheduled by the
 * {@link BoundaryTimerEnhancer} when the activity is reached.
 * <p>
 * The task does nothing if the activity step is no longer pending, so the timers of completed activities need no
 * cleanup. Otherwise a {@code timeCycle} first schedules its next occurrence, so that a failure does not end the cycle;
 * the cycle stops when the activity step is no longer pending. Then, through
 * {@link BpmnNodeExecutor#executeOn}, in one transaction under the lock of the instance, which skips the step if it
 * was completed meanwhile:
 * <ul>
 * <li>an interrupting event ({@code cancelActivity="true"}) interrupts the activity with all pending steps inside it
 * ({@link Interruption}); they get an end date, an error date and a message naming the boundary event,</li>
 * <li>the boundary event gets a step in the scope of the activity, whose task takes its outgoing flows
 * ({@link BoundaryEventInvoker}); a non-interrupting event leaves the activity running.</li>
 * </ul>
 * A timer cannot interrupt code that is already running, because the steps of one instance run one after the other.
 * A failure, e.g. an interrupting timer on a pending {@code callActivity}, rolls back, is recorded on the activity
 * step ({@link BpmnNodeExecutor#failed}) and leaves the activity running.
 */
@Component(BoundaryTimerTask.BEAN_NAME)
class BoundaryTimerTask extends JsonPayloadTaskImplementation<BoundaryTimerTask.BoundaryTimer> {

    /** Bean name under which the task is scheduled with the {@code TaskService}; persisted tasks refer to it. */
    static final String BEAN_NAME = "boundaryTimerTask";

    private final ProcessStepRepository steps;
    private final BpmnNodeExecutor executor;
    private final Interruption interruption;
    private final TaskService taskService;

    BoundaryTimerTask(final ProcessStepRepository steps, final BpmnNodeExecutor executor,
            final Interruption interruption, final TaskService taskService) {
        super();
        this.steps = steps;
        this.executor = executor;
        this.interruption = interruption;
        this.taskService = taskService;
    }

    @Override
    protected Class<BoundaryTimer> payloadType() {
        return BoundaryTimer.class;
    }

    @Override
    public void execute(final BoundaryTimer timer) throws TaskException {
        try {
            final ProcessStep activity = this.steps.retrieve(timer.activityStep());
            if (activity.endDate() != null) {
                LoggerFactory.getLogger(this.getClass()).debug("Skipping boundary event {} of step {}, which is"
                        + " completed.", timer.boundaryEvent(), timer.activityStep());
                return;
            }
            if (timer.kind() == TimerSchedule.Kind.CYCLE) {
                this.scheduleNext(timer);
            }
            this.executor.executeOn(timer.activityStep(), execution -> this.occur(execution, timer.boundaryEvent()));
        } catch (final NoSuchProcessStepException | ProcessEngineException e) {
            throw new TaskException("Cannot trigger boundary event '" + timer.boundaryEvent() + "' of process step "
                    + timer.activityStep() + ".", e);
        }
    }

    private void scheduleNext(final BoundaryTimer timer) throws ProcessEngineException {
        final Instant now = Instant.now();
        // not the same occurrence again, even if the clock of this node is behind
        final Instant after = now.isAfter(timer.occurrence()) ? now : timer.occurrence();
        final Optional<Instant> next = TimerSchedule.next(new TimerSchedule.Timer(timer.kind(), timer.value()),
                timer.reached(), after);
        if (next.isPresent()) {
            this.taskService.schedule(BoundaryTimerTask.BEAN_NAME, timer.atOccurrence(next.get()), Date.from(next.get()));
        }
    }

    /**
     * Interrupts the activity if the event is interrupting and triggers the boundary event in the scope of the
     * activity.
     */
    private void occur(final NodeExecution execution, final String eventId) throws ProcessEngineException {
        final FlowNode node = execution.flowNode(eventId);
        if (!(node instanceof final BoundaryEvent event)) {
            throw new ProcessEngineException("Node '" + eventId + "' is no boundary event.");
        }
        if (event.isCancelActivity()) {
            this.interruption.interrupt(execution, "boundary event '" + eventId + "'");
        }
        final ProcessStep step = execution.trigger().trigger(eventId, null, execution.step().parentStepId());
        LoggerFactory.getLogger(this.getClass()).info("Boundary event {} of step {} (activity {}) of process instance {}"
                + " occurred in step {}", eventId, execution.step().id(), execution.step().nodeId(),
                execution.instance().id(), step.id());
    }

    /**
     * Records the failure on the activity step.
     */
    @Override
    public void failed(final BoundaryTimer timer, final Exception error) {
        this.executor.failed(timer.activityStep(), error);
    }

    /**
     * One occurrence of the timer of a boundary event.
     *
     * @param activityStep the id of the step of the activity the event is attached to
     * @param boundaryEvent the id of the boundary event
     * @param kind the element holding the time
     * @param value the time, evaluated when the activity was reached
     * @param reached the time the activity was reached, the base of durations
     * @param occurrence the time of this occurrence, from which the next one of a cycle follows
     */
    record BoundaryTimer(UUID activityStep, String boundaryEvent, TimerSchedule.Kind kind, String value,
            Instant reached, Instant occurrence) {

        /**
         * @param stepId the id of the activity step
         * @return this timer for that step
         */
        BoundaryTimer forStep(final UUID stepId) {
            return new BoundaryTimer(stepId, this.boundaryEvent, this.kind, this.value, this.reached, this.occurrence);
        }

        /**
         * @param next the next occurrence
         * @return this timer at that occurrence
         */
        BoundaryTimer atOccurrence(final Instant next) {
            return new BoundaryTimer(this.activityStep, this.boundaryEvent, this.kind, this.value, this.reached, next);
        }
    }
}
