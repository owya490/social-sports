package com.functions.events.verification;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import org.junit.Test;

import com.functions.events.models.NewEventData;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.services.RecurrenceScheduleConversion.HoldReason;
import com.functions.events.verification.RecurrenceInvariantCheck.Context;
import com.functions.events.verification.RecurrenceInvariantCheck.Report;
import com.functions.events.verification.RecurrenceInvariantCheck.Rule;
import com.functions.events.verification.RecurrenceInvariantCheck.SeriesState;
import com.functions.events.verification.RecurrenceInvariantCheck.Violation;
import com.functions.events.verification.RecurrenceSnapshot.CustomLink;
import com.functions.events.verification.RecurrenceSnapshot.LiveEvent;
import com.functions.events.verification.RecurrenceSnapshot.SeriesCopy;
import com.functions.events.verification.RecurrenceSnapshot.StoragePath;
import com.google.cloud.Timestamp;

public class RecurrenceInvariantCheckConversionTest {
    private static final String SYDNEY_LOCATION = "Olympic Park, Sydney Olympic Park NSW 2127, Australia";
    // Sat 19 Dec 2026, 00:05 Sydney time.
    private static final Instant CRON_RUN = Instant.parse("2026-12-18T13:05:00Z");
    private static final LocalDate CUTOVER_DATE = CRON_RUN.atZone(RecurrenceInvariantCheck.SYDNEY).toLocalDate();

    private static final RecurrenceSnapshot LEGACY = new RecurrenceSnapshot(
            Map.of(
                    // Weekly 19:00 that crosses the end of daylight saving on 4 April 2027.
                    "weekly", List.of(copy(StoragePath.ACTIVE_PUBLIC, weekly("2026-12-21T08:00:00Z", 21),
                            Map.of("2026-12-21 19:00:00 GMT+11", "weekly-1"))),
                    // The organiser moved the first session from Tuesday to Wednesday.
                    "moved", List.of(copy(StoragePath.ACTIVE_PUBLIC, weekly("2026-12-22T07:00:00Z", 9),
                            Map.of("2026-12-22 18:00:00 GMT+11", "moved-1"))),
                    // The organiser deleted the first session.
                    "deleted", List.of(copy(StoragePath.ACTIVE_PUBLIC, weekly("2026-12-22T09:00:00Z", 9),
                            Map.of("2026-12-22 20:00:00 GMT+11", "deleted-1"))),
                    // A finished series that the old cron moved to Inactive.
                    "finished", List.of(copy(StoragePath.INACTIVE_PRIVATE, weekly("2026-11-30T08:00:00Z", 3),
                            Map.of("2026-11-30 19:00:00 GMT+11", "finished-1",
                                    "2026-12-07 19:00:00 GMT+11", "finished-2",
                                    "2026-12-14 19:00:00 GMT+11", "finished-3"))),
                    "copies", List.of(
                            copy(StoragePath.ACTIVE_PRIVATE, weekly("2026-12-24T07:00:00Z", 9), Map.of()),
                            copy(StoragePath.ACTIVE_PUBLIC, weekly("2026-12-24T07:00:00Z", 9), Map.of()))),
            Map.of(
                    "weekly-1", live("weekly-1", "2026-12-21T08:00:00Z", StoragePath.ACTIVE_PUBLIC),
                    "moved-1", live("moved-1", "2026-12-23T07:00:00Z", StoragePath.ACTIVE_PUBLIC),
                    "finished-1", live("finished-1", "2026-11-30T08:00:00Z", StoragePath.INACTIVE_PRIVATE),
                    "finished-2", live("finished-2", "2026-12-07T08:00:00Z", StoragePath.INACTIVE_PRIVATE),
                    "finished-3", live("finished-3", "2026-12-14T08:00:00Z", StoragePath.INACTIVE_PRIVATE)),
            Set.of("deleted-1"),
            Set.of("weekly-1", "moved-1", "deleted-1", "finished-1", "finished-2", "finished-3"),
            List.of(new CustomLink("organiser-1", "link-1", "weekly", "weekly-1")));

    @Test
    public void convertedLegacySeriesPassTheCheck() {
        RecurrenceSnapshot converted = RecurrenceInvariantCheck.convertedAsTheCronWould(LEGACY, CRON_RUN, CUTOVER_DATE);

        Report report = RecurrenceInvariantCheck.check(converted, Context.anyTime(CRON_RUN, CUTOVER_DATE));

        assertTrue(String.valueOf(report.violationCounts()), report.isClean());
        assertEquals(SeriesState.CONVERTED, report.series().get("weekly").state());
        assertEquals(SeriesState.CONVERTED, report.series().get("finished").state());
        assertEquals(SeriesState.HELD, report.series().get("copies").state());
        assertEquals(HoldReason.MULTIPLE_COPIES, report.series().get("copies").holdReason());
    }

    @Test
    public void legacyOldFieldsWouldBreakTheOldFieldRule() {
        // Without the rewrite, allRecurrences still holds the UTC-stepped 18:00 sessions after April.
        RecurrenceSnapshot converted = RecurrenceInvariantCheck.convertedAsTheCronWould(LEGACY, CRON_RUN, CUTOVER_DATE);
        RecurrenceSnapshot unprojected = new RecurrenceSnapshot(
                Map.of("weekly", List.of(new SeriesCopy(StoragePath.ACTIVE_PUBLIC,
                        LEGACY.series().get("weekly").get(0).template(),
                        schedule(converted, "weekly")))),
                LEGACY.liveEvents(), LEGACY.deletedEventIds(), LEGACY.eventsMetadataIds(), List.of());

        Report report = RecurrenceInvariantCheck.check(unprojected, Context.anyTime(CRON_RUN, CUTOVER_DATE));

        assertFalse(report.isClean());
        assertTrue(report.violationCounts().containsKey(Rule.OLD_FIELDS_MATCH));
    }

    @Test
    public void rewritesOldFieldsFromTheDateMap() {
        RecurrenceSnapshot converted = RecurrenceInvariantCheck.convertedAsTheCronWould(LEGACY, CRON_RUN, CUTOVER_DATE);

        RecurrenceData weekly = converted.series().get("weekly").get(0).template().getRecurrenceData();
        RecurrenceData deleted = converted.series().get("deleted").get(0).template().getRecurrenceData();

        assertTrue(weekly.getAllRecurrences().contains(Timestamp.parseTimestamp("2027-04-12T09:00:00Z")));
        assertFalse(weekly.getAllRecurrences().contains(Timestamp.parseTimestamp("2027-04-12T08:00:00Z")));
        assertEquals(Map.of(), deleted.getPastRecurrences());
        assertEquals(RecurrenceDate.builder().status(RecurrenceDateStatus.CANCELLED).eventId("deleted-1").build(),
                schedule(converted, "deleted").getDates().get("2026-12-22"));
        assertEquals("moved-1", schedule(converted, "moved").getDates().get("2026-12-22").getEventId());
    }

    @Test
    public void keepsUncreatedDateScheduledOnLaterRunWithFixedCutover() {
        Instant laterRun = CRON_RUN.plus(4, ChronoUnit.DAYS);
        LocalDate laterRunDate = laterRun.atZone(RecurrenceInvariantCheck.SYDNEY).toLocalDate();

        RecurrenceSnapshot converted = RecurrenceInvariantCheck.convertedAsTheCronWould(LEGACY, laterRun, CUTOVER_DATE);
        RecurrenceSnapshot convertedAtLaterCutover =
                RecurrenceInvariantCheck.convertedAsTheCronWould(LEGACY, laterRun, laterRunDate);

        assertEquals(RecurrenceDateStatus.SCHEDULED, schedule(converted, "weekly").getDates().get("2026-12-28")
                .getStatus());
        assertEquals(RecurrenceDateStatus.CANCELLED, schedule(convertedAtLaterCutover, "weekly").getDates()
                .get("2026-12-28").getStatus());
    }

    @Test
    public void leavesHeldAndConvertedSeriesAsTheyAre() {
        RecurrenceSnapshot converted = RecurrenceInvariantCheck.convertedAsTheCronWould(LEGACY, CRON_RUN, CUTOVER_DATE);
        RecurrenceSnapshot again = RecurrenceInvariantCheck.convertedAsTheCronWould(converted, CRON_RUN, CUTOVER_DATE);

        assertEquals(LEGACY.series().get("copies"), converted.series().get("copies"));
        assertNull(schedule(converted, "copies"));
        assertEquals(converted, again);
    }

    @Test
    public void holdsLegacySeriesWithIncompleteBaseTimes() {
        SeriesCopy noEnd = copy(StoragePath.ACTIVE_PUBLIC, weekly("2026-12-21T08:00:00Z", 3), Map.of());
        noEnd.template().getEventData().setEndDate(null);
        SeriesCopy noDeadline = copy(StoragePath.ACTIVE_PUBLIC, weekly("2026-12-21T08:00:00Z", 3), Map.of());
        noDeadline.template().getEventData().setRegistrationDeadline(null);
        RecurrenceSnapshot legacy = new RecurrenceSnapshot(Map.of("end", List.of(noEnd), "deadline", List.of(noDeadline)),
                Map.of(), Set.of(), Set.of(), List.of());

        RecurrenceSnapshot converted = RecurrenceInvariantCheck.convertedAsTheCronWould(legacy, CRON_RUN, CUTOVER_DATE);
        assertEquals(legacy, converted);
        Report report = RecurrenceInvariantCheck.check(converted, Context.afterCronRun(CRON_RUN, CUTOVER_DATE, List.of()));

        assertEquals(2, report.holdList().size());
        report.holdList().forEach(result -> assertEquals(HoldReason.INVALID_DATA, result.holdReason()));
    }

    @Test
    public void reportsMissingEndDateAfterConversion() {
        SeriesCopy copy = copy(StoragePath.ACTIVE_PUBLIC, weekly("2026-12-21T08:00:00Z", 3), Map.of());
        RecurrenceSnapshot legacy = new RecurrenceSnapshot(Map.of("weekly", List.of(copy)), Map.of(),
                Set.of(), Set.of(), List.of());

        RecurrenceSnapshot converted = RecurrenceInvariantCheck.convertedAsTheCronWould(legacy, CRON_RUN, CUTOVER_DATE);
        converted.series().get("weekly").get(0).template().getEventData().setEndDate(null);
        Report report = RecurrenceInvariantCheck.check(converted, Context.anyTime(CRON_RUN, CUTOVER_DATE));

        assertEquals(SeriesState.CONVERTED, report.series().get("weekly").state());
        assertEquals(List.of(new Violation(Rule.SCHEDULE_VALID, null, "eventData.endDate is missing",
                "Base event end is missing")),
                report.series().get("weekly").violations());
    }

    @Test
    public void reportsBaseEventTimesThatTheCronCannotWrite() {
        Timestamp start = Timestamp.parseTimestamp("2026-12-21T08:00:00Z");
        Timestamp before = Timestamp.parseTimestamp("2026-12-21T07:59:59Z");
        Timestamp after = Timestamp.parseTimestamp("2026-12-21T10:00:00Z");
        SeriesCopy lateDeadline = copy(StoragePath.ACTIVE_PUBLIC, weekly("2026-12-21T08:00:00Z", 3), Map.of());
        lateDeadline.template().getEventData().setRegistrationDeadline(after);
        SeriesCopy earlyEnd = copy(StoragePath.ACTIVE_PUBLIC, weekly("2026-12-21T08:00:00Z", 3), Map.of());
        earlyEnd.template().getEventData().setEndDate(before);
        earlyEnd.template().getEventData().setRegistrationDeadline(before);
        SeriesCopy zeroLength = copy(StoragePath.ACTIVE_PUBLIC, weekly("2026-12-21T08:00:00Z", 3), Map.of());
        zeroLength.template().getEventData().setEndDate(start);
        RecurrenceSnapshot legacy = new RecurrenceSnapshot(Map.of("late-deadline", List.of(lateDeadline),
                "early-end", List.of(earlyEnd), "zero-length", List.of(zeroLength)), Map.of(), Set.of(), Set.of(),
                List.of());

        RecurrenceSnapshot converted = RecurrenceInvariantCheck.convertedAsTheCronWould(legacy, CRON_RUN, CUTOVER_DATE);
        Report report = RecurrenceInvariantCheck.check(converted, Context.anyTime(CRON_RUN, CUTOVER_DATE));

        List<Violation> badTimes = List.of(new Violation(Rule.SCHEDULE_VALID, null,
                "eventData needs startDate <= endDate and registrationDeadline <= endDate",
                "Base event ends before it starts, or registration closes after it ends"));
        assertEquals(badTimes, report.series().get("late-deadline").violations());
        assertEquals(badTimes, report.series().get("early-end").violations());
        assertEquals(List.of(), report.series().get("zero-length").violations());
    }

    private static RecurrenceSchedule schedule(RecurrenceSnapshot snapshot, String seriesId) {
        return snapshot.series().get(seriesId).get(0).schedule();
    }

    private static SeriesCopy copy(StoragePath path, List<Timestamp> allRecurrences,
            Map<String, String> pastRecurrences) {
        NewEventData eventData = new NewEventData();
        eventData.setLocation(SYDNEY_LOCATION);
        eventData.setOrganiserId("organiser-1");
        eventData.setStartDate(allRecurrences.get(0));
        eventData.setEndDate(Timestamp.ofTimeSecondsAndNanos(allRecurrences.get(0).getSeconds() + 3600, 0));
        eventData.setRegistrationDeadline(allRecurrences.get(0));
        return new SeriesCopy(path, RecurrenceTemplate.builder()
                .eventData(eventData)
                .recurrenceData(RecurrenceData.builder()
                        .frequency(RecurrenceData.Frequency.WEEKLY)
                        .recurrenceAmount(allRecurrences.size() - 1)
                        .createDaysBefore(6)
                        .recurrenceEnabled(true)
                        .allRecurrences(allRecurrences)
                        .pastRecurrences(new HashMap<>(pastRecurrences))
                        .build())
                .build(), null);
    }

    private static LiveEvent live(String eventId, String startDate, StoragePath path) {
        return new LiveEvent(eventId, path, Instant.parse(startDate), null, null);
    }

    private static List<Timestamp> weekly(String first, int count) {
        Instant start = Instant.parse(first);
        return IntStream.range(0, count)
                .mapToObj(week -> Timestamp.parseTimestamp(start.plus(7L * week, ChronoUnit.DAYS).toString()))
                .toList();
    }
}
