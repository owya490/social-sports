package com.functions.events.tools;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.verification.RecurrenceSnapshot;
import com.functions.events.verification.RecurrenceSnapshot.CustomLink;
import com.functions.events.verification.RecurrenceSnapshot.LiveEvent;
import com.functions.events.verification.RecurrenceSnapshot.SeriesCopy;
import com.functions.events.verification.RecurrenceSnapshot.StoragePath;
import com.google.cloud.Timestamp;

/**
 * Reads the series, their sessions and their custom links into a {@link RecurrenceSnapshot}. It
 * reads only the events that a series names or that name a series, not every event.
 */
public final class RecurrenceSnapshotLoader {
    static final String SCHEDULE_FIELD = "schedule";
    static final String RECURRENCE_TEMPLATE_ID_FIELD = "recurrenceTemplateId";
    static final String RECURRENCE_DATE_FIELD = "recurrenceDate";
    private static final String DELETED_EVENTS = "DeletedEvents";
    private static final String EVENTS_METADATA = "EventsMetadata";
    private static final String CUSTOM_LINKS = "CustomLinks/Events";
    private static final String RECURRING_LINK_TYPE = "recurring";

    private RecurrenceSnapshotLoader() {
    }

    /**
     * @param snapshot   the series that could be read
     * @param unreadable series document path to the parse error, for documents that could not be read
     */
    public record Loaded(RecurrenceSnapshot snapshot, Map<String, String> unreadable) {
    }

    public static Loaded load(ReadOnlyFirestore firestore) {
        Map<String, List<SeriesCopy>> series = new TreeMap<>();
        Map<String, String> unreadable = new TreeMap<>();
        Set<String> referencedEventIds = new LinkedHashSet<>();
        for (StoragePath path : StoragePath.values()) {
            firestore.stream(path.seriesCollection()).forEach(document -> {
                try {
                    RecurrenceTemplate template = document.toObject(RecurrenceTemplate.class);
                    RecurrenceSchedule schedule = document.get(SCHEDULE_FIELD, RecurrenceSchedule.class);
                    if (template == null) {
                        throw new IllegalStateException("empty document");
                    }
                    series.computeIfAbsent(document.id(), ignored -> new ArrayList<>())
                            .add(new SeriesCopy(path, template, schedule));
                    referencedEventIds.addAll(eventIds(template, schedule));
                } catch (RuntimeException e) {
                    unreadable.put(document.path(), e.getClass().getSimpleName() + ": " + e.getMessage());
                }
            });
        }

        Map<String, LiveEvent> liveEvents = new HashMap<>();
        for (StoragePath path : StoragePath.values()) {
            List<String> paths = referencedEventIds.stream().map(id -> path.eventCollection() + "/" + id).toList();
            firestore.getAll(paths).forEach(document -> liveEvents.put(document.id(), liveEvent(document, path)));
            firestore.streamWhereStringFieldExists(path.eventCollection(), RECURRENCE_TEMPLATE_ID_FIELD)
                    .forEach(document -> liveEvents.put(document.id(), liveEvent(document, path)));
        }
        Set<String> sessionIds = new LinkedHashSet<>(referencedEventIds);
        sessionIds.addAll(liveEvents.keySet());
        Set<String> deletedEventIds = ids(firestore, DELETED_EVENTS, referencedEventIds);
        Set<String> eventsMetadataIds = ids(firestore, EVENTS_METADATA, sessionIds);

        List<CustomLink> customLinks = new ArrayList<>();
        for (String organiserId : firestore.listCollectionIds(CUSTOM_LINKS)) {
            firestore.streamWhereEqualTo(CUSTOM_LINKS + "/" + organiserId, "type", RECURRING_LINK_TYPE)
                    .forEach(document -> customLinks.add(new CustomLink(organiserId,
                            linkId(organiserId, document.id()),
                            stringField(document, "referenceId"),
                            stringField(document, "eventReference"))));
        }
        return new Loaded(new RecurrenceSnapshot(series, liveEvents, deletedEventIds, eventsMetadataIds, customLinks),
                unreadable);
    }

    /**
     * A link's document ID is the text that the organiser chose for the link, so reports use a hash.
     */
    static String linkId(String organiserId, String documentId) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((organiserId + "/" + documentId).getBytes(StandardCharsets.UTF_8));
            return "link-" + HexFormat.of().formatHex(digest).substring(0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Set<String> eventIds(RecurrenceTemplate template, RecurrenceSchedule schedule) {
        Set<String> ids = new LinkedHashSet<>();
        if (template.getRecurrenceData() != null && template.getRecurrenceData().getPastRecurrences() != null) {
            template.getRecurrenceData().getPastRecurrences().values().forEach(id -> {
                if (id != null) {
                    ids.add(id);
                }
            });
        }
        if (schedule != null && schedule.getDates() != null) {
            for (RecurrenceDate date : schedule.getDates().values()) {
                if (date != null && date.getEventId() != null) {
                    ids.add(date.getEventId());
                }
            }
        }
        return ids;
    }

    private static Set<String> ids(ReadOnlyFirestore firestore, String collection, Set<String> eventIds) {
        Set<String> ids = new LinkedHashSet<>();
        firestore.getAll(eventIds.stream().map(id -> collection + "/" + id).toList())
                .forEach(document -> ids.add(document.id()));
        return ids;
    }

    private static LiveEvent liveEvent(ReadOnlyFirestore.Document document, StoragePath path) {
        Object startDate = document.get("startDate");
        Instant start = startDate instanceof Timestamp timestamp
                ? Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos())
                : null;
        return new LiveEvent(document.id(), path, start, stringField(document, RECURRENCE_TEMPLATE_ID_FIELD),
                stringField(document, RECURRENCE_DATE_FIELD));
    }

    private static String stringField(ReadOnlyFirestore.Document document, String field) {
        return document.get(field) instanceof String value ? value : null;
    }
}
