package de.nemeses.spring.bpmn.dmn.feel;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.Period;
import java.time.temporal.ChronoUnit;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalAmount;

import de.nemeses.spring.bpmn.exec.ProcessEngineException;

/**
 * The FEEL arithmetic operators {@code +}, {@code -}, {@code *}, {@code /} and {@code **}.
 * <p>
 * Numbers are calculated as {@link BigDecimal} with {@link MathContext#DECIMAL128}; other {@link Number}s are converted
 * first. Dates, times and durations ({@link FeelTemporals}) calculate as in FEEL: the difference of two dates, times or
 * dates and times is a {@link Duration}, a date, time or date and time plus or minus a duration is of its type (a date
 * stays a date), durations of the same kind add up, and durations are multiplied and divided by numbers. A string that
 * meets one of them is parsed first ({@link FeelTemporals#convertForArithmetic(Object, Object)}); two strings are
 * concatenated with {@code +}. Any other combination, a {@code null} operand and a division by zero are {@code null}.
 */
final class FeelArithmetic {

    private static final MathContext CONTEXT = MathContext.DECIMAL128;
    private static final BigDecimal NANOS_PER_SECOND = BigDecimal.valueOf(1_000_000_000L);

    private FeelArithmetic() {
        // static methods only
    }

    /**
     * @param value any value
     * @return the number as {@link BigDecimal}, {@code null} if the value is no {@link Number}
     */
    static BigDecimal number(final Object value) {
        return switch (value) {
        case final BigDecimal number -> number;
        case final BigInteger number -> new BigDecimal(number);
        case Double _, Float _ -> Double.isFinite(((Number) value).doubleValue()) ? new BigDecimal(value.toString())
                : null;
        case final Number number -> BigDecimal.valueOf(number.longValue());
        case null, default -> null;
        };
    }

    /**
     * @param left the left operand
     * @param operator {@code +}, {@code -}, {@code *}, {@code /} or {@code **}
     * @param right the right operand
     * @return the result, {@code null} if the operation is not defined for the operands
     * @throws ProcessEngineException if a string cannot be parsed as the date, time or duration it meets
     */
    static Object calculate(final Object left, final String operator, final Object right)
            throws ProcessEngineException {
        if (left == null || right == null) {
            return null;
        }
        final Object first = FeelTemporals.convertForArithmetic(left, right);
        final Object second = FeelTemporals.convertForArithmetic(right, left);
        final BigDecimal firstNumber = FeelArithmetic.number(first);
        final BigDecimal secondNumber = FeelArithmetic.number(second);
        if (firstNumber != null && secondNumber != null) {
            return FeelArithmetic.numbers(firstNumber, operator, secondNumber);
        }
        if (first instanceof final String text && second instanceof final String other) {
            return "+".equals(operator) ? text + other : null;
        }
        return FeelArithmetic.temporals(first, operator, second);
    }

    private static Object temporals(final Object first, final String operator, final Object second) {
        try {
            return switch (operator) {
            case "+" -> FeelArithmetic.add(first, second);
            case "-" -> FeelArithmetic.subtract(first, second);
            case "*" -> FeelArithmetic.multiply(first, second);
            case "/" -> FeelArithmetic.divide(first, second);
            default -> null;
            };
        } catch (final DateTimeException | ArithmeticException e) {
            return null;
        }
    }

    /**
     * @return the negated number or duration, {@code null} for anything else
     */
    static Object negate(final Object value) {
        return switch (value) {
        case final Duration duration -> duration.negated();
        case final Period period -> period.negated();
        case null -> null;
        default -> {
            final BigDecimal number = FeelArithmetic.number(value);
            yield number == null ? null : number.negate(CONTEXT);
        }
        };
    }

    private static BigDecimal numbers(final BigDecimal left, final String operator, final BigDecimal right) {
        return switch (operator) {
        case "+" -> left.add(right, CONTEXT);
        case "-" -> left.subtract(right, CONTEXT);
        case "*" -> left.multiply(right, CONTEXT);
        case "/" -> right.signum() == 0 ? null : left.divide(right, CONTEXT);
        case "**" -> FeelArithmetic.power(left, right);
        default -> null;
        };
    }

    private static BigDecimal power(final BigDecimal base, final BigDecimal exponent) {
        try {
            return base.pow(exponent.intValueExact(), CONTEXT);
        } catch (final ArithmeticException e) {
            final double result = Math.pow(base.doubleValue(), exponent.doubleValue());
            return Double.isFinite(result) ? new BigDecimal(result, CONTEXT) : null;
        }
    }

    private static Object add(final Object left, final Object right) {
        return switch (left) {
        case final Duration duration when right instanceof final Duration other -> duration.plus(other);
        case final Period period when right instanceof final Period other -> period.plus(other).normalized();
        case final Temporal temporal when right instanceof final TemporalAmount amount ->
            FeelArithmetic.plus(temporal, amount);
        case final TemporalAmount amount when right instanceof final Temporal temporal ->
            FeelArithmetic.plus(temporal, amount);
        default -> null;
        };
    }

    private static Object subtract(final Object left, final Object right) {
        return switch (left) {
        case final Duration duration when right instanceof final Duration other -> duration.minus(other);
        case final Period period when right instanceof final Period other -> period.minus(other).normalized();
        case final Temporal temporal when right instanceof final TemporalAmount amount ->
            FeelArithmetic.plus(temporal, FeelArithmetic.negated(amount));
        case final Temporal temporal when right instanceof final Temporal other ->
            FeelArithmetic.difference(temporal, other);
        default -> null;
        };
    }

    private static Duration difference(final Temporal left, final Temporal right) {
        if (left instanceof final LocalDate date && right instanceof final LocalDate other) {
            return Duration.ofDays(ChronoUnit.DAYS.between(other, date));
        }
        return Duration.between(FeelArithmetic.dateTime(right), FeelArithmetic.dateTime(left));
    }

    private static TemporalAmount negated(final TemporalAmount amount) {
        return amount instanceof final Duration duration ? duration.negated() : ((Period) amount).negated();
    }

    private static Object plus(final Temporal temporal, final TemporalAmount amount) {
        if (temporal instanceof final LocalDate date && amount instanceof final Duration duration) {
            return date.atStartOfDay().plus(duration).toLocalDate();
        }
        return temporal.plus(amount);
    }

    /**
     * @return a date as midnight of that day, anything else unchanged
     */
    private static Temporal dateTime(final Temporal temporal) {
        return temporal instanceof final LocalDate date ? date.atStartOfDay() : temporal;
    }

    private static Object multiply(final Object left, final Object right) {
        final BigDecimal factor = FeelArithmetic.number(right);
        if (factor == null) {
            final BigDecimal other = FeelArithmetic.number(left);
            return other == null ? null : FeelArithmetic.scale(right, other);
        }
        return FeelArithmetic.scale(left, factor);
    }

    private static Object divide(final Object left, final Object right) {
        final BigDecimal divisor = FeelArithmetic.number(right);
        if (divisor != null) {
            return divisor.signum() == 0 ? null : FeelArithmetic.scale(left, BigDecimal.ONE.divide(divisor, CONTEXT));
        }
        final BigDecimal dividend = FeelArithmetic.size(left);
        final BigDecimal size = FeelArithmetic.size(right);
        if (dividend == null || size == null || size.signum() == 0 || !left.getClass().equals(right.getClass())) {
            return null;
        }
        return dividend.divide(size, CONTEXT);
    }

    /**
     * @return the nanoseconds of a {@link Duration}, the months of a {@link Period}, else {@code null}
     */
    private static BigDecimal size(final Object amount) {
        return switch (amount) {
        case final Duration duration -> FeelArithmetic.nanos(duration);
        case final Period period -> BigDecimal.valueOf(period.toTotalMonths());
        case null, default -> null;
        };
    }

    /**
     * @return the duration multiplied by the factor, {@code null} if the value is no duration
     */
    private static Object scale(final Object value, final BigDecimal factor) {
        return switch (value) {
        case final Duration duration -> {
            final BigDecimal nanos = FeelArithmetic.nanos(duration).multiply(factor, CONTEXT);
            final BigDecimal[] parts = nanos.divideAndRemainder(NANOS_PER_SECOND);
            yield Duration.ofSeconds(parts[0].longValueExact(), parts[1].longValue());
        }
        case final Period period -> Period
                .ofMonths(BigDecimal.valueOf(period.toTotalMonths()).multiply(factor, CONTEXT).intValue())
                .normalized();
        case null, default -> null;
        };
    }

    private static BigDecimal nanos(final Duration duration) {
        return BigDecimal.valueOf(duration.getSeconds()).multiply(NANOS_PER_SECOND)
                .add(BigDecimal.valueOf(duration.getNano()));
    }
}
