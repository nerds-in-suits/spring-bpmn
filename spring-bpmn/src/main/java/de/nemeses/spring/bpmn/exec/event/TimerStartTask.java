package de.nemeses.spring.bpmn.exec.event;

import java.time.Instant;
import java.util.Collection;
import java.util.Date;
import java.util.Map;
import java.util.Optional;

import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import de.nemeses.spring.bpmn.ProcessDefinitionRegisteredEvent;
import de.nemeses.spring.bpmn.exec.EventDefinitions;
import de.nemeses.spring.bpmn.exec.ProcessDefinitionModelCache;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.exec.ProcessEngineService;
import de.nemeses.spring.bpmn.model.bpmn20.Definitions;
import de.nemeses.spring.bpmn.model.bpmn20.EventDefinition;
import de.nemeses.spring.bpmn.model.bpmn20.StartEvent;
import de.nemeses.spring.bpmn.model.bpmn20.TimerEventDefinition;
import de.nemeses.spring.bpmn.repository.NoSuchProcessDefinitionException;
import de.nemeses.spring.bpmn.repository.ProcessDefinition;
import de.nemeses.spring.bpmn.repository.ProcessDefinitionService;
import de.nemeses.spring.tasks.JsonPayloadTaskImplementation;
import de.nemeses.spring.tasks.TaskException;
import de.nemeses.spring.tasks.TaskService;

/**
 * Starts process instances from timer start events; the task bean {@value #BEAN_NAME}.
 * <p>
 * When a new version of a process definition is registered, all timers of that definition are removed and one task per
 * timer start event of the new version is scheduled for its next occurrence ({@link TimerSchedule}), with the
 * definition name as key. A timer that is invalid or has no future occurrence is logged as a warning and not scheduled.
 * <p>
 * The task first schedules the next occurrence, if any, and then starts an instance from that start event only, so a
 * failing start does not end a cycle. It does nothing if its version is no longer the latest: such a timer could not be
 * removed, because a worker had already claimed it or the task backend cannot remove tasks.
 */
@Component(TimerStartTask.BEAN_NAME)
@SuppressWarnings("PMD.CouplingBetweenObjects") // BPMN model, definitions, engine, tasks
class TimerStartTask extends JsonPayloadTaskImplementation<TimerStartTask.TimerStart> {

    /** Bean name under which the task is scheduled with the {@code TaskService}; persisted tasks refer to it. */
    static final String BEAN_NAME = "timerStartTask";

    private final ProcessDefinitionService definitions;
    private final ProcessDefinitionModelCache models;
    private final ProcessEngineService engine;
    private final TaskService taskService;

    TimerStartTask(final ProcessDefinitionService definitions, final ProcessDefinitionModelCache models,
            final ProcessEngineService engine, final TaskService taskService) {
        super();
        this.definitions = definitions;
        this.models = models;
        this.engine = engine;
        this.taskService = taskService;
    }

    @Override
    protected Class<TimerStart> payloadType() {
        return TimerStart.class;
    }

    /**
     * Replaces the timers of a process definition by those of its new version.
     *
     * @param event the registered version
     */
    @EventListener
    void replaceTimers(final ProcessDefinitionRegisteredEvent event) {
        final ProcessDefinition definition = event.definition();
        this.removeTimers(definition.name());
        try {
            final Definitions document = this.models.document(definition);
            for (final StartEvent startEvent : EventDefinitions
                    .startEvents(ProcessEngineService.process(document, definition).getFlowElement())) {
                this.scheduleFirst(definition, document, startEvent);
            }
        } catch (final ProcessEngineException e) {
            LoggerFactory.getLogger(this.getClass()).warn("Cannot read the timers of process definition {}.",
                    definition.name(), e);
        }
    }

    private void removeTimers(final String definitionName) {
        try {
            this.taskService.remove(TimerStartTask.BEAN_NAME, definitionName);
        } catch (final UnsupportedOperationException e) {
            LoggerFactory.getLogger(this.getClass()).debug("The timers of older versions of process definition {} stay"
                    + " scheduled, but will do nothing: {}", definitionName, e.getMessage());
        }
    }

    private void scheduleFirst(final ProcessDefinition definition, final Definitions document,
            final StartEvent startEvent) {
        try {
            final Optional<TimerEventDefinition> timer = TimerStartTask.timer(startEvent, document);
            if (timer.isPresent() && !this.scheduleNext(definition, startEvent, timer.get(), Instant.now())) {
                LoggerFactory.getLogger(this.getClass()).warn("Skipping the timer of start event {} of process"
                        + " definition {}, its time has passed.", startEvent.getId(), definition.name());
            }
        } catch (final ProcessEngineException e) {
            LoggerFactory.getLogger(this.getClass()).warn("Skipping the timer of start event {} of process definition"
                    + " {}.", startEvent.getId(), definition.name(), e);
        }
    }

    /**
     * @return the timer of a start event, empty if it has none
     * @throws ProcessEngineException if the start event has other event definitions, too
     */
    private static Optional<TimerEventDefinition> timer(final StartEvent startEvent, final Definitions document)
            throws ProcessEngineException {
        final Collection<EventDefinition> all = EventDefinitions.definitions(startEvent, document);
        final Optional<TimerEventDefinition> timer = all.stream()
                .filter(TimerEventDefinition.class::isInstance)
                .map(TimerEventDefinition.class::cast)
                .findFirst();
        if (timer.isPresent() && all.size() > 1) {
            throw new ProcessEngineException("Start event '" + startEvent.getId()
                    + "' has several event definitions, which is not supported yet.");
        }
        return timer;
    }

    /**
     * Schedules the first occurrence of a timer after the given time.
     *
     * @return whether there is one
     */
    private boolean scheduleNext(final ProcessDefinition definition, final StartEvent startEvent,
            final TimerEventDefinition timer, final Instant after) throws ProcessEngineException {
        final Instant created = TimerStartTask.created(definition);
        final Optional<Instant> next = TimerSchedule.next(timer, created, after);
        next.ifPresent(occurrence -> {
            this.taskService.schedule(TimerStartTask.BEAN_NAME,
                    new TimerStart(definition.name(), startEvent.getId(), created, occurrence),
                    Date.from(occurrence), definition.name());
            LoggerFactory.getLogger(this.getClass()).debug("Scheduled start event {} of process definition {} at {}",
                    startEvent.getId(), definition.name(), occurrence);
        });
        return next.isPresent();
    }

    @Override
    public void execute(final TimerStart start) throws TaskException {
        try {
            final ProcessDefinition latest = this.definitions.retrieveLatest(start.definition());
            if (!TimerStartTask.created(latest).equals(start.created())) {
                LoggerFactory.getLogger(this.getClass()).info("Skipping the timer of start event {} of a replaced"
                        + " version of process definition {}.", start.startEvent(), start.definition());
                return;
            }
            final Definitions document = this.models.document(latest);
            final Instant now = Instant.now();
            // not the same occurrence again, even if the clock of this node is behind
            final Instant after = now.isAfter(start.occurrence()) ? now : start.occurrence();
            for (final StartEvent startEvent : EventDefinitions
                    .startEvents(ProcessEngineService.process(document, latest).getFlowElement())) {
                if (start.startEvent().equals(startEvent.getId())) {
                    final Optional<TimerEventDefinition> timer = TimerStartTask.timer(startEvent, document);
                    if (timer.isPresent()) {
                        this.scheduleNext(latest, startEvent, timer.get(), after);
                    }
                }
            }
            this.engine.startProcessAt(latest, start.startEvent(), Map.of());
        } catch (final NoSuchProcessDefinitionException | ProcessEngineException e) {
            throw new TaskException("Cannot start process '" + start.definition() + "' at start event '"
                    + start.startEvent() + "'.", e);
        }
    }

    /**
     * @return the creation date of a version in milliseconds precision, which identifies it
     */
    private static Instant created(final ProcessDefinition definition) {
        return Instant.ofEpochMilli(definition.createdDate().getTime());
    }

    @Override
    public void failed(final TimerStart payload, final Exception error) {
        LoggerFactory.getLogger(this.getClass()).error("Failed to start process '{}' for start event '{}'.",
            payload.definition, payload.startEvent, error);
    }

    /**
     * One occurrence of a timer start event.
     *
     * @param definition the process definition name
     * @param startEvent the id of the start event
     * @param created the creation date of the version the timer belongs to
     * @param occurrence the time of the occurrence, from which the next one of a cycle follows
     */
    record TimerStart(String definition, String startEvent, Instant created, Instant occurrence) {
    }
}
