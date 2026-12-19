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
    private static final String RECURRENCE_TEMPLATE_ID_FIELD = "recurrenceTemplateId";
    private static final String RECURRENCE_DATE_FIELD = "recurrenceDate";
    private static final String DELETED_EVENTS = "DeletedEvents";
    private static final String EVENTS_METADATA = "EventsMetadata";
    private static final String CUSTOM_LINKS = "CustomLinks/Events";
    private static final String RECURRING_LINK_TYPE = "recurring";

    private RecurrenceSnapshotLoader() {
    }

    /**
     * @param snapshot   the series that could be read
     * @param unreadable storage path enum name and series ID to the parse error
     */
    public record Loaded(RecurrenceSnapshot snapshot, Map<String, String> unreadable) {
    }

    public static Loaded load(ReadOnlyFirestore firestore) {
        Map<String, List<SeriesCopy>> series = new TreeMap<>();
        Map<String, String> unreadable = new TreeMap<>();
        Set<String> referencedEventIds = new LinkedHashSet<>();
        for (StoragePath path : StoragePath.values()) {
            firestore.stream("RecurringEvents/" + collectionSuffix(path)).forEach(document -> {
                try {
                    RecurrenceTemplate template = document.template();
                    RecurrenceSchedule schedule = document.schedule();
                    if (template == null) {
                        throw new IllegalStateException("empty document");
                    }
                    referencedEventIds.addAll(eventIds(template, schedule));
                    series.computeIfAbsent(document.id(), ignored -> new ArrayList<>())
                            .add(new SeriesCopy(path, template, schedule));
                } catch (RuntimeException e) {
                    unreadable.put(path.name() + "/" + document.id(),
                            "Cannot read series data (" + e.getClass().getSimpleName() + ")");
                }
            });
        }

        Map<String, LiveEvent> liveEvents = new HashMap<>();
        for (StoragePath path : StoragePath.values()) {
            String collection = "Events/" + collectionSuffix(path);
            List<String> paths = referencedEventIds.stream().map(id -> collection + "/" + id).toList();
            firestore.getAll(paths).forEach(document -> liveEvents.putIfAbsent(document.id(), liveEvent(document, path)));
            firestore.streamWhereStringFieldExists(collection, RECURRENCE_TEMPLATE_ID_FIELD)
                    .forEach(document -> liveEvents.putIfAbsent(document.id(), liveEvent(document, path)));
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
                            document.string("referenceId"),
                            document.string("eventReference"))));
        }
        return new Loaded(new RecurrenceSnapshot(series, liveEvents, deletedEventIds, eventsMetadataIds, customLinks),
                unreadable);
    }

    private static String collectionSuffix(StoragePath path) {
        return switch (path) {
            case ACTIVE_PUBLIC -> "Active/Public";
            case ACTIVE_PRIVATE -> "Active/Private";
            case INACTIVE_PUBLIC -> "InActive/Public";
            case INACTIVE_PRIVATE -> "InActive/Private";
        };
    }

    /**
     * A link's document ID is the text that the organiser chose for the link, so reports use a hash.
     */
    static String linkId(String organiserId, String documentId) {
        return "link-" + hashId(organiserId + "/" + documentId);
    }

    static String hashId(String id) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(id.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 6);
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
        ids.removeIf(id -> id.isBlank() || id.contains("/"));
        return ids;
    }

    private static Set<String> ids(ReadOnlyFirestore firestore, String collection, Set<String> eventIds) {
        Set<String> ids = new LinkedHashSet<>();
        firestore.getAll(eventIds.stream().map(id -> collection + "/" + id).toList())
                .forEach(document -> ids.add(document.id()));
        return ids;
    }

    private static LiveEvent liveEvent(ReadOnlyFirestore.Document document, StoragePath path) {
        Timestamp timestamp = document.timestamp("startDate");
        Instant start = timestamp == null ? null : Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
        return new LiveEvent(document.id(), path, start, document.string(RECURRENCE_TEMPLATE_ID_FIELD),
                document.string(RECURRENCE_DATE_FIELD));
    }
}
