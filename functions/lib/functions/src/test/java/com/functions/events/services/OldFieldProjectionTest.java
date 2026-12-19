package com.functions.events.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.services.OldFieldProjection.OldFields;
import com.functions.events.utils.RecurrenceScheduleTimes;
import com.google.cloud.Timestamp;

public class OldFieldProjectionTest {
    private static final Instant NOW = Instant.parse("2026-12-19T00:00:00Z");

    @Test
    public void projectsCreatedAndScheduledDatesInOldKeyFormat() {
        RecurrenceSchedule schedule = schedule("19:00", "Australia/Sydney", Map.of(
                "2026-12-21", created("event-1"),
                "2026-12-28", scheduled(),
                "2027-01-04", cancelled()));

        OldFields oldFields = OldFieldProjection.project(schedule, Duration.ZERO, NOW);

        assertEquals(timestamps("2026-12-21T08:00:00Z", "2026-12-28T08:00:00Z"), oldFields.allRecurrences());
        assertEquals(Map.of("2026-12-21 19:00:00 GMT+11", "event-1"), oldFields.pastRecurrences());
    }

    @Test
    public void keepsSeriesTimeAcrossDaylightSaving() {
        RecurrenceSchedule schedule = schedule("19:00", "Australia/Sydney", Map.of(
                "2027-03-29", scheduled(),
                "2027-04-05", scheduled()));

        OldFields oldFields = OldFieldProjection.project(schedule, Duration.ZERO, NOW);

        assertEquals(timestamps("2027-03-29T08:00:00Z", "2027-04-05T09:00:00Z"), oldFields.allRecurrences());
    }

    @Test
    public void leavesOutExpiredDates() {
        // The deadline is two hours before the start.
        RecurrenceSchedule schedule = schedule("19:00", "Australia/Sydney", Map.of(
                "2026-12-21", scheduled(),
                "2026-12-28", scheduled()));

        OldFields atDeadline = OldFieldProjection.project(schedule, Duration.ofHours(-2),
                Instant.parse("2026-12-21T06:00:00Z"));
        OldFields beforeDeadline = OldFieldProjection.project(schedule, Duration.ofHours(-2),
                Instant.parse("2026-12-21T05:59:59Z"));

        assertEquals(timestamps("2026-12-28T08:00:00Z"), atDeadline.allRecurrences());
        assertEquals(timestamps("2026-12-21T08:00:00Z", "2026-12-28T08:00:00Z"), beforeDeadline.allRecurrences());
    }

    @Test
    public void appliesBaseEventDeadlineOffsetToScheduledDate() {
        RecurrenceSchedule schedule = schedule("19:00", "Australia/Sydney", Map.of("2026-12-28", scheduled()));
        Duration offset = RecurrenceScheduleTimes.registrationDeadlineOffset(
                Timestamp.parseTimestamp("2026-12-21T08:00:00Z"),
                Timestamp.parseTimestamp("2026-12-21T06:00:00Z"));

        OldFields beforeDeadline = OldFieldProjection.project(schedule, offset, Instant.parse("2026-12-28T05:59:59Z"));
        OldFields atDeadline = OldFieldProjection.project(schedule, offset, Instant.parse("2026-12-28T06:00:00Z"));

        assertEquals(timestamps("2026-12-28T08:00:00Z"), beforeDeadline.allRecurrences());
        assertEquals(List.of(), atDeadline.allRecurrences());
    }

    @Test
    public void keepsCreatedDatesAfterTheirDeadline() {
        RecurrenceSchedule schedule = schedule("19:00", "Australia/Sydney", Map.of("2026-12-07", created("event-1")));

        OldFields oldFields = OldFieldProjection.project(schedule, Duration.ZERO, NOW);

        assertEquals(timestamps("2026-12-07T08:00:00Z"), oldFields.allRecurrences());
        assertEquals(Map.of("2026-12-07 19:00:00 GMT+11", "event-1"), oldFields.pastRecurrences());
    }

    @Test
    public void keysOtherTimeZonesInSydneyTime() {
        RecurrenceSchedule schedule = schedule("19:00", "Australia/Perth", Map.of("2026-12-21", created("event-1")));

        OldFields oldFields = OldFieldProjection.project(schedule, Duration.ZERO, NOW);

        assertEquals(timestamps("2026-12-21T11:00:00Z"), oldFields.allRecurrences());
        assertEquals(Map.of("2026-12-21 22:00:00 GMT+11", "event-1"), oldFields.pastRecurrences());
    }

    @Test
    public void movesStartInDaylightSavingGapForward() {
        // 02:30 does not exist in Sydney on 4 October 2026; it becomes 03:30 AEDT.
        RecurrenceSchedule schedule = schedule("02:30", "Australia/Sydney", Map.of("2026-10-04", scheduled()));

        OldFields oldFields = OldFieldProjection.project(schedule, Duration.ZERO, Instant.parse("2026-10-01T00:00:00Z"));

        assertEquals(timestamps("2026-10-03T16:30:00Z"), oldFields.allRecurrences());
    }

    @Test
    public void oldCronCreatesOnlyScheduledDates() {
        RecurrenceSchedule schedule = schedule("19:00", "Australia/Sydney", Map.of(
                "2026-12-21", created("event-1"),
                "2026-12-28", scheduled(),
                "2027-01-04", cancelled()));
        OldFields oldFields = OldFieldProjection.project(schedule, Duration.ZERO, NOW);
        RecurrenceData recurrenceData = RecurrenceData.builder()
                .recurrenceEnabled(true)
                .createDaysBefore(6)
                .allRecurrences(oldFields.allRecurrences())
                .pastRecurrences(oldFields.pastRecurrences())
                .build();

        assertNull(RecurringEventsCronService.findNextRecurrenceToCreate(
                recurrenceData, oldFields.pastRecurrences(), LocalDate.of(2026, 12, 15), false));
        assertEquals(Timestamp.parseTimestamp("2026-12-28T08:00:00Z"),
                RecurringEventsCronService.findNextRecurrenceToCreate(
                        recurrenceData, oldFields.pastRecurrences(), LocalDate.of(2026, 12, 22), false));
        assertNull(RecurringEventsCronService.findNextRecurrenceToCreate(
                recurrenceData, oldFields.pastRecurrences(), LocalDate.of(2026, 12, 29), false));
    }

    @Test
    public void oldCronUsesTheSydneyDateForOtherTimeZones() {
        // Perth 22:00 on 28 December is 01:00 Sydney on 29 December: the old cron opens it a day late.
        OldFields perth = OldFieldProjection.project(
                schedule("22:00", "Australia/Perth", Map.of("2026-12-28", scheduled())), Duration.ZERO, NOW);
        // Auckland 01:00 on 28 December is 23:00 Sydney on 27 December: the old cron opens it a day early.
        OldFields auckland = OldFieldProjection.project(
                schedule("01:00", "Pacific/Auckland", Map.of("2026-12-28", scheduled())), Duration.ZERO, NOW);

        assertNull(oldCronCreates(perth, LocalDate.of(2026, 12, 22)));
        assertEquals(perth.allRecurrences().get(0), oldCronCreates(perth, LocalDate.of(2026, 12, 23)));
        assertEquals(auckland.allRecurrences().get(0), oldCronCreates(auckland, LocalDate.of(2026, 12, 21)));
        assertNull(oldCronCreates(auckland, LocalDate.of(2026, 12, 22)));
    }

    @Test
    public void oldCronMovesSeriesWithNothingLeftToInactive() {
        RecurrenceSchedule schedule = schedule("19:00", "Australia/Sydney", Map.of(
                "2026-12-14", scheduled(),
                "2026-12-21", cancelled()));
        OldFields oldFields = OldFieldProjection.project(schedule, Duration.ZERO, NOW);

        assertEquals(List.of(), oldFields.allRecurrences());
        assertTrue(RecurringEventsCronService.shouldMoveTemplateToInactiveAfterNoCreation(
                oldRecurrenceData(oldFields), LocalDate.of(2026, 12, 19), false));
    }

    @Test(expected = IllegalStateException.class)
    public void rejectsCreatedDateWithoutEventId() {
        OldFieldProjection.project(schedule("19:00", "Australia/Sydney",
                Map.of("2026-12-21", RecurrenceDate.builder().status(RecurrenceDateStatus.CREATED).build())),
                Duration.ZERO, NOW);
    }

    private static Timestamp oldCronCreates(OldFields oldFields, LocalDate today) {
        return RecurringEventsCronService.findNextRecurrenceToCreate(
                oldRecurrenceData(oldFields), oldFields.pastRecurrences(), today, false);
    }

    private static RecurrenceData oldRecurrenceData(OldFields oldFields) {
        return RecurrenceData.builder()
                .recurrenceEnabled(true)
                .createDaysBefore(6)
                .allRecurrences(oldFields.allRecurrences())
                .pastRecurrences(oldFields.pastRecurrences())
                .build();
    }

    private static RecurrenceSchedule schedule(String startTime, String timeZone, Map<String, RecurrenceDate> dates) {
        return RecurrenceSchedule.builder()
                .dates(dates)
                .startTime(startTime)
                .timeZone(timeZone)
                .createDaysBefore(6)
                .version(1L)
                .build();
    }

    private static RecurrenceDate created(String eventId) {
        return RecurrenceDate.builder().status(RecurrenceDateStatus.CREATED).eventId(eventId).build();
    }

    private static RecurrenceDate scheduled() {
        return RecurrenceDate.builder().status(RecurrenceDateStatus.SCHEDULED).build();
    }

    private static RecurrenceDate cancelled() {
        return RecurrenceDate.builder().status(RecurrenceDateStatus.CANCELLED).build();
    }

    private static List<Timestamp> timestamps(String... instants) {
        return List.of(instants).stream().map(Timestamp::parseTimestamp).toList();
    }
}
