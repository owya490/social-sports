package com.functions.events.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.utils.RecurrenceScheduleTimes;

public class DueRuleTest {
    // Sessions start at 19:00 Sydney time and open 6 days before.
    private static final LocalDate DATE = LocalDate.of(2026, 12, 21);
    private static final LocalDate CREATE_DATE = LocalDate.of(2026, 12, 15);
    private static final Instant CRON_RUN = Instant.parse("2026-12-14T13:00:00Z");
    private static final Instant START = Instant.parse("2026-12-21T08:00:00Z");

    @Test
    public void createDateIsDateMinusCreateDaysBefore() {
        assertEquals(CREATE_DATE, DueRule.createDate(schedule(Map.of()), DATE));
    }

    @Test
    public void isDueFromCreateDateUntilDeadline() {
        RecurrenceSchedule schedule = schedule(Map.of("2026-12-21", scheduled()));

        assertFalse(DueRule.isDue(schedule, true, DATE, Duration.ZERO, CREATE_DATE.minusDays(1), CRON_RUN));
        assertTrue(DueRule.isDue(schedule, true, DATE, Duration.ZERO, CREATE_DATE, CRON_RUN));
        assertTrue(DueRule.isDue(schedule, true, DATE, Duration.ZERO, DATE, START.minusSeconds(1)));
        assertFalse(DueRule.isDue(schedule, true, DATE, Duration.ZERO, DATE, START));
    }

    @Test
    public void isDueUsesRegistrationDeadlineOffset() {
        RecurrenceSchedule schedule = schedule(Map.of("2026-12-21", scheduled()));
        Duration twoHoursBefore = Duration.ofHours(-2);

        assertTrue(DueRule.isDue(schedule, true, DATE, twoHoursBefore, DATE, START.minus(Duration.ofHours(2)).minusSeconds(1)));
        assertFalse(DueRule.isDue(schedule, true, DATE, twoHoursBefore, DATE, START.minus(Duration.ofHours(2))));
    }

    @Test
    public void isNotDueWhenGenerationIsOffOrDateIsNotScheduled() {
        RecurrenceSchedule schedule = schedule(Map.of(
                "2026-12-21", scheduled(),
                "2026-12-22", created(),
                "2026-12-23", cancelled()));

        assertFalse(DueRule.isDue(schedule, false, DATE, Duration.ZERO, CREATE_DATE, CRON_RUN));
        assertFalse(DueRule.isDue(schedule, true, DATE.plusDays(1), Duration.ZERO, DATE, CRON_RUN));
        assertFalse(DueRule.isDue(schedule, true, DATE.plusDays(2), Duration.ZERO, DATE, CRON_RUN));
        assertFalse(DueRule.isDue(schedule, true, DATE.plusDays(3), Duration.ZERO, DATE, CRON_RUN));
    }

    @Test
    public void isDueInTheSeriesTimeZone() {
        // 19:00 in Perth on 21 December is 11:00Z.
        RecurrenceSchedule schedule = schedule(Map.of("2026-12-21", scheduled())).toBuilder()
                .timeZone("Australia/Perth").createDaysBefore(0).build();
        Instant perthStart = Instant.parse("2026-12-21T11:00:00Z");

        assertTrue(DueRule.isDue(schedule, true, DATE, Duration.ZERO, DATE, perthStart.minusSeconds(1)));
        assertFalse(DueRule.isDue(schedule, true, DATE, Duration.ZERO, DATE, perthStart));
        assertTrue(DueRule.isDue(schedule, true, DATE, Duration.ofHours(1), DATE, perthStart.plusSeconds(1)));
    }

    @Test(expected = NullPointerException.class)
    public void rejectsScheduleWithoutCreateDaysBefore() {
        DueRule.createDate(schedule(Map.of()).toBuilder().createDaysBefore(null).build(), DATE);
    }

    @Test
    public void isExpiredOnlyForScheduledDateWithPastDeadline() {
        RecurrenceSchedule schedule = schedule(Map.of("2026-12-21", scheduled(), "2026-12-14", created()));

        assertFalse(RecurrenceScheduleTimes.isExpired(schedule, DATE, Duration.ZERO, START.minusSeconds(1)));
        assertTrue(RecurrenceScheduleTimes.isExpired(schedule, DATE, Duration.ZERO, START));
        assertFalse(RecurrenceScheduleTimes.isExpired(schedule, LocalDate.of(2026, 12, 14), Duration.ZERO, START));
    }

    @Test
    public void isFirstMissedDayOnlyOnDayAfterCreateDate() {
        RecurrenceSchedule schedule = schedule(Map.of("2026-12-21", scheduled()));

        assertFalse(DueRule.isFirstMissedDay(schedule, true, DATE, CREATE_DATE));
        assertTrue(DueRule.isFirstMissedDay(schedule, true, DATE, CREATE_DATE.plusDays(1)));
        assertFalse(DueRule.isFirstMissedDay(schedule, true, DATE, CREATE_DATE.plusDays(2)));
    }

    @Test
    public void isNotFirstMissedDayWhenGenerationIsOffOrDateWasCreated() {
        RecurrenceSchedule schedule = schedule(Map.of("2026-12-21", scheduled(), "2026-12-22", created()));

        assertFalse(DueRule.isFirstMissedDay(schedule, false, DATE, CREATE_DATE.plusDays(1)));
        assertFalse(DueRule.isFirstMissedDay(schedule, true, DATE.plusDays(1), CREATE_DATE.plusDays(2)));
    }

    @Test
    public void isExpiredAtCreateWhenDeadlineIsNotAfterCreateDayStart() {
        RecurrenceSchedule schedule = schedule(Map.of("2026-12-21", scheduled()));
        // 00:00 Sydney on the create date, 15 December, is 2026-12-14T13:00:00Z.
        Duration deadlineAtCreateDayStart = Duration.between(START, CRON_RUN);

        assertFalse(DueRule.isExpiredAtCreate(schedule, DATE, Duration.ZERO));
        assertTrue(DueRule.isExpiredAtCreate(schedule, DATE, deadlineAtCreateDayStart));
        assertFalse(DueRule.isExpiredAtCreate(schedule, DATE, deadlineAtCreateDayStart.plusSeconds(1)));
    }

    @Test
    public void firstMissedDayOfDateExpiredAtCreateIsAWarning() {
        // The deadline is 7 days before the start, so the date expired before its create date.
        RecurrenceSchedule schedule = schedule(Map.of("2026-12-21", scheduled()));
        Duration sevenDaysBefore = Duration.ofDays(-7);

        assertFalse(DueRule.isDue(schedule, true, DATE, sevenDaysBefore, CREATE_DATE, CRON_RUN));
        assertTrue(DueRule.isFirstMissedDay(schedule, true, DATE, CREATE_DATE.plusDays(1)));
        assertTrue(DueRule.isExpiredAtCreate(schedule, DATE, sevenDaysBefore));
    }

    @Test
    public void listsDueAndFirstMissedDatesInDateOrder() {
        RecurrenceSchedule schedule = schedule(Map.of(
                "2026-12-28", scheduled(),
                "2026-12-21", scheduled(),
                "2026-12-20", scheduled(),
                "2026-12-19", created()));

        assertEquals(List.of(LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 21)),
                DueRule.dueDates(schedule, true, Duration.ZERO, CREATE_DATE, CRON_RUN));
        assertEquals(List.of(LocalDate.of(2026, 12, 20)),
                DueRule.firstMissedDayDates(schedule, true, CREATE_DATE));
    }

    @Test
    public void canStillCreateWhileAScheduledDateIsNotExpired() {
        RecurrenceSchedule schedule = schedule(Map.of("2026-12-21", scheduled(), "2026-12-14", created()));

        assertTrue(DueRule.hasDateThatCanStillBeCreated(schedule, Duration.ZERO, START.minusSeconds(1)));
        assertFalse(DueRule.hasDateThatCanStillBeCreated(schedule, Duration.ZERO, START));
        assertFalse(DueRule.hasDateThatCanStillBeCreated(schedule(Map.of("2026-12-21", cancelled())),
                Duration.ZERO, CRON_RUN));
    }

    @Test
    public void canStillCreateBeforeCreateDateOnlyIfDeadlineIsAfterCreateMidnight() {
        RecurrenceSchedule schedule = schedule(Map.of("2026-12-21", scheduled()));
        Instant dayBeforeCreate = CRON_RUN.minus(Duration.ofDays(1));

        assertFalse(DueRule.hasDateThatCanStillBeCreated(schedule, Duration.ofDays(-7), dayBeforeCreate));
        assertTrue(DueRule.hasDateThatCanStillBeCreated(schedule, Duration.ofDays(-6), dayBeforeCreate));
    }

    private static RecurrenceSchedule schedule(Map<String, RecurrenceDate> dates) {
        return RecurrenceSchedule.builder()
                .dates(dates)
                .startTime("19:00")
                .timeZone("Australia/Sydney")
                .createDaysBefore(6)
                .version(1L)
                .build();
    }

    private static RecurrenceDate scheduled() {
        return RecurrenceDate.builder().status(RecurrenceDateStatus.SCHEDULED).build();
    }

    private static RecurrenceDate created() {
        return RecurrenceDate.builder().status(RecurrenceDateStatus.CREATED).eventId("event-1").build();
    }

    private static RecurrenceDate cancelled() {
        return RecurrenceDate.builder().status(RecurrenceDateStatus.CANCELLED).build();
    }
}
