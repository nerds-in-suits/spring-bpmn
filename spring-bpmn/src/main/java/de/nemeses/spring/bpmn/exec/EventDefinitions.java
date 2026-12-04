package de.nemeses.spring.bpmn.exec;

import java.util.ArrayList;
import java.util.Collection;

import javax.xml.namespace.QName;

import de.nemeses.spring.bpmn.model.bpmn20.CatchEvent;
import de.nemeses.spring.bpmn.model.bpmn20.Definitions;
import de.nemeses.spring.bpmn.model.bpmn20.EventDefinition;
import de.nemeses.spring.bpmn.model.bpmn20.FlowElement;
import de.nemeses.spring.bpmn.model.bpmn20.StartEvent;
import de.nemeses.spring.bpmn.model.bpmn20.ThrowEvent;
import jakarta.xml.bind.JAXBElement;

/**
 * Classifies events by their event definitions: those inside the event ({@code eventDefinition}) and those it refers
 * to ({@code eventDefinitionRef}), which are root elements of the document, found by the local part of the reference.
 */
public final class EventDefinitions {

    private EventDefinitions() {
        // static helpers only
    }

    /**
     * @param event a catching event, e.g. a start event
     * @return whether the event is a none event, i.e. has no event definition and refers to none
     */
    public static boolean isNone(final CatchEvent event) {
        return event.getEventDefinition().isEmpty() && event.getEventDefinitionRef().isEmpty();
    }

    /**
     * @param event a catching event, e.g. a start event
     * @param document the document of the event
     * @return the event definitions of the event, empty for a none event
     * @throws ProcessEngineException if the event refers to an event definition the document does not contain
     */
    public static Collection<EventDefinition> definitions(final CatchEvent event, final Definitions document)
            throws ProcessEngineException {
        return EventDefinitions.resolve(event.getEventDefinition(), event.getEventDefinitionRef(), document);
    }

    /**
     * @param event a throwing event, e.g. an end event
     * @param document the document of the event
     * @return the event definitions of the event, empty for a none event
     * @throws ProcessEngineException if the event refers to an event definition the document does not contain
     */
    public static Collection<EventDefinition> definitions(final ThrowEvent event, final Definitions document)
            throws ProcessEngineException {
        return EventDefinitions.resolve(event.getEventDefinition(), event.getEventDefinitionRef(), document);
    }

    /**
     * @param elements the flow elements of a process or sub-process
     * @return the start events directly inside it (not in nested sub-processes)
     */
    public static Collection<StartEvent> startEvents(final Collection<JAXBElement<? extends FlowElement>> elements) {
        return elements.stream()
                .map(JAXBElement::getValue)
                .filter(StartEvent.class::isInstance)
                .map(StartEvent.class::cast)
                .toList();
    }

    private static Collection<EventDefinition> resolve(
            final Collection<JAXBElement<? extends EventDefinition>> definitions, final Collection<QName> references,
            final Definitions document) throws ProcessEngineException {
        final Collection<EventDefinition> resolved = new ArrayList<>();
        for (final JAXBElement<? extends EventDefinition> definition : definitions) {
            resolved.add(definition.getValue());
        }
        for (final QName reference : references) {
            resolved.add(document.getRootElement().stream()
                    .map(JAXBElement::getValue)
                    .filter(EventDefinition.class::isInstance)
                    .map(EventDefinition.class::cast)
                    .filter(definition -> reference.getLocalPart().equals(definition.getId()))
                    .findFirst()
                    .orElseThrow(() -> new ProcessEngineException("The document has no event definition '"
                            + reference.getLocalPart() + "'.")));
        }
        return resolved;
    }
}
