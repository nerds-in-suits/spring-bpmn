package de.nemeses.spring.bpmn.exec;

import java.util.Optional;

import javax.xml.namespace.QName;

import de.nemeses.spring.bpmn.model.bpmn20.EventDefinition;
import de.nemeses.spring.bpmn.model.bpmn20.MessageEventDefinition;
import de.nemeses.spring.bpmn.model.bpmn20.SignalEventDefinition;

/**
 * Builds the names of the events that tasks wait for in the {@code TaskService}: {@code bpmn:message:<id>} for a
 * message and {@code bpmn:signal:<id>} for a signal.
 * <p>
 * A message or signal is identified by the {@code id} of its {@code message} or {@code signal} root element, which a
 * {@code messageEventDefinition} refers to with {@code messageRef} and a {@code signalEventDefinition} with
 * {@code signalRef} (the local part of the reference), not by its {@code name}. Ids are unique only within one BPMN
 * document, so several process definitions may use the same event.
 */
public final class EventNames {

    private static final String MESSAGE_PREFIX = "bpmn:message:";
    private static final String SIGNAL_PREFIX = "bpmn:signal:";

    private EventNames() {
        // static helpers only
    }

    /**
     * @param messageId the id of a {@code message} root element
     * @return the name of the event of that message
     */
    public static String message(final String messageId) {
        return EventNames.MESSAGE_PREFIX + messageId;
    }

    /**
     * @param signalId the id of a {@code signal} root element
     * @return the name of the event of that signal
     */
    public static String signal(final String signalId) {
        return EventNames.SIGNAL_PREFIX + signalId;
    }

    /**
     * @param definition an event definition of a start, end or other event
     * @return the name of the event of a message or signal event definition, empty for all other event definitions
     * @throws ProcessEngineException if a message or signal event definition has no {@code messageRef} or
     *             {@code signalRef}
     */
    public static Optional<String> eventName(final EventDefinition definition) throws ProcessEngineException {
        if (definition instanceof final MessageEventDefinition message) {
            return Optional.of(EventNames.message(EventNames.messageId(message)));
        }
        if (definition instanceof final SignalEventDefinition signal) {
            return Optional.of(EventNames.signal(EventNames.signalId(signal)));
        }
        return Optional.empty();
    }

    /**
     * @param definition a message event definition
     * @return the id of the {@code message} it refers to
     * @throws ProcessEngineException if it has no {@code messageRef}
     */
    public static String messageId(final MessageEventDefinition definition) throws ProcessEngineException {
        return EventNames.referencedId(definition.getMessageRef(), "messageRef");
    }

    /**
     * @param definition a signal event definition
     * @return the id of the {@code signal} it refers to
     * @throws ProcessEngineException if it has no {@code signalRef}
     */
    public static String signalId(final SignalEventDefinition definition) throws ProcessEngineException {
        return EventNames.referencedId(definition.getSignalRef(), "signalRef");
    }

    private static String referencedId(final QName reference, final String attribute) throws ProcessEngineException {
        if (reference == null || reference.getLocalPart().isBlank()) {
            throw new ProcessEngineException("The event definition has no " + attribute + ".");
        }
        return reference.getLocalPart();
    }
}
