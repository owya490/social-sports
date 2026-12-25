package com.functions.events.tools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.Test;

import com.functions.events.models.NewEventData;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceData.Frequency;
import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.services.RecurrenceScheduleConversion;
import com.functions.events.services.RecurrenceScheduleConversion.SessionLocation;
import com.functions.events.tools.OldNewComparison.Comparison;
import com.functions.events.tools.OldNewComparison.DateDiff;
import com.functions.events.tools.OldNewComparison.DiffType;
import com.functions.events.tools.OldNewComparison.MovedSession;
import com.functions.events.verification.RecurrenceSnapshot.LiveEvent;
import com.functions.events.verification.RecurrenceSnapshot.StoragePath;
import com.google.cloud.Timestamp;

public class OldNewComparisonTest {
    private static final ZoneId SYDNEY = ZoneId.of("Australia/Sydney");
    private static final Instant MARCH_25 = Instant.parse("2027-03-25T00:00:00Z");

    @Test
    public void preservesSydneyStartTimeAcrossDstEnd() {
        var series = series(Frequency.WEEKLY, true, Map.of(), "2027-03-29T08:00:00Z", "2027-04-05T08:00:00Z",
                "2027-07-05T08:00:00Z");

        Comparison result = compare(series, MARCH_25, Map.of());

        DateDiff april = diff(result, "2027-04-05", DiffType.DST_TIME_CHANGE);
        assertEquals(Instant.parse("2027-04-05T09:00:00Z"), april.newStart());
        assertTrue(april.within90Days());
        assertFalse(diff(result, "2027-07-05", DiffType.DST_TIME_CHANGE).within90Days());

        Comparison firstRun = compare(series, Instant.parse("2027-04-03T00:00:00Z"), Map.of());
        DateDiff firstRunApril = diff(firstRun, "2027-04-05", DiffType.OPENS_AT_FIRST_RUN);
        assertEquals(Set.of(DiffType.DST_TIME_CHANGE, DiffType.OPENS_AT_FIRST_RUN), firstRunApril.types());
        assertTrue(firstRunApril.within90Days());
    }

    @Test
    public void keepsLateNightSessionOnMondayAcrossDstStart() {
        var series = series(Frequency.WEEKLY, true, Map.of(), "2027-09-27T13:30:00Z", "2027-10-04T13:30:00Z");

        Comparison result = compare(series, Instant.parse("2027-09-24T00:00:00Z"), Map.of());

        DateDiff october = diff(result, "2027-10-04", DiffType.DATE_CHANGE);
        assertEquals(Instant.parse("2027-10-04T13:30:00Z"), october.oldStart());
        assertEquals(Instant.parse("2027-10-04T12:30:00Z"), october.newStart());

        Comparison firstRun = compare(series, Instant.parse("2027-10-02T00:00:00Z"), Map.of());
        assertTrue(diff(firstRun, "2027-10-04", DiffType.DATE_CHANGE).types().contains(DiffType.OPENS_AT_FIRST_RUN));
    }

    @Test
    public void comparesStartTimesAtWholeSecondPrecision() {
        var series = series(Frequency.WEEKLY, true, Map.of(), "2027-03-29T08:00:00.500Z");

        DateDiff date = diff(compare(series, MARCH_25, Map.of()), "2027-03-29", DiffType.SAME);

        assertFalse(date.types().contains(DiffType.DST_TIME_CHANGE));
    }

    @Test
    public void reportsMissedDatesAndDatesThatOpenOnFirstRun() {
        var series = series(Frequency.WEEKLY, true, Map.of(), "2027-03-22T08:00:00Z", "2027-03-29T08:00:00Z");

        Comparison result = compare(series, Instant.parse("2027-03-27T00:00:00Z"), Map.of());

        assertFalse(diff(result, "2027-03-22", DiffType.MISSED_TO_CANCELLED).within90Days());
        assertTrue(diff(result, "2027-03-29", DiffType.OPENS_AT_FIRST_RUN).within90Days());
    }

    @Test
    public void reportsDateChangeWhenCorrectedDateOpensAfterFirstRun() {
        var series = series(Frequency.WEEKLY, true, Map.of(), "2027-03-28T13:30:00Z", "2027-04-04T13:30:00Z");

        Comparison result = compare(series, Instant.parse("2027-04-02T01:00:00Z"), Map.of());

        DateDiff april = diff(result, "2027-04-05", DiffType.DATE_CHANGE);
        assertFalse(april.types().contains(DiffType.OPENS_AT_FIRST_RUN));
    }

    @Test
    public void reportsDatesRolledOverFromEndOfMonth() {
        var series = series(Frequency.MONTHLY, true, Map.of(), "2027-01-30T23:00:00Z", "2027-02-28T23:00:00Z",
                "2027-03-30T23:00:00Z", "2027-04-30T23:00:00Z", "2027-05-30T23:00:00Z", "2027-06-30T23:00:00Z");

        Comparison result = compare(series, Instant.parse("2027-01-01T00:00:00Z"), Map.of());

        assertEquals(List.of("2027-03-01", "2027-05-01", "2027-07-01"), result.diffs().stream()
                .filter(date -> date.types().contains(DiffType.MONTHLY_29_31)).map(DateDiff::date).toList());
    }

    @Test
    public void checksTheMonthlyAnchorAgainstTheConvertedDate() {
        var series = series(Frequency.MONTHLY, true, Map.of(), "2027-01-29T12:30:00Z", "2027-03-29T13:30:00Z");
        var schedule = RecurrenceSchedule.builder().startTime("23:30").timeZone(SYDNEY.getId()).createDaysBefore(2)
                .dates(Map.of("2027-03-29", RecurrenceDate.builder().status(RecurrenceDateStatus.SCHEDULED).build()))
                .build();

        Comparison result = OldNewComparison.compare(series, schedule, Map.of(), MARCH_25, true, false);

        assertFalse(diff(result, "2027-03-29", DiffType.DATE_CHANGE).types().contains(DiffType.MONTHLY_29_31));
    }

    @Test
    public void preventsADuplicateForAnAlreadyCreatedDate() {
        var series = series(Frequency.WEEKLY, true, Map.of(), "2027-03-29T08:00:00Z");
        var schedule = scheduleWithStatus(RecurrenceDateStatus.CREATED);

        diff(OldNewComparison.compare(series, schedule, Map.of(), MARCH_25, true, false),
                "2027-03-29", DiffType.DUPLICATE_PREVENTED);
    }

    @Test
    public void skipsACancelledDateTheOldCronWouldCreate() {
        var series = series(Frequency.WEEKLY, true, Map.of(), "2027-03-29T08:00:00Z");
        var schedule = scheduleWithStatus(RecurrenceDateStatus.CANCELLED);

        diff(OldNewComparison.compare(series, schedule, Map.of(), MARCH_25, true, false),
                "2027-03-29", DiffType.CANCELLED_NOT_CREATED);
    }

    @Test
    public void createsADateEvenWhenRegistrationClosesAtCreation() {
        var series = series(Frequency.WEEKLY, true, Map.of(), "2027-03-29T08:00:00Z");
        series.getEventData().setRegistrationDeadline(Timestamp.parseTimestamp("2027-03-26T13:00:00Z"));

        diff(compare(series, MARCH_25, Map.of()), "2027-03-29", DiffType.SAME);
    }

    @Test
    public void reportsGenerationOffAndTheOriginalDateOfAMovedSession() {
        var series = series(Frequency.WEEKLY, false, Map.of("2027-03-22 19:00:00 GMT+11", "moved"),
                "2027-03-22T08:00:00Z", "2027-03-29T08:00:00Z");
        Instant moved = Instant.parse("2027-03-23T08:00:00Z");
        Map<String, LiveEvent> events = Map.of("moved", new LiveEvent("moved", StoragePath.ACTIVE_PUBLIC, moved, null, null));

        Comparison result = compare(series, MARCH_25, events);

        assertTrue(diff(result, "2027-03-29", DiffType.GENERATION_OFF).within90Days());
        assertEquals(List.of(new MovedSession("2027-03-22", "moved", moved)), result.movedSessions());
    }

    @Test
    public void doesNotReportTimeChangesForAnInactiveSeries() {
        var series = series(Frequency.WEEKLY, true, Map.of(), "2027-03-29T08:00:00Z", "2027-04-05T08:00:00Z");
        LocalDate today = MARCH_25.atZone(SYDNEY).toLocalDate();
        var schedule = RecurrenceScheduleConversion.convert(List.of(series), Map.of(), today).schedule();

        Comparison result = OldNewComparison.compare(series, schedule, Map.of(), MARCH_25, false, false);

        diff(result, "2027-04-05", DiffType.GENERATION_OFF);
        assertFalse(result.diffs().stream().anyMatch(date -> date.types().contains(DiffType.DST_TIME_CHANGE)));
    }

    private static DateDiff diff(Comparison comparison, String date, DiffType type) {
        DateDiff diff = comparison.diffs().stream().filter(candidate -> date.equals(candidate.date()))
                .findFirst().orElseThrow();
        assertTrue(diff.toString(), diff.types().contains(type));
        return diff;
    }

    private static RecurrenceSchedule scheduleWithStatus(RecurrenceDateStatus status) {
        return RecurrenceSchedule.builder().startTime("19:00").timeZone(SYDNEY.getId()).createDaysBefore(2)
                .dates(Map.of("2027-03-29", RecurrenceDate.builder().status(status).build())).build();
    }

    private static RecurrenceTemplate series(Frequency frequency, boolean enabled, Map<String, String> past, String... dates) {
        List<Timestamp> timestamps = Arrays.stream(dates).map(Timestamp::parseTimestamp).toList();
        NewEventData event = new NewEventData();
        event.setLocation("Sydney NSW 2000, Australia");
        event.setStartDate(timestamps.get(0));
        event.setEndDate(Timestamp.ofTimeSecondsAndNanos(timestamps.get(0).getSeconds() + 3600, 0));
        event.setRegistrationDeadline(timestamps.get(0));
        return RecurrenceTemplate.builder().eventData(event).recurrenceData(RecurrenceData.builder()
                .frequency(frequency).createDaysBefore(2).recurrenceEnabled(enabled)
                .allRecurrences(timestamps).pastRecurrences(past).build()).build();
    }

    private static Comparison compare(RecurrenceTemplate series, Instant now, Map<String, LiveEvent> events) {
        LocalDate today = now.atZone(SYDNEY).toLocalDate();
        var result = RecurrenceScheduleConversion.convert(List.of(series),
                events.isEmpty() ? Map.of() : Map.of("moved", SessionLocation.LIVE), today);
        assertFalse(result.holdDetail(), result.isHeld());
        return OldNewComparison.compare(series, result.schedule(), events, now, true, false);
    }
}
