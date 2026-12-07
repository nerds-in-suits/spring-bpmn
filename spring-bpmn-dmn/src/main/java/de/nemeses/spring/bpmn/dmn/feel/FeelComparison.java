package de.nemeses.spring.bpmn.dmn.feel;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Period;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;

import de.nemeses.spring.bpmn.exec.ProcessEngineException;

/**
 * The FEEL comparisons {@code =}, {@code !=}, {@code <}, {@code <=}, {@code >} and {@code >=}.
 * <p>
 * Numbers compare by value ({@code 1.0 = 1}), strings, dates, times, dates and times and durations of the same kind
 * compare as such; dates and times with offset or zone compare by their instant. A string that meets a date, time, date
 * and time or duration is parsed first ({@link FeelTemporals#convert(Object, Object)}). Lists are equal if their elements
 * are. {@code null} equals only {@code null}; ordering it, or values that have no order, yields {@code null}.
 */
final class FeelComparison {

    private FeelComparison() {
        // static methods only
    }

    /**
     * @param left the left operand
     * @param operator {@code =}, {@code !=}, {@code <}, {@code <=}, {@code >} or {@code >=}
     * @param right the right operand
     * @return the result, {@code null} if the operands cannot be ordered
     * @throws ProcessEngineException if a string cannot be parsed as the date, time or duration it meets
     */
    static Object compare(final Object left, final String operator, final Object right)
            throws ProcessEngineException {
        if ("=".equals(operator)) {
            return FeelComparison.equal(left, right);
        }
        if ("!=".equals(operator)) {
            return !FeelComparison.equal(left, right);
        }
        final Integer order = FeelComparison.order(left, right);
        if (order == null) {
            return null;
        }
        return switch (operator) {
        case "<" -> order < 0;
        case "<=" -> order <= 0;
        case ">" -> order > 0;
        case ">=" -> order >= 0;
        default -> null;
        };
    }

    /**
     * @return whether the values are equal in FEEL
     * @throws ProcessEngineException if a string cannot be parsed as the date, time or duration it meets
     */
    static boolean equal(final Object left, final Object right) throws ProcessEngineException {
        if (left == null || right == null) {
            return left == null && right == null;
        }
        if (left instanceof final List<?> list && right instanceof final List<?> other) {
            return FeelComparison.equalLists(list, other);
        }
        final Integer order = FeelComparison.order(left, right);
        return order == null ? Objects.equals(left, right) : order == 0;
    }

    private static boolean equalLists(final List<?> left, final List<?> right) throws ProcessEngineException {
        if (left.size() != right.size()) {
            return false;
        }
        final Iterator<?> others = right.iterator();
        for (final Object element : left) {
            if (!FeelComparison.equal(element, others.next())) {
                return false;
            }
        }
        return true;
    }

    /**
     * @return negative, zero or positive as the left value is less than, equal to or greater than the right one,
     *         {@code null} if they cannot be ordered
     */
    private static Integer order(final Object left, final Object right) throws ProcessEngineException {
        if (left == null || right == null) {
            return null;
        }
        final Object first = FeelTemporals.convert(left, right);
        final Object second = FeelTemporals.convert(right, left);
        final BigDecimal firstNumber = FeelArithmetic.number(first);
        final BigDecimal secondNumber = FeelArithmetic.number(second);
        if (firstNumber != null && secondNumber != null) {
            return firstNumber.compareTo(secondNumber);
        }
        return FeelComparison.orderOthers(first, second);
    }

    /**
     * @return the order of two values that are not both numbers, {@code null} if they cannot be ordered
     */
    private static Integer orderOthers(final Object first, final Object second) {
        return switch (first) {
        case final String text when second instanceof final String other -> text.compareTo(other);
        case final Duration duration when second instanceof final Duration other -> duration.compareTo(other);
        case final Period period when second instanceof final Period other ->
            Long.compare(period.toTotalMonths(), other.toTotalMonths());
        case final TemporalAccessor temporal when second instanceof final TemporalAccessor other ->
            FeelComparison.orderTemporals(temporal, other);
        default -> null;
        };
    }

    @SuppressWarnings("unchecked")
    private static Integer orderTemporals(final TemporalAccessor left, final TemporalAccessor right) {
        final boolean instant = left.isSupported(ChronoField.INSTANT_SECONDS);
        if (instant && right.isSupported(ChronoField.INSTANT_SECONDS)) {
            final int seconds = Long.compare(left.getLong(ChronoField.INSTANT_SECONDS),
                    right.getLong(ChronoField.INSTANT_SECONDS));
            return seconds == 0 ? Integer.compare(left.get(ChronoField.NANO_OF_SECOND),
                    right.get(ChronoField.NANO_OF_SECOND)) : seconds;
        }
        final boolean comparable = !instant && left.getClass().equals(right.getClass())
                && left instanceof Comparable<?>;
        return comparable ? ((Comparable<Object>) left).compareTo(right) : null;
    }
}
