package com.functions.events.repositories;

import static com.functions.firebase.services.FirebaseService.CollectionPaths.ACTIVE;
import static com.functions.firebase.services.FirebaseService.CollectionPaths.INACTIVE;
import static com.functions.firebase.services.FirebaseService.CollectionPaths.PRIVATE;
import static com.functions.firebase.services.FirebaseService.CollectionPaths.PUBLIC;
import static com.functions.firebase.services.FirebaseService.CollectionPaths.RECURRING_EVENTS;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.services.OldFieldProjection;
import com.functions.events.services.OldFieldProjection.OldFields;
import com.functions.firebase.services.FirebaseService;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.FieldValue;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.QueryDocumentSnapshot;
import com.google.cloud.firestore.Transaction;

/**
 * Reads and writes a series together with its {@link RecurrenceSchedule}, which is stored in the
 * {@value #SCHEDULE} field next to {@code eventData} and {@code recurrenceData}.
 *
 * <p>Writes never use a merge write, because a merge keeps date keys that the new schedule removed.
 * They also never write a mapped POJO over the whole document, because the document can hold fields
 * that the Java models do not map. An update replaces only the fields it names, and a move copies the
 * raw document.
 */
public final class RecurrenceSeriesRepository {
    public static final String SCHEDULE = "schedule";
    public static final String ALL_RECURRENCES = "recurrenceData.allRecurrences";
    public static final String PAST_RECURRENCES = "recurrenceData.pastRecurrences";
    public static final String EVENT_DATA_IS_ACTIVE = "eventData.isActive";
    public static final String EVENT_DATA_IS_PRIVATE = "eventData.isPrivate";

    private static final List<Boolean> BOTH = List.of(true, false);

    private RecurrenceSeriesRepository() {
    }

    /**
     * One stored copy of a series. A healthy series has exactly one copy.
     *
     * @param data     the raw document, including fields that the Java models do not map
     * @param schedule null until the series is converted
     */
    public record SeriesCopy(String seriesId, DocumentReference ref, boolean isActive, boolean isPrivate,
            Map<String, Object> data, RecurrenceTemplate template, @Nullable RecurrenceSchedule schedule) {
    }

    /**
     * The fields that one write replaces. The old fields are required, so that no write of the
     * schedule leaves {@code allRecurrences} and {@code pastRecurrences} out of step with it.
     *
     * @param otherFields more fields to replace, keyed by dot-separated field path below
     *                    {@code eventData} or {@code recurrenceData}, for example
     *                    {@code "eventData.paused"}. A value replaces the whole stored value at its
     *                    path, so name the leaf fields that change: a write of all of
     *                    {@code eventData} would drop the fields that the Java models do not map. A
     *                    map key that contains a dot, such as an email in {@code eventData.attendees},
     *                    cannot be named. Values can be null but not {@link FieldValue} sentinels.
     */
    public record SeriesWrite(RecurrenceSchedule schedule, OldFields oldFields, Map<String, Object> otherFields) {
        public SeriesWrite {
            Objects.requireNonNull(schedule, "schedule");
            Objects.requireNonNull(oldFields, "oldFields");
            otherFields = otherFields == null ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(otherFields));
        }

        /**
         * A write whose old fields are {@link OldFieldProjection#project} of {@code schedule}.
         */
        public static SeriesWrite projected(RecurrenceSchedule schedule, Duration registrationDeadlineOffset,
                Instant now, Map<String, Object> otherFields) {
            return new SeriesWrite(schedule, OldFieldProjection.project(schedule, registrationDeadlineOffset, now),
                    otherFields);
        }

        Map<String, Object> fieldUpdates() {
            Map<String, Object> updates = new LinkedHashMap<>();
            updates.put(SCHEDULE, schedule);
            updates.put(ALL_RECURRENCES, oldFields.allRecurrences());
            updates.put(PAST_RECURRENCES, oldFields.pastRecurrences());
            for (Map.Entry<String, Object> field : otherFields.entrySet()) {
                requireValidPath(field.getKey());
                requireNoOverlap(field.getKey(), updates.keySet());
                if (field.getValue() instanceof FieldValue) {
                    throw new IllegalArgumentException("Field " + field.getKey() + " has a FieldValue sentinel");
                }
                updates.put(field.getKey(), field.getValue());
            }
            return updates;
        }
    }

    public static DocumentReference ref(String seriesId, boolean isActive, boolean isPrivate) {
        return FirebaseService.getFirestore().collection(RECURRING_EVENTS)
                .document(isActive ? ACTIVE : INACTIVE)
                .collection(isPrivate ? PRIVATE : PUBLIC)
                .document(seriesId);
    }

    /**
     * Reads all four paths in the transaction. Call it before any write of the transaction.
     *
     * @return each copy that exists, in the order Active/Private, Active/Public, InActive/Private,
     *         InActive/Public
     */
    public static List<SeriesCopy> readAllCopies(String seriesId, Transaction transaction)
            throws ExecutionException, InterruptedException {
        return toCopies(seriesId, transaction.getAll(allRefs(seriesId)).get());
    }

    /**
     * Reads all four paths outside a transaction, for read-only tools.
     */
    public static List<SeriesCopy> readAllCopies(String seriesId) throws ExecutionException, InterruptedException {
        return toCopies(seriesId, FirebaseService.getFirestore().getAll(allRefs(seriesId)).get());
    }

    /**
     * Every copy of every series.
     *
     * @param copies     the copies of each series, keyed by series ID
     * @param unreadable the error for each document that does not map to the models, keyed by
     *                   document path
     */
    public record AllSeries(Map<String, List<SeriesCopy>> copies, Map<String, String> unreadable) {
    }

    /**
     * Reads every copy of every series outside a transaction, for read-only tools. A document that
     * does not map is reported in {@link AllSeries#unreadable()}, so one bad document does not hide
     * the others.
     */
    public static AllSeries readAllSeries() throws ExecutionException, InterruptedException {
        Firestore db = FirebaseService.getFirestore();
        Map<String, List<SeriesCopy>> series = new HashMap<>();
        Map<String, String> unreadable = new HashMap<>();
        for (boolean isActive : BOTH) {
            for (boolean isPrivate : BOTH) {
                for (QueryDocumentSnapshot snapshot : db.collection(RECURRING_EVENTS)
                        .document(isActive ? ACTIVE : INACTIVE)
                        .collection(isPrivate ? PRIVATE : PUBLIC)
                        .get().get().getDocuments()) {
                    try {
                        SeriesCopy copy = toCopy(snapshot.getId(), snapshot, isActive, isPrivate);
                        series.computeIfAbsent(snapshot.getId(), ignored -> new ArrayList<>()).add(copy);
                    } catch (RuntimeException e) {
                        unreadable.put(snapshot.getReference().getPath(), e.toString());
                    }
                }
            }
        }
        return new AllSeries(series, unreadable);
    }

    /**
     * Replaces the written fields of the copy where it is. Fields that the write does not name keep
     * their stored value.
     */
    public static void update(SeriesCopy copy, SeriesWrite write, Transaction transaction) {
        Map<String, Object> updates = write.fieldUpdates();
        for (String field : updates.keySet()) {
            // The path of the copy decides these values; only a move changes them.
            requireNoOverlap(field, List.of(EVENT_DATA_IS_ACTIVE, EVENT_DATA_IS_PRIVATE));
        }
        transaction.update(copy.ref(), updates);
    }

    /**
     * Writes the series to the path for {@code isActive} and {@code isPrivate} and deletes the old
     * copy in the same transaction. The new document is the raw old document with the write applied,
     * and with {@code eventData.isActive} and {@code eventData.isPrivate} set to match the new path.
     * The transaction fails if a copy already exists at the new path.
     */
    public static void move(SeriesCopy copy, boolean isActive, boolean isPrivate, SeriesWrite write,
            Transaction transaction) {
        if (copy.isActive() == isActive && copy.isPrivate() == isPrivate) {
            throw new IllegalArgumentException("Series " + copy.seriesId() + " is already at this path");
        }
        Map<String, Object> updates = write.fieldUpdates();
        // Applied last, so they win over an eventData value in the write.
        updates.remove(EVENT_DATA_IS_ACTIVE);
        updates.remove(EVENT_DATA_IS_PRIVATE);
        updates.put(EVENT_DATA_IS_ACTIVE, isActive);
        updates.put(EVENT_DATA_IS_PRIVATE, isPrivate);
        transaction.create(ref(copy.seriesId(), isActive, isPrivate), applyFieldUpdates(copy.data(), updates));
        transaction.delete(copy.ref());
    }

    /**
     * Returns a copy of {@code data} with each dot-separated field path set to its value, as
     * {@link Transaction#update} would set it. Maps on the path are copied, so {@code data} does not
     * change.
     */
    static Map<String, Object> applyFieldUpdates(Map<String, Object> data, Map<String, Object> updates) {
        Map<String, Object> result = new HashMap<>(data);
        for (Map.Entry<String, Object> update : updates.entrySet()) {
            String[] segments = update.getKey().split("\\.");
            Map<String, Object> parent = result;
            for (int i = 0; i < segments.length - 1; i++) {
                Object child = parent.get(segments[i]);
                Map<String, Object> childCopy = new HashMap<>();
                if (child instanceof Map<?, ?> childMap) {
                    childMap.forEach((key, value) -> childCopy.put((String) key, value));
                } else if (child != null) {
                    throw new IllegalArgumentException("Field " + update.getKey() + " goes through "
                            + segments[i] + ", which is not a map");
                }
                parent.put(segments[i], childCopy);
                parent = childCopy;
            }
            parent.put(segments[segments.length - 1], update.getValue());
        }
        return result;
    }

    private static final Pattern FIELD_PATH = Pattern.compile("(eventData|recurrenceData)(\\.[^.~*/\\[\\]]+)+");

    private static void requireValidPath(String field) {
        if (!FIELD_PATH.matcher(field).matches()) {
            throw new IllegalArgumentException("Field " + field + " is not a path below eventData or recurrenceData");
        }
    }

    private static void requireNoOverlap(String field, Iterable<String> paths) {
        for (String path : paths) {
            if (field.equals(path) || field.startsWith(path + ".") || path.startsWith(field + ".")) {
                throw new IllegalArgumentException("Field " + field + " overlaps " + path);
            }
        }
    }

    private static DocumentReference[] allRefs(String seriesId) {
        List<DocumentReference> refs = new ArrayList<>();
        for (boolean isActive : BOTH) {
            for (boolean isPrivate : BOTH) {
                refs.add(ref(seriesId, isActive, isPrivate));
            }
        }
        return refs.toArray(new DocumentReference[0]);
    }

    private static List<SeriesCopy> toCopies(String seriesId, List<DocumentSnapshot> snapshots) {
        List<SeriesCopy> copies = new ArrayList<>();
        for (DocumentSnapshot snapshot : snapshots) {
            if (snapshot.exists()) {
                DocumentReference ref = snapshot.getReference();
                // RecurringEvents/{Active|InActive}/{Private|Public}/{id}
                copies.add(toCopy(seriesId, snapshot, ACTIVE.equals(ref.getParent().getParent().getId()),
                        PRIVATE.equals(ref.getParent().getId())));
            }
        }
        return copies;
    }

    private static SeriesCopy toCopy(String seriesId, DocumentSnapshot snapshot, boolean isActive,
            boolean isPrivate) {
        RecurrenceTemplate template = snapshot.toObject(RecurrenceTemplate.class);
        if (template == null) {
            throw new IllegalStateException("Failed to map series " + snapshot.getReference().getPath());
        }
        Map<String, Object> data = snapshot.getData();
        return new SeriesCopy(seriesId, snapshot.getReference(), isActive, isPrivate,
                data == null ? Map.of() : data, template,
                snapshot.contains(SCHEDULE) ? snapshot.get(SCHEDULE, RecurrenceSchedule.class) : null);
    }
}
