package de.nemeses.spring.bpmn.dmn.exec;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Period;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalAmount;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.beans.BeansException;
import org.springframework.beans.PropertyAccessorFactory;

import de.nemeses.spring.bpmn.exec.ProcessEngineException;

/**
 * The FEEL dates, times and durations as {@code java.time} values: parsing, the conversion of strings that meet them
 * and their properties.
 * <ul>
 * <li>A date is a {@link LocalDate}, parsed from {@code "2026-01-31"}.</li>
 * <li>A time is a {@link LocalTime}, or an {@link OffsetTime} if it has an offset, parsed from {@code "10:30:00"} or
 * {@code "10:30:00+01:00"}.</li>
 * <li>A date and time is a {@link LocalDateTime}, an {@link OffsetDateTime} if it has an offset or a
 * {@link ZonedDateTime} if it has a zone, parsed from {@code "2026-01-31T10:30:00"},
 * {@code "2026-01-31T10:30:00Z"} or {@code "2026-01-31T10:30:00@Europe/Berlin"}; a date alone is midnight.</li>
 * <li>A days and time duration is a {@link Duration}, parsed from {@code "P1DT2H"}; a years and months duration is a
 * normalized {@link Period}, parsed from {@code "P1Y2M"}.</li>
 * </ul>
 */
final class FeelTemporals {

    private static final Pattern OFFSET = Pattern.compile(".*(Z|[+-]\\d{2}:\\d{2})$");
    private static final Pattern YEARS_AND_MONTHS = Pattern.compile("-?P(\\d+Y)?(\\d+M)?");
    private static final String ZONE_SEPARATOR = "@";
    private static final Map<String, ChronoField> FIELDS = Map.of("year", ChronoField.YEAR, "month",
            ChronoField.MONTH_OF_YEAR, "day", ChronoField.DAY_OF_MONTH, "weekday", ChronoField.DAY_OF_WEEK, "hour",
            ChronoField.HOUR_OF_DAY, "minute", ChronoField.MINUTE_OF_HOUR, "second", ChronoField.SECOND_OF_MINUTE);

    private FeelTemporals() {
        // static methods only
    }

    /**
     * @return whether the value is a FEEL date, time, date and time or duration
     */
    static boolean isTemporal(final Object value) {
        return value instanceof TemporalAccessor || value instanceof Duration || value instanceof Period;
    }

    /**
     * @param text {@code yyyy-mm-dd}
     * @return the date
     * @throws ProcessEngineException if the text is no date
     */
    static LocalDate date(final String text) throws ProcessEngineException {
        try {
            return LocalDate.parse(text);
        } catch (final DateTimeException e) {
            throw FeelTemporals.invalid(text, "date", e);
        }
    }

    /**
     * @param text a time with optional offset
     * @return a {@link LocalTime} or an {@link OffsetTime}
     * @throws ProcessEngineException if the text is no time
     */
    static TemporalAccessor time(final String text) throws ProcessEngineException {
        try {
            return OFFSET.matcher(text).matches() ? OffsetTime.parse(text) : LocalTime.parse(text);
        } catch (final DateTimeException e) {
            throw FeelTemporals.invalid(text, "time", e);
        }
    }

    /**
     * @param text a date and time with optional offset or {@code @zone}, or a date
     * @return a {@link LocalDateTime}, {@link OffsetDateTime} or {@link ZonedDateTime}
     * @throws ProcessEngineException if the text is no date and time
     */
    static TemporalAccessor dateTime(final String text) throws ProcessEngineException {
        try {
            if (text.contains(ZONE_SEPARATOR)) {
                final int separator = text.indexOf(ZONE_SEPARATOR);
                return LocalDateTime.parse(text.substring(0, separator)).atZone(ZoneId.of(text.substring(separator + 1)));
            }
            if (text.indexOf('T') < 0) {
                return LocalDate.parse(text).atStartOfDay();
            }
            return OFFSET.matcher(text).matches() ? OffsetDateTime.parse(text) : LocalDateTime.parse(text);
        } catch (final DateTimeException e) {
            throw FeelTemporals.invalid(text, "date and time", e);
        }
    }

    /**
     * @param text an ISO 8601 duration, either of years and months or of days and time
     * @return a normalized {@link Period} or a {@link Duration}
     * @throws ProcessEngineException if the text is no duration
     */
    static TemporalAmount duration(final String text) throws ProcessEngineException {
        try {
            if (YEARS_AND_MONTHS.matcher(text).matches() && text.length() > 2) {
                return Period.parse(text).normalized();
            }
            return Duration.parse(text);
        } catch (final DateTimeException e) {
            throw FeelTemporals.invalid(text, "duration", e);
        }
    }

    /**
     * Parses the {@code @"..."} literal by its shape: a duration if it starts with {@code P} or {@code -P}, a date and
     * time if it contains {@code T}, a time if it contains {@code :}, else a date.
     *
     * @param text the text of the literal
     * @return the value
     * @throws ProcessEngineException if the text cannot be parsed as what it looks like
     */
    static Object literal(final String text) throws ProcessEngineException {
        if (text.startsWith("P") || text.startsWith("-P")) {
            return FeelTemporals.duration(text);
        }
        if (text.indexOf('T') >= 0) {
            return FeelTemporals.dateTime(text);
        }
        return text.indexOf(':') >= 0 ? FeelTemporals.time(text) : FeelTemporals.date(text);
    }

    /**
     * Parses a string that is compared with a date, time, date and time or duration as that type.
     *
     * @param value the value to convert
     * @param other the value it meets
     * @return the parsed string, else the value unchanged
     * @throws ProcessEngineException if the string cannot be parsed as the type of the other value
     */
    static Object convert(final Object value, final Object other) throws ProcessEngineException {
        if (!(value instanceof final String text)) {
            return value;
        }
        return switch (other) {
        case LocalDate _ -> FeelTemporals.date(text);
        case LocalTime _ -> FeelTemporals.time(text);
        case OffsetTime _ -> FeelTemporals.time(text);
        case Duration _ -> FeelTemporals.duration(text);
        case Period _ -> FeelTemporals.duration(text);
        case TemporalAccessor _ -> FeelTemporals.dateTime(text);
        case null, default -> value;
        };
    }

    /**
     * Like {@link #convert(Object, Object)}, but in arithmetic a string is parsed as what it looks like
     * ({@link #literal(String)}), because the operands may be of different types, e.g. a date plus a duration.
     *
     * @param value the value to convert
     * @param other the value it meets
     * @return the parsed string if the other value is a date, time, date and time or duration, else the value unchanged
     * @throws ProcessEngineException if the string cannot be parsed as what it looks like
     */
    static Object convertForArithmetic(final Object value, final Object other) throws ProcessEngineException {
        if (value instanceof final String text && FeelTemporals.isTemporal(other)) {
            return FeelTemporals.literal(text);
        }
        return value;
    }

    /**
     * Reads a property: the FEEL properties of dates, times and durations (a string is parsed as what it looks like,
     * see {@link #literal(String)}), the entry of a map, else the bean property.
     *
     * @param base the value whose property is read, may be {@code null}
     * @param name the name of the property
     * @return the property, {@code null} if the value is {@code null} or has no such property
     * @throws ProcessEngineException if a string cannot be parsed
     */
    static Object property(final Object base, final String name) throws ProcessEngineException {
        return switch (base) {
        case null -> null;
        case final Map<?, ?> map -> map.get(name);
        case final String text when !text.isEmpty() && FeelTemporals.isTemporalProperty(name) ->
            FeelTemporals.property(FeelTemporals.literal(text), name);
        case final Duration duration -> FeelTemporals.durationProperty(duration, name);
        case final Period period -> FeelTemporals.periodProperty(period, name);
        case final TemporalAccessor temporal -> FeelTemporals.temporalProperty(temporal, name);
        default -> FeelTemporals.beanProperty(base, name);
        };
    }

    private static boolean isTemporalProperty(final String name) {
        return switch (name) {
        case "year", "month", "day", "weekday", "hour", "minute", "second", "time offset", "timezone", "years",
            "months", "days", "hours", "minutes", "seconds" -> true;
        default -> false;
        };
    }

    private static Object durationProperty(final Duration duration, final String name) {
        return switch (name) {
        case "days" -> BigDecimal.valueOf(duration.toDays());
        case "hours" -> BigDecimal.valueOf(duration.toHoursPart());
        case "minutes" -> BigDecimal.valueOf(duration.toMinutesPart());
        case "seconds" -> BigDecimal.valueOf(duration.toSecondsPart());
        default -> null;
        };
    }

    private static Object periodProperty(final Period period, final String name) {
        return switch (name) {
        case "years" -> BigDecimal.valueOf(period.getYears());
        case "months" -> BigDecimal.valueOf(period.getMonths());
        default -> null;
        };
    }

    private static Object temporalProperty(final TemporalAccessor temporal, final String name) {
        final ChronoField field = FIELDS.get(name);
        if (field != null) {
            return temporal.isSupported(field) ? BigDecimal.valueOf(temporal.get(field)) : null;
        }
        return switch (name) {
        case "time offset" -> temporal.isSupported(ChronoField.OFFSET_SECONDS)
                ? Duration.ofSeconds(temporal.get(ChronoField.OFFSET_SECONDS))
                : null;
        case "timezone" -> temporal instanceof final ZonedDateTime zoned ? zoned.getZone().getId() : null;
        default -> null;
        };
    }

    private static Object beanProperty(final Object base, final String name) {
        try {
            return PropertyAccessorFactory.forBeanPropertyAccess(base).getPropertyValue(name);
        } catch (final BeansException e) {
            return null;
        }
    }

    private static ProcessEngineException invalid(final String text, final String type, final DateTimeException cause) {
        return new ProcessEngineException("The string '" + text + "' is no FEEL " + type + ".", cause);
    }
}
