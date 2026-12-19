package com.functions.events.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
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
import com.functions.events.services.RecurrenceScheduleConversion.Session;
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

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", live("2026-12-21T08:00:00Z")),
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

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", live("2026-12-21T08:00:00Z")),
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
                "event-1", live("2026-09-21T13:30:00Z"),
                "event-2", live("2026-09-28T13:30:00Z")), LocalDate.of(2026, 9, 29));

        assertEquals("23:30", schedule.getStartTime());
        assertEquals(9, schedule.getDates().size());
        assertEquals(SCHEDULED, schedule.getDates().get("2026-10-05"));
        assertAllOn(DayOfWeek.MONDAY, schedule);
    }

    @Test
    public void intendedDateMovesForwardWhenDaylightSavingPulledItBeforeMidnight() {
        // 13:30Z is 23:30 AEST on Monday 12 April 2027; the series runs at 00:30.
        assertEquals(LocalDate.of(2027, 4, 13), RecurrenceScheduleConversion.intendedDate(
                Timestamp.parseTimestamp("2027-04-12T13:30:00Z"), LocalTime.of(0, 30)));
    }

    @Test
    public void keepsMonthlyDatesThatTheOldRuleMovedOffTheThirtyFirst() {
        RecurrenceTemplate series = series(timestamps(
                        "2027-01-30T23:00:00Z", "2027-02-28T23:00:00Z", "2027-03-30T23:00:00Z",
                        "2027-04-30T23:00:00Z", "2027-05-30T23:00:00Z", "2027-06-30T23:00:00Z",
                        "2027-07-30T23:00:00Z"),
                Map.of("2027-01-31 10:00:00 GMT+11", "event-1"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", live("2027-01-30T23:00:00Z")),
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

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", live("2026-12-21T07:00:00Z")),
                LocalDate.of(2026, 12, 19));

        assertEquals(9, schedule.getDates().size());
        assertEquals(created("event-1"), schedule.getDates().get("2026-12-21"));
        assertEquals(SCHEDULED, schedule.getDates().get("2026-12-28"));
    }

    @Test
    public void keepsMovedSessionOnTheDateItWasCreatedFor() {
        RecurrenceTemplate series = series(weekly("2026-12-22T07:00:00Z", 9),
                Map.of("2026-12-22 18:00:00 GMT+11", "event-1"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", live("2026-12-23T07:00:00Z")),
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
                Map.of("event-1", new Session(SessionLocation.DELETED, at("2026-12-22T09:00:00Z"))),
                LocalDate.of(2026, 12, 19));

        assertEquals(RecurrenceDate.builder().status(RecurrenceDateStatus.CANCELLED).eventId("event-1").build(),
                schedule.getDates().get("2026-12-22"));
        assertEquals("20:00", schedule.getStartTime());
    }

    @Test
    public void keepsLateEveningSessionsOnTheirDate() {
        RecurrenceTemplate series = series(weekly("2026-12-21T12:30:00Z", 9),
                Map.of("2026-12-21 23:30:00 GMT+11", "event-1"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", live("2026-12-21T12:30:00Z")),
                LocalDate.of(2026, 12, 19));

        assertEquals("23:30", schedule.getStartTime());
        assertEquals(created("event-1"), schedule.getDates().get("2026-12-21"));
        assertAllOn(DayOfWeek.MONDAY, schedule);
    }

    @Test
    public void cancelsDatesTheOldCronMissedAndSchedulesDatesDueToday() {
        RecurrenceTemplate series = series(weekly("2026-12-07T08:00:00Z", 4),
                Map.of("2026-12-07 19:00:00 GMT+11", "event-1"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", live("2026-12-07T08:00:00Z")),
                LocalDate.of(2026, 12, 15));

        assertEquals(Map.of(
                "2026-12-07", created("event-1"),
                "2026-12-14", RecurrenceDate.builder().status(RecurrenceDateStatus.CANCELLED).build(),
                "2026-12-21", SCHEDULED,
                "2026-12-28", SCHEDULED), schedule.getDates());
    }

    @Test
    public void keepsPastDatesScheduledWhenGenerationIsOff() {
        RecurrenceTemplate series = series(false, 6, weekly("2026-12-07T08:00:00Z", 4),
                Map.of("2026-12-07 19:00:00 GMT+11", "event-1"));

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", live("2026-12-07T08:00:00Z")),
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
                "event-1", live("2026-12-07T07:00:00Z"),
                "event-2", live("2026-12-14T08:00:00Z")), LocalDate.of(2026, 12, 10));

        assertEquals("19:00", schedule.getStartTime());
        assertEquals(Map.of(
                "2026-12-07", created("event-1"),
                "2026-12-14", created("event-2"),
                "2026-12-21", SCHEDULED,
                "2026-12-28", SCHEDULED), schedule.getDates());
    }

    @Test
    public void takesStartTimeFromBaseEventWhenNoSessionExists() {
        RecurrenceTemplate series = series(weekly("2026-12-21T08:00:00Z", 3), Map.of());

        RecurrenceSchedule schedule = convert(series, Map.of(), LocalDate.of(2026, 12, 19));

        assertEquals("19:00", schedule.getStartTime());
        assertEquals(3, schedule.getDates().size());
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

        RecurrenceSchedule schedule = convert(series, Map.of("event-1", live("2026-12-24T07:00:00Z")),
                LocalDate.of(2026, 12, 19));

        assertEquals(reservedSlots, schedule.getReservedSlots());
        assertEquals(Integer.valueOf(3), schedule.getCreateDaysBefore());
        assertEquals(9, schedule.getDates().size());
    }

    @Test
    public void leavesTheOldSeriesUnchanged() {
        Map<String, String> pastRecurrences = Map.of("2026-12-21 18:00:00 GMT+11", "event-1");
        RecurrenceTemplate series = series(weekly("2026-12-28T07:00:00Z", 8), pastRecurrences);

        convert(series, Map.of("event-1", live("2026-12-21T07:00:00Z")), LocalDate.of(2026, 12, 19));

        assertEquals(series(weekly("2026-12-28T07:00:00Z", 8), pastRecurrences), series);
    }

    @Test
    public void holdsSeriesWithMoreThanOneCopy() {
        RecurrenceTemplate series = series(weekly("2026-12-21T08:00:00Z", 3), Map.of());

        Result result = RecurrenceScheduleConversion.convert(List.of(series, series), Map.of(),
                LocalDate.of(2026, 12, 19));

        assertHeld(HoldReason.MULTIPLE_COPIES, result);
    }

    @Test
    public void holdsSeriesWithTwoSessionsOnOneDate() {
        RecurrenceTemplate series = series(weekly("2026-12-22T07:00:00Z", 9), Map.of(
                "2026-12-22 18:00:00 GMT+11", "event-1",
                "2026-12-22 19:00:00 GMT+11", "event-2"));

        Result result = RecurrenceScheduleConversion.convert(List.of(series), Map.of(
                "event-1", live("2026-12-22T07:00:00Z"),
                "event-2", live("2026-12-22T08:00:00Z")), LocalDate.of(2026, 12, 19));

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
                Map.of("event-1", live("2026-12-21T08:00:00Z")), LocalDate.of(2026, 12, 19));

        assertHeld(HoldReason.INVALID_DATA, result);
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsSeriesWithNoCopy() {
        RecurrenceScheduleConversion.convert(List.of(), Map.of(), LocalDate.of(2026, 12, 19));
    }

    private static RecurrenceSchedule convert(RecurrenceTemplate series, Map<String, Session> sessions,
            LocalDate today) {
        Result result = RecurrenceScheduleConversion.convert(List.of(series), sessions, today);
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

    private static Session live(String startDate) {
        return new Session(SessionLocation.LIVE, at(startDate));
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
