package de.nemeses.spring.bpmn.dmn.feel;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetTime;
import java.time.Period;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.util.Arrays;
import java.util.Collection;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import de.nemeses.spring.bpmn.exec.ProcessEngineException;

/**
 * The functions that the SpEL of {@link FeelConverter} calls for what SpEL cannot express itself with FEEL semantics.
 * <p>
 * Each public method is passed to the evaluation of converted expressions as SpEL function {@code #feel$<name>}
 * ({@link #FUNCTIONS}, see {@link FeelDmnPreProcessor#functions()}), which the restricted context of the
 * {@link de.nemeses.spring.bpmn.exec.ConditionEvaluator} allows. Numbers are exact decimals
 * ({@link FeelArithmetic}), comparisons follow {@link FeelComparison}, dates, times and durations {@link FeelTemporals}.
 * A string that cannot be parsed as the date, time or duration it meets fails with a {@link ProcessEngineException}
 * naming the string.
 */
final class FeelFunctions {

    /** The prefix of the SpEL variables under which the functions are passed. */
    static final String PREFIX = "feel$";

    /** The functions by the name of their SpEL variable, to put into the variables of the evaluation. */
    static final Map<String, Method> FUNCTIONS = Arrays.stream(FeelFunctions.class.getDeclaredMethods())
            .filter(method -> Modifier.isPublic(method.getModifiers()))
            .collect(Collectors.toUnmodifiableMap(method -> PREFIX + method.getName(), method -> method));

    private FeelFunctions() {
        // static methods only
    }

    /**
     * Reads a name, so that a name that is not in scope fails instead of reading {@code null}.
     *
     * @param scope the variables of the evaluation, the root object of the SpEL
     * @param name the name
     * @return the value of the name, may be {@code null}
     * @throws ProcessEngineException if the name is not in scope
     */
    public static Object variable(final Map<?, ?> scope, final String name) throws ProcessEngineException {
        if (!scope.containsKey(name)) {
            throw new ProcessEngineException("The name '" + name + "' is unknown.");
        }
        return scope.get(name);
    }

    /**
     * @param text a FEEL number literal
     * @return the number
     */
    public static BigDecimal number(final String text) {
        return new BigDecimal(text);
    }

    /**
     * @param text the text of an {@code @"..."} literal
     * @return the date, time, date and time or duration
     * @throws ProcessEngineException if the text cannot be parsed
     */
    public static Object literal(final String text) throws ProcessEngineException {
        return FeelTemporals.literal(text);
    }

    /**
     * FEEL {@code date(from)}.
     *
     * @param from a string, date or date and time
     * @return the date, {@code null} for {@code null}
     * @throws ProcessEngineException if the value cannot be converted
     */
    public static LocalDate date(final Object from) throws ProcessEngineException {
        return switch (from) {
        case null -> null;
        case final String text -> FeelTemporals.date(text);
        case final TemporalAccessor temporal -> FeelFunctions.convert(from, "date", () -> LocalDate.from(temporal));
        default -> throw FeelFunctions.unconvertible(from, "date");
        };
    }

    /**
     * FEEL {@code date(year, month, day)}.
     *
     * @return the date, {@code null} if an argument is {@code null}
     * @throws ProcessEngineException if the arguments are no valid date
     */
    public static LocalDate dateOf(final Object year, final Object month, final Object day)
            throws ProcessEngineException {
        final BigDecimal[] parts = {FeelArithmetic.number(year), FeelArithmetic.number(month),
            FeelArithmetic.number(day) };
        if (Arrays.stream(parts).anyMatch(part -> part == null)) {
            return null;
        }
        return FeelFunctions.convert(Arrays.toString(parts), "date",
                () -> LocalDate.of(parts[0].intValueExact(), parts[1].intValueExact(), parts[2].intValueExact()));
    }

    /**
     * FEEL {@code time(from)}.
     *
     * @param from a string, time or date and time
     * @return the time, {@code null} for {@code null}
     * @throws ProcessEngineException if the value cannot be converted
     */
    public static TemporalAccessor time(final Object from) throws ProcessEngineException {
        return switch (from) {
        case null -> null;
        case final String text -> FeelTemporals.time(text);
        case final TemporalAccessor temporal when temporal.isSupported(ChronoField.OFFSET_SECONDS) ->
            FeelFunctions.convert(from, "time", () -> OffsetTime.from(temporal));
        case final TemporalAccessor temporal -> FeelFunctions.convert(from, "time", () -> LocalTime.from(temporal));
        default -> throw FeelFunctions.unconvertible(from, "time");
        };
    }

    /**
     * FEEL {@code date and time(from)}.
     *
     * @param from a string, date or date and time
     * @return the date and time, {@code null} for {@code null}
     * @throws ProcessEngineException if the value cannot be converted
     */
    public static TemporalAccessor dateTime(final Object from) throws ProcessEngineException {
        return switch (from) {
        case null -> null;
        case final String text -> FeelTemporals.dateTime(text);
        case final LocalDate date -> date.atStartOfDay();
        case final TemporalAccessor temporal when temporal.isSupported(ChronoField.EPOCH_DAY)
                && temporal.isSupported(ChronoField.NANO_OF_DAY) -> temporal;
        default -> throw FeelFunctions.unconvertible(from, "date and time");
        };
    }

    /**
     * FEEL {@code date and time(date, time)}.
     *
     * @return the date and time, {@code null} if an argument is {@code null}
     * @throws ProcessEngineException if the values cannot be converted
     */
    public static TemporalAccessor dateTimeOf(final Object date, final Object time) throws ProcessEngineException {
        final LocalDate day = FeelFunctions.date(date);
        return switch (FeelFunctions.time(time)) {
        case null -> null;
        case final OffsetTime offset when day != null -> day.atTime(offset);
        case final LocalTime local when day != null -> day.atTime(local);
        default -> null;
        };
    }

    /**
     * FEEL {@code duration(from)}.
     *
     * @param from a string or duration
     * @return the {@link Duration} or {@link Period}, {@code null} for {@code null}
     * @throws ProcessEngineException if the value cannot be converted
     */
    public static Object duration(final Object from) throws ProcessEngineException {
        return switch (from) {
        case null -> null;
        case final String text -> FeelTemporals.duration(text);
        case Duration _, Period _ -> from;
        default -> throw FeelFunctions.unconvertible(from, "duration");
        };
    }

    /**
     * FEEL {@code years and months duration(from, to)}.
     *
     * @return the whole years and months between the dates, {@code null} if an argument is {@code null}
     * @throws ProcessEngineException if the values are no dates
     */
    public static Period yearsAndMonths(final Object from, final Object to) throws ProcessEngineException {
        final LocalDate start = FeelFunctions.date(from);
        final LocalDate end = FeelFunctions.date(to);
        return start == null || end == null ? null : Period.between(start, end).withDays(0).normalized();
    }

    /**
     * @see FeelArithmetic#calculate(Object, String, Object)
     */
    public static Object calculate(final Object left, final String operator, final Object right)
            throws ProcessEngineException {
        return FeelArithmetic.calculate(left, operator, right);
    }

    /**
     * @see FeelArithmetic#negate(Object)
     */
    public static Object negate(final Object value) {
        return FeelArithmetic.negate(value);
    }

    /**
     * @see FeelComparison#compare(Object, String, Object)
     */
    public static Object compare(final Object left, final String operator, final Object right)
            throws ProcessEngineException {
        return FeelComparison.compare(left, operator, right);
    }

    /**
     * FEEL {@code and}: {@code false} if one operand is {@code false}, {@code true} if both are {@code true}, else
     * {@code null}.
     */
    public static Object conjunction(final Object left, final Object right) {
        if (Boolean.FALSE.equals(left) || Boolean.FALSE.equals(right)) {
            return false;
        }
        return Boolean.TRUE.equals(left) && Boolean.TRUE.equals(right) ? true : null;
    }

    /**
     * FEEL {@code or}: {@code true} if one operand is {@code true}, {@code false} if both are {@code false}, else
     * {@code null}.
     */
    public static Object disjunction(final Object left, final Object right) {
        if (Boolean.TRUE.equals(left) || Boolean.TRUE.equals(right)) {
            return true;
        }
        return Boolean.FALSE.equals(left) && Boolean.FALSE.equals(right) ? false : null;
    }

    /**
     * FEEL {@code not(value)}: the negated boolean, else {@code null}.
     */
    public static Object negation(final Object value) {
        return value instanceof final Boolean bool ? !bool : null;
    }

    /**
     * @return whether the value is {@code true}; {@code null} is not
     */
    public static boolean isTrue(final Object value) {
        return Boolean.TRUE.equals(value);
    }

    /**
     * The unary test of an interval, e.g. {@code [1..10]}.
     *
     * @return whether the value is within the interval; {@code null} never is
     * @throws ProcessEngineException if a string cannot be parsed as the date, time or duration it meets
     */
    public static boolean range(final Object value, final Object low, final boolean lowClosed, final Object high,
            final boolean highClosed) throws ProcessEngineException {
        return FeelFunctions.isTrue(FeelComparison.compare(value, lowClosed ? ">=" : ">", low))
                && FeelFunctions.isTrue(FeelComparison.compare(value, highClosed ? "<=" : "<", high));
    }

    /**
     * The unary test of a plain value: whether the input equals it, or is one of its elements if it is a list.
     *
     * @throws ProcessEngineException if a string cannot be parsed as the date, time or duration it meets
     */
    public static boolean matches(final Object input, final Object value) throws ProcessEngineException {
        if (value instanceof final Collection<?> values && !(input instanceof Collection<?>)) {
            for (final Object element : values) {
                if (FeelComparison.equal(input, element)) {
                    return true;
                }
            }
            return false;
        }
        return FeelComparison.equal(input, value);
    }

    /**
     * @see FeelTemporals#property(Object, String)
     */
    public static Object property(final Object base, final String name) throws ProcessEngineException {
        return FeelTemporals.property(base, name);
    }

    private static <T> T convert(final Object from, final String type, final Supplier<T> conversion)
            throws ProcessEngineException {
        try {
            return conversion.get();
        } catch (final DateTimeException | ArithmeticException e) {
            throw new ProcessEngineException(from + " cannot be converted to a FEEL " + type + ".", e);
        }
    }

    private static ProcessEngineException unconvertible(final Object from, final String type) {
        return new ProcessEngineException(from + " cannot be converted to a FEEL " + type + ".");
    }
}
