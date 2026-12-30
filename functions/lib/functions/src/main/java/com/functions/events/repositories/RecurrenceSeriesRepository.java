package com.functions.events.repositories;

import static com.functions.events.repositories.RecurrenceTemplateRepository.getRecurrenceTemplateCollectionRef;
import static com.functions.events.repositories.RecurrenceTemplateRepository.getRecurrenceTemplateDocRef;
import static com.functions.firebase.services.FirebaseService.CollectionPaths.ACTIVE;
import static com.functions.firebase.services.FirebaseService.CollectionPaths.PRIVATE;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;

import javax.annotation.Nullable;

import com.functions.events.exceptions.RecurrenceTemplateConflictException;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.models.ReservedSlot;
import com.functions.events.services.OldFieldProjection;
import com.functions.events.services.OldFieldProjection.OldFields;
import com.functions.events.utils.RecurrenceScheduleTimes;
import com.functions.firebase.services.FirebaseService;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.FieldMask;
import com.google.cloud.firestore.FieldValue;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.QueryDocumentSnapshot;
import com.google.cloud.firestore.Transaction;
import com.google.cloud.firestore.TransactionOptions;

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
     * A schedule and the direct child fields to replace in {@code eventData} and
     * {@code recurrenceData}. The repository derives the rollback fields from the schedule.
     */
    public record SeriesWrite(RecurrenceSchedule schedule, Instant now, Map<String, Object> eventDataFields,
            Map<String, Object> recurrenceDataFields) {
        public SeriesWrite {
            Objects.requireNonNull(now, "now");
            schedule = schedule.toBuilder()
                    .dates(Map.copyOf(schedule.getDates()))
                    .reservedSlots(schedule.getReservedSlots().stream()
                            // The old reservation flow ignores null entries in stored lists.
                            .filter(Objects::nonNull)
                            .map(slot -> new ReservedSlot(slot.getEmail(), slot.getName(), slot.getSlots()))
                            .toList())
                    .build();
            eventDataFields = copyFields(eventDataFields, Set.of("startDate"));
            recurrenceDataFields = copyFields(recurrenceDataFields,
                    Set.of("allRecurrences", "pastRecurrences", "createDaysBefore", "reservedSlots"));
        }
    }

    private static Map<String, Object> copyFields(Map<String, Object> fields, Set<String> reservedFields) {
        if (fields == null) {
            return Map.of();
        }
        Map<String, Object> copy = new HashMap<>();
        fields.forEach((key, value) -> {
            if (key == null || key.isEmpty() || !Character.isJavaIdentifierStart(key.codePointAt(0))
                    || !key.codePoints().allMatch(Character::isJavaIdentifierPart) || reservedFields.contains(key)) {
                throw new IllegalArgumentException("Cannot write child field " + key);
            }
            copy.put(key, copyFieldValue(value));
        });
        return Collections.unmodifiableMap(copy);
    }

    private static Object copyFieldValue(Object value) {
        if (value instanceof FieldValue) {
            throw new IllegalArgumentException("FieldValue sentinels are not supported");
        }
        if (value instanceof Map<?, ?> map) {
            Map<Object, Object> copy = new HashMap<>();
            map.forEach((key, child) -> copy.put(key, copyFieldValue(child)));
            return Collections.unmodifiableMap(copy);
        }
        if (value instanceof List<?> list) {
            return list.stream().map(RecurrenceSeriesRepository::copyFieldValue).toList();
        }
        // A model object stays mutable after the copy, so callers convert it to a map first.
        if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean
                || value instanceof Timestamp) {
            return value;
        }
        throw new IllegalArgumentException("Unsupported field value type " + value.getClass().getName());
    }

    /**
     * Reads all four paths in the transaction. Call it before any write of the transaction.
     *
     * @return each copy that exists, in the order Active/Private, Active/Public, InActive/Private,
     *         InActive/Public
     */
    public static List<SeriesCopy> readAllCopies(String seriesId, Transaction transaction)
            throws ExecutionException, InterruptedException {
        return toCopies(seriesId, readSnapshots(seriesId, transaction));
    }

    public static List<SeriesCopy> readForCreate(String seriesId, Transaction transaction)
            throws ExecutionException, InterruptedException {
        return copiesOrConflict(seriesId, readSnapshots(seriesId, transaction));
    }

    public static List<DocumentSnapshot> readSessionCandidates(String uid, Set<String> hints,
            Transaction transaction) throws ExecutionException, InterruptedException {
        // A session does not name its series, and the organiser list can omit a series. Read only the
        // membership fields so that other series data cannot prevent deletion.
        String[] membership = {"schedule.dates", "recurrenceData.pastRecurrences"};
        List<DocumentSnapshot> candidates = new ArrayList<>();
        Set<String> missing = new HashSet<>(hints);
        for (boolean active : BOTH) {
            for (boolean privateSeries : BOTH) {
                var owned = getRecurrenceTemplateCollectionRef(active, privateSeries)
                        .whereEqualTo("eventData.organiserId", uid).select(membership);
                candidates.addAll(transaction.get(owned).get().getDocuments());
            }
        }
        candidates.forEach(doc -> missing.remove(doc.getId()));
        if (!missing.isEmpty()) {
            List<DocumentReference> refs = new ArrayList<>();
            for (String id : missing) {
                Collections.addAll(refs, allRefs(id));
            }
            transaction.getAll(refs.toArray(DocumentReference[]::new), FieldMask.of(membership))
                    .get().stream().filter(DocumentSnapshot::exists).forEach(candidates::add);
        }
        return candidates;
    }

    public static List<SeriesCopy> readAllCopies(String seriesId) throws ExecutionException, InterruptedException {
        List<DocumentSnapshot> snapshots = FirebaseService.getFirestore()
                .runTransaction(transaction -> readSnapshots(seriesId, transaction),
                        TransactionOptions.createReadOnlyOptionsBuilder().build()).get();
        return copiesOrConflict(seriesId, snapshots);
    }

    private static List<SeriesCopy> copiesOrConflict(String seriesId, List<DocumentSnapshot> snapshots) {
        try {
            return toCopies(seriesId, snapshots);
        } catch (RuntimeException e) {
            throw new RecurrenceTemplateConflictException(seriesId, "Unable to read the stored recurrence series", e);
        }
    }

    private static List<DocumentSnapshot> readSnapshots(String seriesId, Transaction transaction)
            throws ExecutionException, InterruptedException {
        return transaction.getAll(allRefs(seriesId)).get();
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
     * Reads every copy from one snapshot so a concurrent move cannot hide or duplicate a series.
     */
    public static AllSeries readAllSeries() throws ExecutionException, InterruptedException {
        Firestore db = FirebaseService.getFirestore();
        return db.runTransaction(transaction -> {
            Map<String, List<SeriesCopy>> series = new HashMap<>();
            Map<String, String> unreadable = new HashMap<>();
            for (boolean isActive : BOTH) {
                for (boolean isPrivate : BOTH) {
                    for (QueryDocumentSnapshot snapshot : transaction
                            .get(getRecurrenceTemplateCollectionRef(isActive, isPrivate)).get().getDocuments()) {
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
        }, TransactionOptions.createReadOnlyOptionsBuilder().build()).get();
    }

    /**
     * Replaces the written fields of the copy where it is. Fields that the write does not name keep
     * their stored value.
     */
    public static void update(SeriesCopy copy, SeriesWrite write, Transaction transaction) {
        if (write.eventDataFields().containsKey("isActive") || write.eventDataFields().containsKey("isPrivate")) {
            throw new IllegalArgumentException("Move the series to change isActive or isPrivate");
        }
        Map<String, Object> eventData = eventDataUpdates((Map<?, ?>) copy.data().get("eventData"), write);
        Map<String, Object> updates = new HashMap<>();
        updates.put(SCHEDULE, write.schedule());
        eventData.forEach((key, value) -> updates.put("eventData." + key, value));
        recurrenceDataUpdates(write, eventData).forEach((key, value) -> updates.put("recurrenceData." + key, value));
        transaction.update(copy.ref(), updates);
    }

    public static void create(String id, boolean isPrivate, Map<String, Object> baseEventData, SeriesWrite write,
            String createRequestHash, Transaction transaction) {
        Map<String, Object> eventData = new HashMap<>(baseEventData);
        eventData.putAll(eventDataUpdates(baseEventData, write));
        eventData.put("isActive", true);
        eventData.put("isPrivate", isPrivate);
        transaction.create(getRecurrenceTemplateDocRef(id, true, isPrivate), Map.of(
                "eventData", eventData, "recurrenceData", recurrenceDataUpdates(write, eventData),
                SCHEDULE, write.schedule(), "createRequestHash", createRequestHash));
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
        Map<String, Object> eventData = copyChildren(copy.data(), "eventData");
        Map<String, Object> eventUpdates = eventDataUpdates(eventData, write);
        eventData.putAll(eventUpdates);
        eventData.put("isActive", isActive);
        eventData.put("isPrivate", isPrivate);
        Map<String, Object> recurrenceData = copyChildren(copy.data(), "recurrenceData");
        recurrenceData.putAll(recurrenceDataUpdates(write, eventUpdates));
        Map<String, Object> data = new HashMap<>(copy.data());
        data.put(SCHEDULE, write.schedule());
        data.put("eventData", eventData);
        data.put("recurrenceData", recurrenceData);
        transaction.create(getRecurrenceTemplateDocRef(copy.seriesId(), isActive, isPrivate), data);
        transaction.delete(copy.ref());
    }

    private static Map<String, Object> eventDataUpdates(Map<?, ?> stored, SeriesWrite write) {
        Map<String, Object> updates = new HashMap<>(write.eventDataFields());
        // The old cron copies the base event's duration and deadline offset to each session. The base
        // start follows the schedule; a stored end or deadline moves with it, and a caller value is final.
        Instant start = baseEventTime(stored, "startDate");
        LocalDate date = start.atZone(ZoneId.of(write.schedule().getTimeZone())).toLocalDate();
        Instant newStart = RecurrenceScheduleTimes.startInstant(write.schedule(), date);
        Duration shift = Duration.between(start, newStart);
        updates.put("startDate", RecurrenceScheduleTimes.toTimestamp(newStart));
        for (String key : List.of("endDate", "registrationDeadline")) {
            if (!write.eventDataFields().containsKey(key)) {
                updates.put(key, RecurrenceScheduleTimes.toTimestamp(baseEventTime(stored, key).plus(shift)));
            }
        }
        Instant end = baseEventTime(updates, "endDate");
        if (end.isBefore(newStart) || baseEventTime(updates, "registrationDeadline").isAfter(end)) {
            throw new IllegalArgumentException("eventData needs start <= endDate and registrationDeadline <= endDate");
        }
        return updates;
    }

    private static Instant baseEventTime(Map<?, ?> eventData, String key) {
        if (eventData != null && eventData.get(key) instanceof Timestamp time) {
            return time.toSqlTimestamp().toInstant();
        }
        throw new IllegalArgumentException("Missing timestamp at eventData." + key);
    }

    private static Map<String, Object> recurrenceDataUpdates(SeriesWrite write, Map<String, Object> eventData) {
        Duration duration = RecurrenceScheduleTimes.sessionDuration((Timestamp) eventData.get("startDate"),
                (Timestamp) eventData.get("endDate"));
        RecurrenceSchedule schedule = write.schedule();
        OldFields oldFields = OldFieldProjection.project(schedule, duration, write.now());
        Map<String, Object> updates = new HashMap<>(write.recurrenceDataFields());
        updates.put("allRecurrences", oldFields.allRecurrences());
        updates.put("pastRecurrences", oldFields.pastRecurrences());
        updates.put("createDaysBefore", schedule.getCreateDaysBefore());
        updates.put("reservedSlots", schedule.getReservedSlots());
        return updates;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> copyChildren(Map<String, Object> data, String key) {
        Map<String, Object> children = (Map<String, Object>) data.get(key);
        return children == null ? new HashMap<>() : new HashMap<>(children);
    }

    private static DocumentReference[] allRefs(String seriesId) {
        List<DocumentReference> refs = new ArrayList<>();
        for (boolean isActive : BOTH) {
            for (boolean isPrivate : BOTH) {
                refs.add(getRecurrenceTemplateDocRef(seriesId, isActive, isPrivate));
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
