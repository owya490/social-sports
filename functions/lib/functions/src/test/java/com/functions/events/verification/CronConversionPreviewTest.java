package com.functions.events.verification;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.time.Instant;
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
import com.functions.events.verification.RecurrenceInvariantCheck.SeriesState;
import com.functions.events.verification.RecurrenceSnapshot.CustomLink;
import com.functions.events.verification.RecurrenceSnapshot.LiveEvent;
import com.functions.events.verification.RecurrenceSnapshot.SeriesCopy;
import com.functions.events.verification.RecurrenceSnapshot.StoragePath;
import com.google.cloud.Timestamp;

public class CronConversionPreviewTest {
    private static final String SYDNEY_LOCATION = "Olympic Park, Sydney Olympic Park NSW 2127, Australia";
    // Sat 19 Dec 2026, 00:05 Sydney time.
    private static final Instant CRON_RUN = Instant.parse("2026-12-18T13:05:00Z");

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
        CronConversionPreview.Preview preview = CronConversionPreview.apply(LEGACY, CRON_RUN);

        Report report = RecurrenceInvariantCheck.check(preview.converted(), Context.anyTime(CRON_RUN));

        assertTrue(String.valueOf(report.violationCounts()), report.isClean());
        assertEquals(SeriesState.CONVERTED, report.series().get("weekly").state());
        assertEquals(SeriesState.CONVERTED, report.series().get("finished").state());
        assertEquals(SeriesState.HELD, report.series().get("copies").state());
        assertEquals(HoldReason.MULTIPLE_COPIES, preview.conversions().get("copies").holdReason());
    }

    @Test
    public void legacyOldFieldsWouldBreakTheOldFieldRule() {
        // Without the rewrite, allRecurrences still holds the UTC-stepped 18:00 sessions after April.
        RecurrenceSnapshot unprojected = new RecurrenceSnapshot(
                Map.of("weekly", List.of(new SeriesCopy(StoragePath.ACTIVE_PUBLIC,
                        LEGACY.series().get("weekly").get(0).template(),
                        schedule(CronConversionPreview.apply(LEGACY, CRON_RUN), "weekly")))),
                LEGACY.liveEvents(), LEGACY.deletedEventIds(), LEGACY.eventsMetadataIds(), List.of());

        Report report = RecurrenceInvariantCheck.check(unprojected, Context.anyTime(CRON_RUN));

        assertFalse(report.isClean());
        assertTrue(report.violationCounts().containsKey(RecurrenceInvariantCheck.Rule.OLD_FIELDS_MATCH));
    }

    @Test
    public void rewritesOldFieldsFromTheDateMap() {
        CronConversionPreview.Preview preview = CronConversionPreview.apply(LEGACY, CRON_RUN);

        RecurrenceData weekly = preview.converted().series().get("weekly").get(0).template().getRecurrenceData();
        RecurrenceData deleted = preview.converted().series().get("deleted").get(0).template().getRecurrenceData();

        assertTrue(weekly.getAllRecurrences().contains(Timestamp.parseTimestamp("2027-04-12T09:00:00Z")));
        assertFalse(weekly.getAllRecurrences().contains(Timestamp.parseTimestamp("2027-04-12T08:00:00Z")));
        assertEquals(Map.of(), deleted.getPastRecurrences());
        assertEquals(RecurrenceDate.builder().status(RecurrenceDateStatus.CANCELLED).eventId("deleted-1").build(),
                schedule(preview, "deleted").getDates().get("2026-12-22"));
        assertEquals("moved-1", schedule(preview, "moved").getDates().get("2026-12-22").getEventId());
    }

    @Test
    public void leavesHeldAndConvertedSeriesAsTheyAre() {
        CronConversionPreview.Preview preview = CronConversionPreview.apply(LEGACY, CRON_RUN);
        CronConversionPreview.Preview again = CronConversionPreview.apply(preview.converted(), CRON_RUN);

        assertEquals(LEGACY.series().get("copies"), preview.converted().series().get("copies"));
        assertNull(preview.converted().series().get("copies").get(0).schedule());
        assertEquals(preview.converted().series().get("weekly"), again.converted().series().get("weekly"));
        assertEquals(Set.of("copies"), again.conversions().keySet());
    }

    private static RecurrenceSchedule schedule(CronConversionPreview.Preview preview, String seriesId) {
        return preview.converted().series().get(seriesId).get(0).schedule();
    }

    private static SeriesCopy copy(StoragePath path, List<Timestamp> allRecurrences,
            Map<String, String> pastRecurrences) {
        NewEventData eventData = new NewEventData();
        eventData.setLocation(SYDNEY_LOCATION);
        eventData.setStartDate(allRecurrences.get(0));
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
