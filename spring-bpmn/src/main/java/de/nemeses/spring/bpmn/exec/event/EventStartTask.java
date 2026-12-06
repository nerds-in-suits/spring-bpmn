package de.nemeses.spring.bpmn.exec.event;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;

import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import de.nemeses.spring.bpmn.ProcessDefinitionRegisteredEvent;
import de.nemeses.spring.bpmn.exec.EventDefinitions;
import de.nemeses.spring.bpmn.exec.EventNames;
import de.nemeses.spring.bpmn.exec.ProcessDefinitionModelCache;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.exec.ProcessEngineService;
import de.nemeses.spring.bpmn.model.bpmn20.Definitions;
import de.nemeses.spring.bpmn.model.bpmn20.EventDefinition;
import de.nemeses.spring.bpmn.model.bpmn20.StartEvent;
import de.nemeses.spring.bpmn.repository.NoSuchProcessDefinitionException;
import de.nemeses.spring.bpmn.repository.ProcessDefinition;
import de.nemeses.spring.bpmn.repository.ProcessDefinitionService;
import de.nemeses.spring.tasks.JsonPayloadTaskImplementation;
import de.nemeses.spring.tasks.TaskException;
import de.nemeses.spring.tasks.TaskService;

/**
 * Starts process instances from message and signal start events; the task bean {@value #BEAN_NAME}.
 * <p>
 * When a new version of a process definition is registered, all waiting tasks of that definition are removed and one
 * task per message or signal start event of the new version waits for its event ({@link EventNames}), with the
 * definition name as key. A start event without {@code messageRef} or {@code signalRef}, with further event
 * definitions, or with a task backend that cannot hold tasks back until an event is logged as a warning and does not
 * wait; it is never reached.
 * <p>
 * When the event is delivered ({@link ProcessEngineService#deliverMessage}, {@link ProcessEngineService#broadcastSignal})
 * the task first waits for the event again and then starts an instance without variables from that start event only,
 * so a failing start does not stop the start event from waiting. Events delivered before it waits again are lost for
 * this start event. It does nothing if its version is no longer the latest: such a task could not be removed, because a
 * worker had already claimed it or the task backend cannot remove tasks, and the latest version has its own waiting
 * tasks.
 */
@Component(EventStartTask.BEAN_NAME)
@SuppressWarnings("PMD.CouplingBetweenObjects") // BPMN model, definitions, engine, tasks
class EventStartTask extends JsonPayloadTaskImplementation<EventStartTask.EventStart> {

    /** Bean name under which the task waits in the {@code TaskService}; persisted tasks refer to it. */
    static final String BEAN_NAME = "eventStartTask";

    private final ProcessDefinitionService definitions;
    private final ProcessDefinitionModelCache models;
    private final ProcessEngineService engine;
    private final TaskService taskService;

    EventStartTask(final ProcessDefinitionService definitions, final ProcessDefinitionModelCache models,
            final ProcessEngineService engine, final TaskService taskService) {
        super();
        this.definitions = definitions;
        this.models = models;
        this.engine = engine;
        this.taskService = taskService;
    }

    @Override
    protected Class<EventStart> payloadType() {
        return EventStart.class;
    }

    /**
     * Replaces the waiting tasks of a process definition by those of its new version.
     *
     * @param event the registered version
     */
    @EventListener
    void replaceWaitingTasks(final ProcessDefinitionRegisteredEvent event) {
        final ProcessDefinition definition = event.definition();
        this.removeWaitingTasks(definition.name());
        try {
            final Definitions document = this.models.document(definition);
            for (final StartEvent startEvent : EventDefinitions
                    .startEvents(ProcessEngineService.process(document, definition).getFlowElement())) {
                this.waitFirst(definition, document, startEvent);
            }
        } catch (final ProcessEngineException e) {
            LoggerFactory.getLogger(this.getClass()).warn("Cannot read the message and signal start events of process"
                    + " definition {}.", definition.name(), e);
        }
    }

    private void removeWaitingTasks(final String definitionName) {
        try {
            this.taskService.remove(EventStartTask.BEAN_NAME, definitionName);
        } catch (final UnsupportedOperationException e) {
            LoggerFactory.getLogger(this.getClass()).debug("The message and signal start events of older versions of"
                    + " process definition {} keep waiting, but will do nothing: {}", definitionName, e.getMessage());
        }
    }

    private void waitFirst(final ProcessDefinition definition, final Definitions document,
            final StartEvent startEvent) {
        try {
            final Optional<String> name = EventStartTask.event(startEvent, document);
            if (name.isPresent()) {
                this.waitFor(definition, startEvent.getId(), name.get());
            }
        } catch (final ProcessEngineException | UnsupportedOperationException e) {
            LoggerFactory.getLogger(this.getClass()).warn("Start event {} of process definition {} cannot wait for its"
                    + " event and is never reached.", startEvent.getId(), definition.name(), e);
        }
    }

    /**
     * @return the name of the message or signal event of a start event, empty if it has none
     * @throws ProcessEngineException if the start event has other event definitions, too, or its message or signal
     *             event definition has no reference
     */
    private static Optional<String> event(final StartEvent startEvent, final Definitions document)
            throws ProcessEngineException {
        final Collection<EventDefinition> all = EventDefinitions.definitions(startEvent, document);
        Optional<String> event = Optional.empty();
        for (final EventDefinition definition : all) {
            final Optional<String> name = EventNames.eventName(definition);
            if (name.isPresent()) {
                if (all.size() > 1) {
                    throw new ProcessEngineException("Start event '" + startEvent.getId()
                            + "' has several event definitions, which is not supported yet.");
                }
                event = name;
            }
        }
        return event;
    }

    private void waitFor(final ProcessDefinition definition, final String startEvent, final String event) {
        this.taskService.waitFor(EventStartTask.BEAN_NAME,
                new EventStart(definition.name(), startEvent, EventStartTask.created(definition)), event,
                definition.name());
        LoggerFactory.getLogger(this.getClass()).debug("Start event {} of process definition {} waits for {}",
                startEvent, definition.name(), event);
    }

    @Override
    public void execute(final EventStart start) throws TaskException {
        try {
            final ProcessDefinition latest = this.definitions.retrieveLatest(start.definition());
            if (!EventStartTask.created(latest).equals(start.created())) {
                LoggerFactory.getLogger(this.getClass()).info("Skipping start event {} of a replaced version of"
                        + " process definition {}.", start.startEvent(), start.definition());
                return;
            }
            final Definitions document = this.models.document(latest);
            for (final StartEvent startEvent : EventDefinitions
                    .startEvents(ProcessEngineService.process(document, latest).getFlowElement())) {
                if (start.startEvent().equals(startEvent.getId())) {
                    final Optional<String> event = EventStartTask.event(startEvent, document);
                    if (event.isPresent()) {
                        this.waitFor(latest, start.startEvent(), event.get());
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
    public void failed(final EventStart payload, final Exception error) {
        LoggerFactory.getLogger(this.getClass()).error("Failed to start process '{}' for start event '{}'.",
                payload.definition, payload.startEvent, error);
    }

    /**
     * A message or signal start event waiting for its event.
     *
     * @param definition the process definition name
     * @param startEvent the id of the start event
     * @param created the creation date of the version the start event belongs to
     */
    record EventStart(String definition, String startEvent, Instant created) {
    }
}
