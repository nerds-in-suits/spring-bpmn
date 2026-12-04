package de.nemeses.spring.bpmn.exec.event;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import de.nemeses.spring.bpmn.exec.ProcessEngineException;
import de.nemeses.spring.bpmn.model.bpmn20.Expression;
import de.nemeses.spring.bpmn.model.bpmn20.TimerEventDefinition;

class TimerScheduleTest {

    private static final Instant BASE = Instant.parse("2026-01-31T10:00:00Z");

    private static Expression expression(final String text) {
        final Expression expression = new Expression();
        expression.getContent().add(text);
        return expression;
    }

    private static TimerEventDefinition date(final String text) {
        final TimerEventDefinition timer = new TimerEventDefinition();
        timer.setTimeDate(TimerScheduleTest.expression(text));
        return timer;
    }

    private static TimerEventDefinition duration(final String text) {
        final TimerEventDefinition timer = new TimerEventDefinition();
        timer.setTimeDuration(TimerScheduleTest.expression(text));
        return timer;
    }

    private static TimerEventDefinition cycle(final String text) {
        final TimerEventDefinition timer = new TimerEventDefinition();
        timer.setTimeCycle(TimerScheduleTest.expression(text));
        return timer;
    }

    private static void assertNext(final String expected, final TimerEventDefinition timer, final String after)
            throws ProcessEngineException {
        Assertions.assertEquals(Optional.ofNullable(expected).map(Instant::parse),
                TimerSchedule.next(timer, TimerScheduleTest.BASE, Instant.parse(after)));
    }

    private static void assertInvalid(final TimerEventDefinition timer) {
        Assertions.assertThrows(ProcessEngineException.class,
                () -> TimerSchedule.next(timer, TimerScheduleTest.BASE, TimerScheduleTest.BASE));
    }

    @Test
    void dateOccursOnce() throws ProcessEngineException {
        final TimerEventDefinition timer = TimerScheduleTest.date(" 2026-03-01T08:00:00+01:00 ");
        TimerScheduleTest.assertNext("2026-03-01T07:00:00Z", timer, "2026-03-01T06:59:59Z");
        TimerScheduleTest.assertNext(null, timer, "2026-03-01T07:00:00Z");
    }

    @Test
    void dateWithoutOffsetIsInDefaultZone() throws ProcessEngineException {
        final String local = "2026-03-01T08:00:00";
        TimerScheduleTest.assertNext(LocalDateTime.parse(local).atZone(ZoneId.systemDefault()).toInstant().toString(),
                TimerScheduleTest.date(local), "2026-01-01T00:00:00Z");
    }

    @Test
    void durationOccursOnce() throws ProcessEngineException {
        final TimerEventDefinition timer = TimerScheduleTest.duration("P1DT2H");
        TimerScheduleTest.assertNext("2026-02-01T12:00:00Z", timer, "2026-01-31T10:00:00Z");
        TimerScheduleTest.assertNext(null, timer, "2026-02-01T12:00:00Z");
    }

    @Test
    void cycleContinuesWithNextOccurrence() throws ProcessEngineException {
        final TimerEventDefinition unlimited = TimerScheduleTest.cycle("R/PT1H");
        TimerScheduleTest.assertNext("2026-01-31T11:00:00Z", unlimited, "2026-01-31T10:00:00Z");
        TimerScheduleTest.assertNext("2026-01-31T12:00:00Z", unlimited, "2026-01-31T11:00:00Z");
        TimerScheduleTest.assertNext("2036-05-05T06:00:00Z", unlimited, "2036-05-05T05:59:59Z");

        final TimerEventDefinition limited = TimerScheduleTest.cycle("R2/PT1H");
        TimerScheduleTest.assertNext("2026-01-31T12:00:00Z", limited, "2026-01-31T11:30:00Z");
        TimerScheduleTest.assertNext(null, limited, "2026-01-31T12:00:00Z");
        TimerScheduleTest.assertNext(null, TimerScheduleTest.cycle("R0/PT1H"), "2026-01-31T10:00:00Z");
    }

    @Test
    void cycleWithStartBeginsThere() throws ProcessEngineException {
        final TimerEventDefinition timer = TimerScheduleTest.cycle("R3/2026-01-31T12:00:00Z/P1M");
        TimerScheduleTest.assertNext("2026-01-31T12:00:00Z", timer, "2025-01-01T00:00:00Z");
        TimerScheduleTest.assertNext("2026-02-28T12:00:00Z", timer, "2026-01-31T12:00:00Z");
        TimerScheduleTest.assertNext("2026-03-31T12:00:00Z", timer, "2026-02-28T12:00:00Z");
        TimerScheduleTest.assertNext(null, timer, "2026-03-31T12:00:00Z");
    }

    @Test
    void invalidTimersFail() {
        TimerScheduleTest.assertInvalid(new TimerEventDefinition());
        TimerScheduleTest.assertInvalid(TimerScheduleTest.date("tomorrow"));
        TimerScheduleTest.assertInvalid(TimerScheduleTest.date("+999999999-01-01T00:00:00Z"));
        TimerScheduleTest.assertInvalid(TimerScheduleTest.duration("PT0S"));
        TimerScheduleTest.assertInvalid(TimerScheduleTest.duration("-PT1H"));
        TimerScheduleTest.assertInvalid(TimerScheduleTest.duration("P"));
        TimerScheduleTest.assertInvalid(TimerScheduleTest.duration("P999999999Y"));
        TimerScheduleTest.assertInvalid(TimerScheduleTest.cycle("0 0 12 * * ?"));
        TimerScheduleTest.assertInvalid(TimerScheduleTest.cycle("PT1H"));
        TimerScheduleTest.assertInvalid(TimerScheduleTest.cycle("R/PT1H/2026-01-31T12:00:00Z"));
        TimerScheduleTest.assertInvalid(TimerScheduleTest.cycle("R99999999999999999999/PT1H"));
    }
}
