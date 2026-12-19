package com.functions.events.verification;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.annotation.Nullable;

import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.RecurrenceTemplate;

/**
 * The series and events that the invariant check reads, held in memory. A loader fills it from
 * Firestore or from fixtures; the check itself does no I/O.
 *
 * @param series            every copy of every series, by series ID
 * @param liveEvents        events in the four {@code Events} paths, by event ID
 * @param deletedEventIds   IDs of the documents in {@code DeletedEvents}
 * @param eventsMetadataIds IDs of the documents in {@code EventsMetadata}
 * @param customLinks       every custom link of type {@code recurring}
 */
public record RecurrenceSnapshot(
        Map<String, List<SeriesCopy>> series,
        Map<String, LiveEvent> liveEvents,
        Set<String> deletedEventIds,
        Set<String> eventsMetadataIds,
        List<CustomLink> customLinks) {

    public RecurrenceSnapshot {
        series = Map.copyOf(series);
        liveEvents = Map.copyOf(liveEvents);
        deletedEventIds = Set.copyOf(deletedEventIds);
        eventsMetadataIds = Set.copyOf(eventsMetadataIds);
        customLinks = List.copyOf(customLinks);
    }

    /** The four paths that hold both series and events. */
    public enum StoragePath {
        ACTIVE_PUBLIC("Active", "Public"),
        ACTIVE_PRIVATE("Active", "Private"),
        INACTIVE_PUBLIC("InActive", "Public"),
        INACTIVE_PRIVATE("InActive", "Private");

        private final String activeSegment;
        private final String privateSegment;

        StoragePath(String activeSegment, String privateSegment) {
            this.activeSegment = activeSegment;
            this.privateSegment = privateSegment;
        }

        public String seriesCollection() {
            return "RecurringEvents/" + activeSegment + "/" + privateSegment;
        }

        public String eventCollection() {
            return "Events/" + activeSegment + "/" + privateSegment;
        }
    }

    /**
     * One copy of a series document.
     *
     * @param schedule the {@code schedule} field; null when the series is not converted
     */
    public record SeriesCopy(StoragePath path, RecurrenceTemplate template, @Nullable RecurrenceSchedule schedule) {
    }

    /**
     * The fields of a live event that the check reads.
     *
     * @param recurrenceTemplateId set only on sessions that the new code created
     * @param recurrenceDate       the date key of such a session, set with {@code recurrenceTemplateId}
     */
    public record LiveEvent(String eventId, StoragePath path, @Nullable Instant startDate,
            @Nullable String recurrenceTemplateId, @Nullable String recurrenceDate) {
    }

    /**
     * A custom link of type {@code recurring}.
     *
     * @param eventReference the event the link opens; null or empty when it has no target
     */
    public record CustomLink(String organiserId, String linkId, @Nullable String referenceId,
            @Nullable String eventReference) {
    }

    /**
     * A session creation as an observer saw it, for example the emulator harness that reads the series
     * and the new event inside the cron transaction. {@code startTime} and {@code timeZone} are the
     * series values at that moment, not values that the cron reports about itself. The check compares
     * the session start with them, because an organiser can move a session or change the start time
     * later.
     */
    public record CreationRecord(String seriesId, String date, String eventId, String startTime, String timeZone,
            Instant startDate) {
    }
}
