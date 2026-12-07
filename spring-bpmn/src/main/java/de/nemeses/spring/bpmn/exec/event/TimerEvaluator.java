package de.nemeses.spring.bpmn.exec.event;

import java.time.Instant;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalAmount;
import java.util.Collection;
import java.util.Date;
import java.util.Map;

import org.springframework.stereotype.Component;

import de.nemeses.spring.bpmn.exec.ConditionEvaluator;
import de.nemeses.spring.bpmn.exec.EventDefinitions;
import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.model.bpmn20.CatchEvent;
import de.nemeses.spring.bpmn.model.bpmn20.Definitions;
import de.nemeses.spring.bpmn.model.bpmn20.EventDefinition;
import de.nemeses.spring.bpmn.model.bpmn20.Expression;
import de.nemeses.spring.bpmn.model.bpmn20.TimerEventDefinition;

/**
 * Determines the time of the timer of an {@code intermediateCatchEvent} or {@code boundaryEvent} when the event or its
 * activity is reached, and its first occurrence.
 * <p>
 * The event must have exactly one event definition, a {@code timerEventDefinition}; every other event definition is
 * not supported yet. Its {@code timeDate}, {@code timeDuration} or {@code timeCycle} is an ISO 8601 value
 * ({@link TimerSchedule}) or a SpEL expression wrapped in <code>${...}</code>, which the {@link ConditionEvaluator}
 * evaluates once against the process variables. The expression must yield a text with an ISO 8601 value, a
 * {@link Date}, or a {@code java.time} date or amount, whose {@code toString()} is ISO 8601. A {@code timeCycle} is only
 * allowed where the caller allows it.
 */
@Component
class TimerEvaluator {

    private static final String TEMPLATE_PREFIX = "${";
    private static final String TEMPLATE_SUFFIX = "}";

    private final ConditionEvaluator conditions;

    TimerEvaluator(final ConditionEvaluator conditions) {
        this.conditions = conditions;
    }

    /**
     * Evaluates the time of the timer of an event and calculates its first occurrence ({@link TimerSchedule#first}).
     *
     * @param event the event
     * @param document the document of the event
     * @param language the default expression language of the document
     * @param variables the process variables
     * @param reached the time the event or its activity was reached
     * @param cycleAllowed whether the timer may be a {@code timeCycle}
     * @return the evaluated timer with its first occurrence
     * @throws ProcessEngineException if the event has another or no event definition, the expression cannot be
     *             evaluated, the time is invalid or a {@code timeCycle} is not allowed
     */
    EvaluatedTimer evaluate(final CatchEvent event, final Definitions document, final String language,
            final Map<String, Object> variables, final Instant reached, final boolean cycleAllowed)
            throws ProcessEngineException {
        final TimerEventDefinition definition = TimerEvaluator.timer(event, document);
        final TimerSchedule.Kind kind = TimerSchedule.Timer.kind(definition);
        if (kind == TimerSchedule.Kind.CYCLE && !cycleAllowed) {
            throw new ProcessEngineException("Event '" + event.getId()
                    + "' has a timeCycle, which is only allowed for non-interrupting boundary events.");
        }
        final TimerSchedule.Timer timer = new TimerSchedule.Timer(kind,
                this.value(event, TimerSchedule.Timer.expression(definition), language, variables));
        try {
            return new EvaluatedTimer(timer, TimerSchedule.first(timer, reached).orElse(null));
        } catch (final ProcessEngineException e) {
            throw new ProcessEngineException("The timer of event '" + event.getId() + "' is invalid.", e);
        }
    }

    /**
     * @return the only event definition of the event, a timer
     * @throws ProcessEngineException if the event has none, several or another one
     */
    private static TimerEventDefinition timer(final CatchEvent event, final Definitions document)
            throws ProcessEngineException {
        final Collection<EventDefinition> definitions = EventDefinitions.definitions(event, document);
        if (definitions.size() == 1 && definitions.iterator().next() instanceof final TimerEventDefinition timer) {
            return timer;
        }
        final String kind = event.getClass().getSimpleName() + " '" + event.getId() + "'";
        if (definitions.isEmpty()) {
            throw new ProcessEngineException(kind + " has no event definition, which is not supported yet.");
        }
        if (definitions.size() > 1) {
            throw new ProcessEngineException(kind + " has several event definitions, which is not supported yet.");
        }
        throw new ProcessEngineException(kind + " has a "
                + definitions.iterator().next().getClass().getSimpleName() + ", which is not supported yet.");
    }

    private String value(final CatchEvent event, final Expression expression, final String language,
            final Map<String, Object> variables) throws ProcessEngineException {
        final String text = TimerSchedule.text(expression);
        if (!text.startsWith(TEMPLATE_PREFIX) || !text.endsWith(TEMPLATE_SUFFIX)) {
            return text;
        }
        final String description = "time of event '" + event.getId() + "'";
        final Object value = this.conditions.value(description, expression, language, variables);
        return switch (value) {
        case final CharSequence chars -> chars.toString().strip();
        case final Date date -> date.toInstant().toString();
        case final TemporalAccessor date -> date.toString();
        case final TemporalAmount amount -> amount.toString();
        case null, default -> throw new ProcessEngineException("The " + description + " '" + text
                + "' did not yield a text, date or duration but " + value + ".");
        };
    }

    /**
     * The time of a timer, evaluated when its event or activity was reached.
     *
     * @param timer the time
     * @param first the first occurrence, {@code null} if a cycle has none
     */
    record EvaluatedTimer(TimerSchedule.Timer timer, Instant first) {
    }
}
