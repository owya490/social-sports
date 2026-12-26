package com.functions.events.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static com.functions.events.services.RecurrenceScheduleConversion.SessionLocation.DELETED;
import static com.functions.events.services.RecurrenceScheduleConversion.SessionLocation.LIVE;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.Test;

import com.functions.events.models.NewEventData;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.models.ReservedSlot;
import com.functions.events.services.RecurrenceScheduleConversion.HoldReason;
import com.functions.events.services.RecurrenceScheduleConversion.Result;
import com.functions.events.services.RecurrenceScheduleConversion.SessionLocation;
import com.google.cloud.Timestamp;

public class RecurrenceScheduleConversionTest {
    private static final String SYDNEY_LOCATION = "Olympic Park, Sydney Olympic Park NSW 2127, Australia";
    private static final RecurrenceDate SCHEDULED = RecurrenceDate.builder()
            .status(RecurrenceDateStatus.SCHEDULED).build();

    @Test
    public void convertsCreatedAndScheduledDatesOfAWeeklySeries() {
        RecurrenceTemplate series = series(weekly("2026-12-21T08:00:00Z", 21),
                Map.of("2026-12-21 19:00:00 GMT+11", "event-1"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", LIVE),
                LocalDate.of(2026, 12, 19));

        assertEquals(21, schedule.getDates().size());
        assertEquals(created("event-1"), schedule.getDates().get("2026-12-21"));
        assertEquals(SCHEDULED, schedule.getDates().get("2026-12-28"));
        assertEquals(SCHEDULED, schedule.getDates().get("2027-05-10"));
        assertEquals("19:00", schedule.getStartTime());
        assertEquals("Australia/Sydney", schedule.getTimeZone());
        assertEquals(Long.valueOf(1), schedule.getVersion());
        assertEquals(RecurrenceData.Frequency.WEEKLY, schedule.getLastPattern().getFrequency());
        assertEquals("2026-12-21", schedule.getLastPattern().getStartDate());
        assertEquals("2027-05-10", schedule.getLastPattern().getEndDate());
    }

    @Test
    public void keepsStartTimeAfterDaylightSavingEnds() {
        // 08:00Z is 19:00 AEDT, but 18:00 AEST after 4 April 2027.
        RecurrenceTemplate series = series(weekly("2026-12-21T08:00:00Z", 21),
                Map.of("2026-12-21 19:00:00 GMT+11", "event-1"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", LIVE),
                LocalDate.of(2026, 12, 19));

        assertEquals(SCHEDULED, schedule.getDates().get("2027-04-12"));
        assertEquals("19:00", schedule.getStartTime());
    }

    @Test
    public void movesDateBackWhenDaylightSavingPushedItPastMidnight() {
        // 13:30Z is 23:30 AEST on Monday, but 00:30 AEDT on Tuesday after 4 October 2026.
        RecurrenceTemplate series = series(weekly("2026-09-21T13:30:00Z", 9), Map.of(
                "2026-09-21 23:30:00 GMT+10", "event-1",
                "2026-09-28 23:30:00 GMT+10", "event-2"));

        RecurrenceSchedule schedule = convert(series, Map.of(
                "event-1", LIVE,
                "event-2", LIVE), LocalDate.of(2026, 9, 29));

        assertEquals("23:30", schedule.getStartTime());
        assertEquals(9, schedule.getDates().size());
        assertEquals(SCHEDULED, schedule.getDates().get("2026-10-05"));
        assertAllOn(DayOfWeek.MONDAY, schedule);
    }

    @Test
    public void intendedDateMovesForwardWhenDaylightSavingPulledItBeforeMidnight() {
        // 13:30Z is 23:30 AEST on Monday 12 April 2027; the series was created at 00:30 AEDT.
        assertEquals(LocalDate.of(2027, 4, 13), RecurrenceScheduleConversion.intendedDate(
                Instant.parse("2027-04-12T13:30:00Z"), ZoneOffset.ofHours(11)));
    }

    @Test
    public void keepsMonthlyDatesThatTheOldRuleMovedOffTheThirtyFirst() {
        RecurrenceTemplate series = series(timestamps(
                        "2027-01-30T23:00:00Z", "2027-02-28T23:00:00Z", "2027-03-30T23:00:00Z",
                        "2027-04-30T23:00:00Z", "2027-05-30T23:00:00Z", "2027-06-30T23:00:00Z",
                        "2027-07-30T23:00:00Z"),
                Map.of("2027-01-31 10:00:00 GMT+11", "event-1"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", LIVE),
                LocalDate.of(2026, 12, 19));

        assertEquals(Map.of(
                "2027-01-31", created("event-1"),
                "2027-03-01", SCHEDULED,
                "2027-03-31", SCHEDULED,
                "2027-05-01", SCHEDULED,
                "2027-05-31", SCHEDULED,
                "2027-07-01", SCHEDULED,
                "2027-07-31", SCHEDULED), schedule.getDates());
        assertEquals("10:00", schedule.getStartTime());
    }

    @Test
    public void keepsFirstSessionThatAnEditDroppedFromAllRecurrences() {
        // A save recomputes allRecurrences from one period after the first date.
        RecurrenceTemplate series = series(weekly("2026-12-28T07:00:00Z", 8),
                Map.of("2026-12-21 18:00:00 GMT+11", "event-1"));
        series.getEventData().setStartDate(at("2026-12-21T07:00:00Z"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", LIVE),
                LocalDate.of(2026, 12, 19));

        assertEquals(9, schedule.getDates().size());
        assertEquals(created("event-1"), schedule.getDates().get("2026-12-21"));
        assertEquals(SCHEDULED, schedule.getDates().get("2026-12-28"));
    }

    @Test
    public void keepsMovedSessionOnTheDateItWasCreatedFor() {
        // The session now starts on 23 December. Its current start is not an input.
        RecurrenceTemplate series = series(weekly("2026-12-22T07:00:00Z", 9),
                Map.of("2026-12-22 18:00:00 GMT+11", "event-1"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", LIVE),
                LocalDate.of(2026, 12, 19));

        assertEquals(9, schedule.getDates().size());
        assertEquals(created("event-1"), schedule.getDates().get("2026-12-22"));
        assertFalse(schedule.getDates().containsKey("2026-12-23"));
    }

    @Test
    public void cancelsDateOfDeletedSession() {
        RecurrenceTemplate series = series(weekly("2026-12-22T09:00:00Z", 9),
                Map.of("2026-12-22 20:00:00 GMT+11", "event-1"));

        RecurrenceSchedule schedule = convert(series,
                Map.of("event-1", DELETED),
                LocalDate.of(2026, 12, 19));

        assertEquals(RecurrenceDate.builder().status(RecurrenceDateStatus.CANCELLED).eventId("event-1").build(),
                schedule.getDates().get("2026-12-22"));
        assertEquals("20:00", schedule.getStartTime());
    }

    @Test
    public void keepsPastDeletionWithoutUsingItsTimeForTheNewRule() {
        RecurrenceTemplate series = series(true, 1, weekly("2027-01-11T06:30:00Z", 50),
                Map.of("2026-12-14 10:00:00 GMT+11", "deleted"));
        series.getEventData().setStartDate(at("2027-01-04T06:30:00Z"));

        RecurrenceSchedule schedule = convert(series, Map.of("deleted", DELETED), LocalDate.of(2026, 12, 20));

        assertEquals("17:30", schedule.getStartTime());
        assertEquals(RecurrenceDate.builder().status(RecurrenceDateStatus.CANCELLED).eventId("deleted").build(),
                schedule.getDates().get("2026-12-14"));
        assertFalse(schedule.getDates().containsKey("2027-01-04"));
        assertEquals(SCHEDULED, schedule.getDates().get("2027-01-11"));
        assertEquals(51, schedule.getDates().size());
    }

    @Test
    public void keepsLateEveningSessionsOnTheirDate() {
        RecurrenceTemplate series = series(weekly("2026-12-21T12:30:00Z", 9),
                Map.of("2026-12-21 23:30:00 GMT+11", "event-1"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", LIVE),
                LocalDate.of(2026, 12, 19));

        assertEquals("23:30", schedule.getStartTime());
        assertEquals(created("event-1"), schedule.getDates().get("2026-12-21"));
        assertAllOn(DayOfWeek.MONDAY, schedule);
    }

    @Test
    public void cancelsDatesTheOldCronMissedAndSchedulesDatesDueOnCutover() {
        RecurrenceTemplate series = series(weekly("2026-12-07T08:00:00Z", 4),
                Map.of("2026-12-07 19:00:00 GMT+11", "event-1"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", LIVE),
                LocalDate.of(2026, 12, 15));

        assertEquals(Map.of(
                "2026-12-07", created("event-1"),
                "2026-12-14", RecurrenceDate.builder().status(RecurrenceDateStatus.CANCELLED).build(),
                "2026-12-21", SCHEDULED,
                "2026-12-28", SCHEDULED), schedule.getDates());
    }

    @Test
    public void keepsDatesDueOnOrAfterCutoverScheduledWhenConversionRunsLater() {
        RecurrenceTemplate series = series(weekly("2020-12-21T08:00:00Z", 2), Map.of());
        LocalDate cutoverDate = LocalDate.of(2020, 12, 15);

        // Both create dates have passed, but the old cron had already stopped.
        RecurrenceSchedule schedule = convert(series, Map.of(), cutoverDate);

        assertEquals(Map.of("2020-12-21", SCHEDULED, "2020-12-28", SCHEDULED), schedule.getDates());
    }

    @Test
    public void keepsPastDatesScheduledWhenGenerationIsOff() {
        RecurrenceTemplate series = series(false, 6, weekly("2026-12-07T08:00:00Z", 4),
                Map.of("2026-12-07 19:00:00 GMT+11", "event-1"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", LIVE),
                LocalDate.of(2026, 12, 15));

        assertEquals(SCHEDULED, schedule.getDates().get("2026-12-14"));
    }

    @Test
    public void takesStartTimeFromLatestSessionAndSkipsDateOfEarlierTime() {
        // The organiser moved the series from 18:00 to 19:00 after the first session was created.
        RecurrenceTemplate series = series(weekly("2026-12-07T08:00:00Z", 4), Map.of(
                "2026-12-07 18:00:00 GMT+11", "event-1",
                "2026-12-14 19:00:00 GMT+11", "event-2"));

        RecurrenceSchedule schedule = convert(series, Map.of(
                "event-1", LIVE,
                "event-2", LIVE), LocalDate.of(2026, 12, 10));

        assertEquals("19:00", schedule.getStartTime());
        assertEquals(Map.of(
                "2026-12-07", created("event-1"),
                "2026-12-14", created("event-2"),
                "2026-12-21", SCHEDULED,
                "2026-12-28", SCHEDULED), schedule.getDates());
    }

    @Test
    public void takesStartTimeFromBaseEventEditedAfterItsSessionWasCreated() {
        // The organiser moved the series from 10:00 to 19:40. An edit leaves the base date out of allRecurrences.
        RecurrenceTemplate series = series(weekly("2027-01-26T08:40:00Z", 3),
                Map.of("2027-01-19 10:00:00 GMT+11", "event-1"));
        series.getEventData().setStartDate(at("2027-01-19T08:40:00Z"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", LIVE), LocalDate.of(2027, 1, 5));

        assertEquals("19:40", schedule.getStartTime());
        assertEquals(Map.of(
                "2027-01-19", created("event-1"),
                "2027-01-26", SCHEDULED,
                "2027-02-02", SCHEDULED,
                "2027-02-09", SCHEDULED), schedule.getDates());
    }

    @Test
    public void takesStartTimeFromBaseEventWhenNoSessionExists() {
        RecurrenceTemplate series = series(weekly("2026-12-21T08:00:00Z", 3), Map.of());

        RecurrenceSchedule schedule = convert(series, Map.of(), LocalDate.of(2026, 12, 19));

        assertEquals("19:00", schedule.getStartTime());
        assertEquals(3, schedule.getDates().size());
    }

    @Test
    public void formatsBaseStartTimeAtWholeMinutes() {
        RecurrenceTemplate series = series(weekly("2026-12-21T08:05:59Z", 3), Map.of());

        RecurrenceSchedule schedule = convert(series, Map.of(), LocalDate.of(2026, 12, 19));

        assertEquals("19:05", schedule.getStartTime());
    }

    @Test
    public void carriesOverSettingsOfPausedPrivateSeriesWithReservedSlots() {
        List<ReservedSlot> reservedSlots = List.of(new ReservedSlot("player@example.com", "Player", 2));
        RecurrenceTemplate series = series(true, 3, weekly("2026-12-24T07:00:00Z", 9),
                Map.of("2026-12-24 18:00:00 GMT+11", "event-1"));
        series.getEventData().setPaused(true);
        series.getEventData().setIsPrivate(true);
        series = series.toBuilder()
                .recurrenceData(series.getRecurrenceData().toBuilder().reservedSlots(reservedSlots).build())
                .build();

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", LIVE),
                LocalDate.of(2026, 12, 19));

        assertEquals(reservedSlots, schedule.getReservedSlots());
        assertEquals(Integer.valueOf(3), schedule.getCreateDaysBefore());
        assertEquals(9, schedule.getDates().size());
    }

    @Test
    public void leavesTheOldSeriesUnchanged() {
        Map<String, String> pastRecurrences = Map.of("2026-12-21 18:00:00 GMT+11", "event-1");
        RecurrenceTemplate series = series(weekly("2026-12-28T07:00:00Z", 8), pastRecurrences);

        convert(series, Map.of("event-1", LIVE), LocalDate.of(2026, 12, 19));

        assertEquals(series(weekly("2026-12-28T07:00:00Z", 8), pastRecurrences), series);
    }

    @Test
    public void keepsOrphanOnSydneyDateOfItsKey() {
        RecurrenceTemplate series = series(true, 2, weekly("2027-04-12T13:30:00Z", 4), Map.of(
                "2026-10-06 00:30:00 GMT+11", "event-1",
                "2027-04-12 23:30:00 GMT+10", "event-2"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", LIVE, "event-2", LIVE),
                LocalDate.of(2027, 4, 10));

        assertEquals("23:30", schedule.getStartTime());
        assertEquals(created("event-1"), schedule.getDates().get("2026-10-06"));
        assertFalse(schedule.getDates().containsKey("2026-10-05"));
        assertEquals("2027-04-12", schedule.getLastPattern().getStartDate());
    }

    @Test
    public void correctsMatchedSessionDateWhenDaylightSavingPushedItPastMidnight() {
        RecurrenceTemplate series = series(weekly("2026-09-21T13:30:00Z", 30), Map.of(
                "2026-10-06 00:30:00 GMT+11", "event-1",
                "2027-04-12 23:30:00 GMT+10", "event-2"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", LIVE, "event-2", LIVE),
                LocalDate.of(2027, 4, 10));

        assertEquals(created("event-1"), schedule.getDates().get("2026-10-05"));
        assertFalse(schedule.getDates().containsKey("2026-10-06"));
    }

    @Test
    public void holdsTwoLiveOrphansOnOneSydneyDate() {
        RecurrenceTemplate series = series(weekly("2027-04-12T13:30:00Z", 2), Map.of(
                "2026-10-06 00:30:00 GMT+11", "event-1",
                "2026-10-06 23:45:00 GMT+11", "event-2",
                "2027-04-12 23:30:00 GMT+10", "event-3"));

        Result result = RecurrenceScheduleConversion.convert(List.of(series),
                Map.of("event-1", LIVE, "event-2", LIVE, "event-3", LIVE), LocalDate.of(2027, 4, 10));

        assertHeld(HoldReason.TWO_SESSIONS_ON_ONE_DATE, result);
    }

    @Test
    public void acceptsStartTimeThatDiffersOnlyByDaylightSaving() {
        // Both are 08:00Z: 18:00 AEST for the base event, 19:00 AEDT for the latest session.
        RecurrenceTemplate series = series(weekly("2026-09-21T08:00:00Z", 6),
                Map.of("2026-10-19 19:00:00 GMT+11", "event-1"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", LIVE), LocalDate.of(2026, 10, 15));

        assertEquals("19:00", schedule.getStartTime());
    }

    @Test
    public void holdsEarlierSessionWhoseUtcTimeMatchesAnEditedStartAcrossDaylightSaving() {
        RecurrenceTemplate series = series(weekly("2026-10-12T08:00:00Z", 2),
                Map.of("2026-09-28 18:00:00 GMT+10", "event-1"));
        series.getEventData().setStartDate(at("2026-10-05T08:00:00Z"));

        Result result = RecurrenceScheduleConversion.convert(List.of(series), Map.of("event-1", LIVE),
                LocalDate.of(2026, 10, 5));

        assertHeld(HoldReason.START_TIME_MISMATCH, result);
    }

    @Test
    public void acceptsStartTimeEqualToBaseEvent() {
        RecurrenceTemplate series = series(weekly("2026-12-21T08:00:00Z", 3),
                Map.of("2026-12-21 19:00:00 GMT+11", "event-1"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", LIVE), LocalDate.of(2026, 12, 19));

        assertEquals("19:00", schedule.getStartTime());
    }

    @Test
    public void holdsSeriesWhoseStartTimeWasEditedAfterLatestSession() {
        RecurrenceTemplate series = series(weekly("2026-12-21T09:00:00Z", 3),
                Map.of("2026-12-14 19:00:00 GMT+11", "event-1"));

        Result result = RecurrenceScheduleConversion.convert(List.of(series), Map.of("event-1", LIVE),
                LocalDate.of(2026, 12, 19));

        assertHeld(HoldReason.START_TIME_MISMATCH, result);
        assertTrue(result.holdDetail(), result.holdDetail().contains("19:00"));
        assertTrue(result.holdDetail(), result.holdDetail().contains("20:00"));
    }

    @Test
    public void keepsLiveSessionWhenADeletedSessionHasTheSameDate() {
        // On 22 December the deleted session came first; on 29 December it came second.
        RecurrenceTemplate series = series(weekly("2026-12-22T08:00:00Z", 4), Map.of(
                "2026-12-22 18:00:00 GMT+11", "event-1",
                "2026-12-22 19:00:00 GMT+11", "event-2",
                "2026-12-29 18:00:00 GMT+11", "event-3",
                "2026-12-29 19:00:00 GMT+11", "event-4"));

        RecurrenceSchedule schedule = convert(series, Map.of(
                "event-1", DELETED,
                "event-2", LIVE,
                "event-3", LIVE,
                "event-4", DELETED), LocalDate.of(2026, 12, 25));

        assertEquals(created("event-2"), schedule.getDates().get("2026-12-22"));
        assertEquals(created("event-3"), schedule.getDates().get("2026-12-29"));
        assertEquals(4, schedule.getDates().size());
    }

    @Test
    public void holdsSeriesWhoseDriftedStartTimeCrossesMidnight() {
        // Created at Monday 23:30 AEST; the latest session is Tuesday 00:30 AEDT, the same UTC time.
        RecurrenceTemplate series = series(weekly("2026-09-21T13:30:00Z", 30), Map.of(
                "2026-09-21 23:30:00 GMT+10", "event-1",
                "2026-09-28 23:30:00 GMT+10", "event-2",
                "2026-10-06 00:30:00 GMT+11", "event-3"));

        Result result = RecurrenceScheduleConversion.convert(List.of(series),
                Map.of("event-1", LIVE, "event-2", LIVE, "event-3", LIVE), LocalDate.of(2026, 10, 2));

        assertHeld(HoldReason.DRIFT_ACROSS_MIDNIGHT, result);
    }

    @Test
    public void holdsSeriesWithTwoKeysForOneEvent() {
        RecurrenceTemplate series = series(weekly("2026-12-21T08:00:00Z", 3), Map.of(
                "2026-12-21 19:00:00 GMT+11", "event-1",
                "2026-12-28 19:00:00 GMT+11", "event-1"));

        Result result = RecurrenceScheduleConversion.convert(List.of(series), Map.of("event-1", LIVE),
                LocalDate.of(2026, 12, 25));

        assertHeld(HoldReason.INVALID_DATA, result);
    }

    @Test
    public void holdsSeriesWithEmptyAllRecurrencesEntry() {
        RecurrenceTemplate series = series(weekly("2026-12-21T08:00:00Z", 3), Map.of());
        series = series.toBuilder().recurrenceData(series.getRecurrenceData().toBuilder()
                .allRecurrences(Arrays.asList(at("2026-12-21T08:00:00Z"), null)).build()).build();

        Result result = RecurrenceScheduleConversion.convert(List.of(series), Map.of(), LocalDate.of(2026, 12, 19));

        assertHeld(HoldReason.INVALID_DATA, result);
    }

    @Test
    public void holdsSeriesWithAllRecurrencesEntryAtAnotherTime() {
        RecurrenceTemplate series = series(timestamps("2026-12-21T08:00:00Z", "2026-12-28T10:00:00Z"), Map.of());

        Result result = RecurrenceScheduleConversion.convert(List.of(series), Map.of(), LocalDate.of(2026, 12, 19));

        assertHeld(HoldReason.INVALID_DATA, result);
    }

    @Test
    public void holdsSeriesWithMissingRequiredFields() {
        RecurrenceTemplate valid = series(weekly("2026-12-21T08:00:00Z", 3), Map.of());
        NewEventData noStartDate = new NewEventData();
        noStartDate.setLocation(SYDNEY_LOCATION);
        for (RecurrenceTemplate series : List.of(
                valid.toBuilder().eventData(null).build(),
                valid.toBuilder().eventData(noStartDate).build(),
                valid.toBuilder().recurrenceData(null).build(),
                valid.toBuilder().recurrenceData(valid.getRecurrenceData().toBuilder()
                        .createDaysBefore(null).build()).build())) {
            Result result = RecurrenceScheduleConversion.convert(List.of(series), Map.of(),
                    LocalDate.of(2026, 12, 19));

            assertHeld(HoldReason.INVALID_DATA, result);
        }
    }

    @Test
    public void convertsSeriesWithoutPastOrAllRecurrences() {
        RecurrenceTemplate series = series(weekly("2026-12-21T08:00:00Z", 1), Map.of());
        series = series.toBuilder().recurrenceData(series.getRecurrenceData().toBuilder()
                .allRecurrences(null).pastRecurrences(null).build()).build();

        RecurrenceSchedule schedule = convert(series, Map.of(), LocalDate.of(2026, 12, 19));

        assertEquals(Map.of(), schedule.getDates());
        assertEquals("19:00", schedule.getStartTime());
        assertNull(schedule.getLastPattern());
    }

    @Test
    public void acceptsTheCreatedEventIdUnderAnEarlierStartTimeKey() {
        RecurrenceTemplate series = series(weekly("2026-12-21T08:00:00Z", 2),
                Map.of("2026-12-21 19:00:00 GMT+11", "event-1"));
        RecurrenceSchedule schedule = RecurrenceSchedule.builder().startTime("18:30").timeZone("Australia/Sydney")
                .dates(Map.of("2026-12-21", created("event-1"))).build();

        assertTrue(RecurrenceScheduleConversion.oldFieldsChanged(series, schedule).isEmpty());
    }

    @Test
    public void reportsASessionOnlyRecordedByTheOldCron() {
        RecurrenceTemplate series = series(weekly("2026-12-21T08:00:00Z", 2), Map.of(
                "2026-12-21 19:00:00 GMT+11", "event-1",
                "2026-12-28 19:00:00 GMT+11", "event-2"));
        RecurrenceDate cancelled = RecurrenceDate.builder()
                .status(RecurrenceDateStatus.CANCELLED).eventId("event-2").build();
        for (RecurrenceDate uncreated : List.of(SCHEDULED, cancelled)) {
            RecurrenceSchedule schedule = RecurrenceSchedule.builder().dates(Map.of(
                    "2026-12-21", created("event-1"), "2026-12-28", uncreated)).build();

            String detail = RecurrenceScheduleConversion.oldFieldsChanged(series, schedule).orElseThrow();
            assertTrue(detail, detail.contains("event-2"));
            assertTrue(detail, detail.contains("2026-12-28 19:00:00 GMT+11"));
        }
    }

    @Test
    public void acceptsNullAndEmptyPastRecurrences() {
        RecurrenceTemplate series = series(weekly("2026-12-21T08:00:00Z", 1), Map.of());
        RecurrenceTemplate missing = series.toBuilder().recurrenceData(series.getRecurrenceData().toBuilder()
                .pastRecurrences(null).build()).build();
        RecurrenceSchedule schedule = RecurrenceSchedule.builder()
                .dates(Map.of("2026-12-21", created("event-1"))).build();

        assertTrue(RecurrenceScheduleConversion.oldFieldsChanged(series, schedule).isEmpty());
        assertTrue(RecurrenceScheduleConversion.oldFieldsChanged(missing, schedule).isEmpty());
    }

    @Test
    public void keepsLaterDeletedSessionWhenTwoDeletedSessionsShareADate() {
        RecurrenceTemplate series = series(weekly("2026-12-22T08:00:00Z", 2), Map.of(
                "2026-12-22 18:00:00 GMT+11", "event-1",
                "2026-12-22 19:00:00 GMT+11", "event-2"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", DELETED, "event-2", DELETED),
                LocalDate.of(2026, 12, 25));

        assertEquals(RecurrenceDate.builder().status(RecurrenceDateStatus.CANCELLED).eventId("event-2").build(),
                schedule.getDates().get("2026-12-22"));
    }

    @Test
    public void holdsTwoLiveSessionsNearMidnightOfOneDate() {
        // No daylight saving change: 00:30 and 23:30 AEDT on 21 December are the same date.
        RecurrenceTemplate series = series(weekly("2026-12-21T12:30:00Z", 3), Map.of(
                "2026-12-21 00:30:00 GMT+11", "event-1",
                "2026-12-21 23:30:00 GMT+11", "event-2"));

        Result result = RecurrenceScheduleConversion.convert(List.of(series),
                Map.of("event-1", LIVE, "event-2", LIVE), LocalDate.of(2026, 12, 19));

        assertHeld(HoldReason.TWO_SESSIONS_ON_ONE_DATE, result);
    }

    @Test
    public void keepsDateOfSessionCreatedBeforeBaseDateMovedAcrossDaylightSaving() {
        // The base event moved from 23:30 AEST in September to 23:30 AEDT (12:30Z) in December.
        RecurrenceTemplate series = series(weekly("2026-12-21T12:30:00Z", 2), Map.of(
                "2026-09-21 23:30:00 GMT+10", "event-1",
                "2026-12-21 23:30:00 GMT+11", "event-2"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", LIVE, "event-2", LIVE),
                LocalDate.of(2026, 12, 19));

        assertEquals(created("event-1"), schedule.getDates().get("2026-09-21"));
        assertEquals(created("event-2"), schedule.getDates().get("2026-12-21"));
        assertEquals(3, schedule.getDates().size());
    }

    @Test
    public void keepsOlderOrphanAtDifferentStartTimeOnItsSydneyDate() {
        // 23:00 AEST on 21 September is 00:00 on 22 September at the base event's AEDT offset.
        RecurrenceTemplate series = series(weekly("2026-12-21T12:30:00Z", 2), Map.of(
                "2026-09-21 23:00:00 GMT+10", "event-1",
                "2026-12-21 23:30:00 GMT+11", "event-2"));

        RecurrenceSchedule schedule = convert(series,
                Map.of("event-1", LIVE, "event-2", LIVE), LocalDate.of(2026, 12, 19));

        assertEquals(created("event-1"), schedule.getDates().get("2026-09-21"));
        assertFalse(schedule.getDates().containsKey("2026-09-22"));
    }

    @Test
    public void comparesTimesAtWholeSeconds() {
        RecurrenceTemplate series = series(timestamps("2026-12-21T08:00:00.123Z", "2026-12-28T08:00:00.123Z"),
                Map.of("2026-12-21 19:00:00 GMT+11", "event-1"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", LIVE), LocalDate.of(2026, 12, 19));

        assertEquals("19:00", schedule.getStartTime());
        assertEquals(created("event-1"), schedule.getDates().get("2026-12-21"));
        assertEquals(SCHEDULED, schedule.getDates().get("2026-12-28"));
    }

    @Test
    public void holdsSeriesWithKeyOnADateThatDoesNotExist() {
        RecurrenceTemplate series = series(weekly("2026-02-28T08:00:00Z", 2),
                Map.of("2026-02-30 19:00:00 GMT+11", "event-1"));

        Result result = RecurrenceScheduleConversion.convert(List.of(series), Map.of("event-1", LIVE),
                LocalDate.of(2026, 2, 20));

        assertHeld(HoldReason.INVALID_DATA, result);
    }

    @Test
    public void holdsSeriesWithMoreThanOneCopy() {
        RecurrenceTemplate series = series(weekly("2026-12-21T08:00:00Z", 3), Map.of());

        Result result = RecurrenceScheduleConversion.convert(List.of(series, series), Map.of(),
                LocalDate.of(2026, 12, 19));

        assertHeld(HoldReason.MULTIPLE_COPIES, result);
    }

    @Test
    public void holdsSeriesWithTwoLiveSessionsOnOneDate() {
        RecurrenceTemplate series = series(weekly("2026-12-22T08:00:00Z", 9), Map.of(
                "2026-12-22 18:00:00 GMT+11", "event-1",
                "2026-12-22 19:00:00 GMT+11", "event-2"));

        Result result = RecurrenceScheduleConversion.convert(List.of(series), Map.of(
                "event-1", LIVE,
                "event-2", LIVE), LocalDate.of(2026, 12, 19));

        assertHeld(HoldReason.TWO_SESSIONS_ON_ONE_DATE, result);
    }

    @Test
    public void holdsSeriesOutsideStatesWithDaylightSaving() {
        for (String location : List.of(
                "Stadium, Milton QLD 4064, Australia",
                "Court, Perth WA 6000, Australia",
                "Hall, Darwin City NT 0800, Australia",
                "Gym, Brisbane City, Queensland, Australia",
                "Club, Auckland 1010, New Zealand",
                "Club NSW, Auckland 1010, New Zealand",
                "Some hall in Sydney",
                "Lord Howe Island NSW 2898, Australia",
                "Lagoon Rd, NSW 2898澳洲",
                "Stadium, Milton QLD 4064澳洲",
                "")) {
            RecurrenceTemplate series = series(weekly("2026-12-21T08:00:00Z", 3), Map.of());
            series.getEventData().setLocation(location);

            Result result = RecurrenceScheduleConversion.convert(List.of(series), Map.of(),
                    LocalDate.of(2026, 12, 19));

            assertHeld(HoldReason.NO_DAYLIGHT_SAVING, result);
        }
    }

    @Test
    public void convertsSeriesInStatesWithDaylightSaving() {
        for (String location : List.of(
                "QLD Club, Sydney NSW 2000, Australia",
                "Court, Canberra ACT 2601, Australia",
                "Hall, Melbourne VIC 3000, Australia",
                "Gym, Hobart TAS 7000, Australia",
                "Club, Adelaide SA 5000, Australia",
                "Sydney NSW, Australia",
                "Rowley St, Burwood NSW 2134澳洲",
                "Rowley St, Burwood NSW 2134, 澳大利亚",
                "New South Wales, Australia")) {
            RecurrenceTemplate series = series(weekly("2026-12-21T08:00:00Z", 3), Map.of());
            series.getEventData().setLocation(location);

            Result result = RecurrenceScheduleConversion.convert(List.of(series), Map.of(),
                    LocalDate.of(2026, 12, 19));

            assertFalse(location, result.isHeld());
        }
    }

    @Test
    public void holdsSeriesWhoseSessionIsMissing() {
        RecurrenceTemplate series = series(weekly("2026-12-21T08:00:00Z", 3),
                Map.of("2026-12-21 19:00:00 GMT+11", "event-1"));

        Result result = RecurrenceScheduleConversion.convert(List.of(series), Map.of(), LocalDate.of(2026, 12, 19));

        assertHeld(HoldReason.MISSING_SESSION, result);
    }

    @Test
    public void holdsSeriesWithUnreadablePastRecurrenceKey() {
        RecurrenceTemplate series = series(weekly("2026-12-21T08:00:00Z", 3),
                Map.of("2026-12-21T08:00:00Z", "event-1"));

        Result result = RecurrenceScheduleConversion.convert(List.of(series),
                Map.of("event-1", LIVE), LocalDate.of(2026, 12, 19));

        assertHeld(HoldReason.INVALID_DATA, result);
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsSeriesWithNoCopy() {
        RecurrenceScheduleConversion.convert(List.of(), Map.of(), LocalDate.of(2026, 12, 19));
    }

    private static RecurrenceSchedule convert(RecurrenceTemplate series, Map<String, SessionLocation> sessions,
            LocalDate cutoverDate) {
        Result result = RecurrenceScheduleConversion.convert(List.of(series), sessions, cutoverDate);
        assertFalse(String.valueOf(result.holdDetail()), result.isHeld());
        return result.schedule();
    }

    private static RecurrenceTemplate series(List<Timestamp> allRecurrences, Map<String, String> pastRecurrences) {
        return series(true, 6, allRecurrences, pastRecurrences);
    }

    private static RecurrenceTemplate series(boolean recurrenceEnabled, int createDaysBefore,
            List<Timestamp> allRecurrences, Map<String, String> pastRecurrences) {
        NewEventData eventData = new NewEventData();
        eventData.setLocation(SYDNEY_LOCATION);
        eventData.setStartDate(allRecurrences.get(0));
        return RecurrenceTemplate.builder()
                .eventData(eventData)
                .recurrenceData(RecurrenceData.builder()
                        .frequency(RecurrenceData.Frequency.WEEKLY)
                        .recurrenceAmount(allRecurrences.size())
                        .createDaysBefore(createDaysBefore)
                        .recurrenceEnabled(recurrenceEnabled)
                        .allRecurrences(allRecurrences)
                        .pastRecurrences(new HashMap<>(pastRecurrences))
                        .build())
                .build();
    }

    private static List<Timestamp> weekly(String first, int count) {
        Instant start = Instant.parse(first);
        return IntStream.range(0, count)
                .mapToObj(week -> at(start.plus(7L * week, ChronoUnit.DAYS).toString()))
                .toList();
    }

    private static List<Timestamp> timestamps(String... instants) {
        return List.of(instants).stream().map(RecurrenceScheduleConversionTest::at).toList();
    }

    private static Timestamp at(String instant) {
        return Timestamp.parseTimestamp(instant);
    }

    private static RecurrenceDate created(String eventId) {
        return RecurrenceDate.builder().status(RecurrenceDateStatus.CREATED).eventId(eventId).build();
    }

    private static void assertAllOn(DayOfWeek dayOfWeek, RecurrenceSchedule schedule) {
        for (String date : schedule.getDates().keySet()) {
            assertEquals(date, dayOfWeek, LocalDate.parse(date).getDayOfWeek());
        }
    }

    private static void assertHeld(HoldReason reason, Result result) {
        assertTrue(result.isHeld());
        assertEquals(reason, result.holdReason());
        assertNull(result.schedule());
    }
}
