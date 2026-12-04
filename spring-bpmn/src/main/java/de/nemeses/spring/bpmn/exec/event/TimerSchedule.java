package de.nemeses.spring.bpmn.exec.event;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.Period;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.Optional;
import java.util.stream.Collectors;

import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.model.bpmn20.Expression;
import de.nemeses.spring.bpmn.model.bpmn20.TimerEventDefinition;

/**
 * The occurrences of a {@code timerEventDefinition}, whose values are ISO 8601:
 * <ul>
 * <li>{@code timeDate}, e.g. {@code 2030-01-31T08:00:00+01:00}: once at that time.</li>
 * <li>{@code timeDuration}, e.g. {@code P1DT12H}: once, that long after the base time.</li>
 * <li>{@code timeCycle} {@code R[n]/<duration>}, e.g. {@code R3/PT1H}: every time the duration has passed since the
 * base time, {@code n} times or without limit.</li>
 * <li>{@code timeCycle} {@code R[n]/<start>/<duration>}: the same, but first at the start.</li>
 * </ul>
 * Dates without offset, and days and months of durations, are those of the default time zone. Every occurrence is
 * calculated from the base time or start, so late tasks do not shift the following ones, and missed occurrences count
 * for {@code n}.
 *
 * @param base the time the occurrences are calculated from
 * @param period the days, months and years between two occurrences
 * @param time the rest of the time between two occurrences
 * @param first the number of intervals between the base and the first occurrence
 * @param last the number of intervals between the base and the last occurrence; less than {@code first} if there is
 *            none
 */
record TimerSchedule(ZonedDateTime base, Period period, Duration time, long first, long last) {

    /**
     * @param timer the timer
     * @param base the base time of durations: the creation date of the process definition
     * @param after the time to look from
     * @return the first occurrence after that time, in milliseconds precision; empty if there is none
     * @throws ProcessEngineException if the timer is invalid
     */
    static Optional<Instant> next(final TimerEventDefinition timer, final Instant base, final Instant after)
            throws ProcessEngineException {
        try {
            return TimerSchedule.parse(timer, base.atZone(ZoneId.systemDefault())).next(after);
        } catch (final DateTimeException | ArithmeticException | IllegalArgumentException e) {
            throw new ProcessEngineException("Invalid timer: " + e.getMessage(), e);
        }
    }

    private static TimerSchedule parse(final TimerEventDefinition timer, final ZonedDateTime base) {
        if (timer.getTimeDate() != null) {
            return new TimerSchedule(TimerSchedule.date(TimerSchedule.text(timer.getTimeDate())), Period.ZERO,
                    Duration.ZERO, 0, 0);
        }
        if (timer.getTimeDuration() != null) {
            return TimerSchedule.repeated(base, TimerSchedule.text(timer.getTimeDuration()), 1, 1);
        }
        if (timer.getTimeCycle() == null) {
            throw new IllegalArgumentException("no timeDate, timeDuration or timeCycle");
        }
        return TimerSchedule.cycle(TimerSchedule.text(timer.getTimeCycle()), base);
    }

    private static TimerSchedule cycle(final String cycle, final ZonedDateTime base) {
        final String[] parts = cycle.split("/", -1);
        if (!parts[0].matches("R\\d*") || parts.length < 2 || parts.length > 3) {
            throw new IllegalArgumentException("'" + cycle + "' is not R[n]/<duration> or R[n]/<start>/<duration>");
        }
        final boolean hasStart = parts.length == 3;
        final long first = hasStart ? 0 : 1;
        return TimerSchedule.repeated(hasStart ? TimerSchedule.date(parts[1]) : base, parts[parts.length - 1], first,
                "R".equals(parts[0]) ? Long.MAX_VALUE : Long.parseLong(parts[0].substring(1)) - 1 + first);
    }

    /**
     * @throws IllegalArgumentException if the duration is not positive
     */
    private static TimerSchedule repeated(final ZonedDateTime base, final String duration, final long first,
            final long last) {
        final int timeIndex = duration.indexOf('T');
        final String days = timeIndex < 0 ? duration : duration.substring(0, timeIndex);
        final Period period = timeIndex >= 0 && "P".equals(days) ? Period.ZERO : Period.parse(days);
        final Duration time = timeIndex < 0 ? Duration.ZERO : Duration.parse("P" + duration.substring(timeIndex));
        if (period.isNegative() || time.isNegative() || period.isZero() && time.isZero()) {
            throw new IllegalArgumentException("duration '" + duration + "' is not positive");
        }
        return new TimerSchedule(base, period, time, first, last);
    }

    private static ZonedDateTime date(final String text) {
        final TemporalAccessor date = DateTimeFormatter.ISO_DATE_TIME.parseBest(text, ZonedDateTime::from,
                LocalDateTime::from);
        return date instanceof final ZonedDateTime zoned ? zoned
                : LocalDateTime.from(date).atZone(ZoneId.systemDefault());
    }

    private static String text(final Expression expression) {
        return expression.getContent().stream()
                .filter(String.class::isInstance)
                .map(String.class::cast)
                .collect(Collectors.joining())
                .strip();
    }

    /**
     * Searches the first occurrence after a time: doubles the number of intervals until the time is passed, then
     * bisects.
     */
    private Optional<Instant> next(final Instant after) {
        long high = this.first;
        if (!this.occurrence(high).isAfter(after)) {
            if (this.first >= this.last) {
                return Optional.empty();
            }
            long low = this.first;
            long step = 1;
            high = low + step;
            while (!this.occurrence(high).isAfter(after)) {
                low = high;
                step *= 2;
                high = low + step;
            }
            while (high - low > 1) {
                final long middle = low + (high - low) / 2;
                if (this.occurrence(middle).isAfter(after)) {
                    high = middle;
                } else {
                    low = middle;
                }
            }
        }
        return high > this.last ? Optional.empty() : Optional.of(this.occurrence(high));
    }

    private Instant occurrence(final long intervals) {
        return Instant.ofEpochMilli(this.base
                .plusMonths(Math.multiplyExact(this.period.toTotalMonths(), intervals))
                .plusDays(Math.multiplyExact((long) this.period.getDays(), intervals))
                .plus(this.time.multipliedBy(intervals))
                .toInstant().toEpochMilli());
    }
}
