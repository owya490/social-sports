package com.functions.events.repositories;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.events.models.EventData;
import com.functions.events.models.EventMetadata;
import com.functions.events.utils.EventsUtils;
import com.functions.firebase.services.FirebaseService;
import com.google.api.core.ApiFuture;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.FieldMask;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.google.cloud.firestore.QueryDocumentSnapshot;
import com.google.cloud.firestore.QuerySnapshot;
import com.google.cloud.firestore.Transaction;

public class EventsRepository {
    private static final Logger logger = LoggerFactory.getLogger(EventsRepository.class);

    public static Optional<EventData> getEventById(String eventId) {
        return getEventById(eventId, Optional.empty());
    }

    public static Optional<EventData> getActivePublicEventById(String eventId) {
        return getActiveEventById(eventId, false);
    }

    public static Optional<EventData> getActiveEventById(String eventId) {
        Optional<EventData> publicEvent = getActivePublicEventById(eventId);
        return publicEvent.isPresent() ? publicEvent : getActiveEventById(eventId, true);
    }

    public static Optional<EventData> getActiveEventById(String eventId, boolean isPrivate, Transaction transaction) {
        DocumentReference eventRef = EventsUtils.getEventRef(FirebaseService.getFirestore(), eventId, isPrivate);
        return readActiveEvent(eventId, transaction.get(eventRef));
    }

    private static Optional<EventData> getActiveEventById(String eventId, boolean isPrivate) {
        DocumentReference eventRef = EventsUtils.getEventRef(FirebaseService.getFirestore(), eventId, isPrivate);
        return readActiveEvent(eventId, eventRef.get());
    }

    private static Optional<EventData> readActiveEvent(String eventId, ApiFuture<DocumentSnapshot> future) {
        DocumentSnapshot snapshot;
        try {
            snapshot = future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while retrieving active event: " + eventId, e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Failed to retrieve active event: " + eventId, e);
        }

        if (!snapshot.exists()) {
            return Optional.empty();
        }

        EventData eventData = snapshot.toObject(EventData.class);
        if (eventData == null) {
            throw new IllegalStateException("Failed to map active event: " + eventId);
        }
        eventData.setEventId(eventId);
        return Optional.of(eventData);
    }

    public static Optional<EventData> getEventById(String eventId, Optional<Transaction> transaction) {
        try {
            EventData eventData = findEventDocumentSnapshot(eventId, transaction).toObject(EventData.class);
            if (eventData == null) {
                logger.error("Failed to map returned event document snapshot to EventData type: {}", eventId);
                throw new Exception("Failed to map returned event document snapshot to EventData type: " + eventId);
            }
            eventData.setEventId(eventId);

            return Optional.of(eventData);
        } catch (Exception e) {
            logger.error("Error retrieving event by ID: {}", eventId, e);
            return Optional.empty();
        }
    }

    public static DocumentSnapshot getEventSnapshot(String eventId, Transaction transaction) throws Exception {
        return findEventDocumentSnapshot(eventId, Optional.of(transaction));
    }

    public static void updateEventByReference(DocumentReference ref, Map<String, Object> updates, Transaction transaction) {
        transaction.update(ref, updates);
    }

    private static DocumentSnapshot findEventDocumentSnapshot(String eventId, Optional<Transaction> transaction) throws Exception {
        Firestore db = FirebaseService.getFirestore();
        try {
            for (String path : FirebaseService.CollectionPaths.EVENT_PATHS) {
                DocumentReference docRef = db.document(path + "/" + eventId);
                DocumentSnapshot maybeDocSnapshot = transaction.isPresent() ? transaction.get().get(docRef).get() : docRef.get().get();
                if (maybeDocSnapshot.exists()) {
                    return maybeDocSnapshot;
                }
            }

            // If no document is found, log and throw an exception
            logger.error("No event document found for eventId in any subcollection: {}", eventId);
            throw new Exception("No event document found for eventId: " + eventId);
        } catch (Exception e) {
            logger.error("Error finding event document reference for ID: {}", eventId, e);
            throw new Exception("Could not find event document reference for ID: " + eventId, e);
        }
    }

    public static Optional<EventMetadata> getEventMetadataById(String eventId) {
        return getEventMetadataById(eventId, Optional.empty());
    }

    public static Optional<EventMetadata> getEventMetadataById(String eventId, Optional<Transaction> transaction) {
        Firestore db = FirebaseService.getFirestore();
        try {
            DocumentReference docRef = db.document(FirebaseService.CollectionPaths.EVENTS_METADATA + "/" + eventId);
            DocumentSnapshot maybeDocSnapshot = transaction.isPresent() ? transaction.get().get(docRef).get() : docRef.get().get();
            if (maybeDocSnapshot.exists()) {
                return Optional.of(maybeDocSnapshot.toObject(EventMetadata.class));
            }
            return Optional.empty();
        } catch (Exception e) {
            logger.error("Error retrieving event metadata by ID: {}", eventId, e);
            return Optional.empty();
        }
    }

    /**
     * Get all active public events for a specific organiser.
     *
     * @param organiserId the organiser's user ID
     * @return list of events for the organiser
     */
    public static List<EventData> getActivePublicEventsByOrganiser(String organiserId) {
        if (organiserId == null || organiserId.trim().isEmpty()) {
            throw new IllegalArgumentException("organiserId cannot be null or empty");
        }
        
        logger.info("Querying active public events for organiser: {}", organiserId);
        
        try {
            Firestore db = FirebaseService.getFirestore();
            
            Query query = db.collection(FirebaseService.CollectionPaths.EVENTS)
                    .document(FirebaseService.CollectionPaths.ACTIVE)
                    .collection(FirebaseService.CollectionPaths.PUBLIC)
                    .whereEqualTo("organiserId", organiserId);
            
            QuerySnapshot querySnapshot = query.get().get();
            List<EventData> events = new ArrayList<>();
            
            for (QueryDocumentSnapshot document : querySnapshot.getDocuments()) {
                EventData eventData = document.toObject(EventData.class);
                if (eventData == null) {
                    throw new IllegalStateException("Failed to map active public event: " + document.getId());
                }
                eventData.setEventId(document.getId());
                events.add(eventData);
            }
            
            logger.info("Found {} active public events for organiser {}", events.size(), organiserId);
            return events;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.error("Interrupted while fetching events for organiser: {}", organiserId, e);
            throw new IllegalStateException("Interrupted while fetching events for organiser: " + organiserId, e);
        } catch (ExecutionException e) {
            logger.error("Failed to fetch events for organiser: {}", organiserId, e);
            throw new IllegalStateException("Failed to fetch events for organiser: " + organiserId, e);
        }
    }

    /**
     * Gets the DocumentReference for an event by ID. Performs a read - must be called
     * before any writes in a transaction to satisfy Firestore's read-before-write rule.
     *
     * @param eventId The event ID
     * @param transaction The Firestore transaction (required)
     * @return The DocumentReference for the event
     * @throws Exception If the event is not found
     */
    public static DocumentReference getEventDocumentReferenceInTransaction(String eventId, Transaction transaction) throws Exception {
        return findEventDocumentReference(eventId, transaction);
    }

    /**
     * Updates a field in the event document using a pre-fetched reference. Use this after
     * getEventDocumentReferenceInTransaction to avoid read-after-write in transactions.
     *
     * @param eventRef The event document reference (from getEventDocumentReferenceInTransaction)
     * @param field The field name to update
     * @param value The new value
     * @param transaction The Firestore transaction (required)
     */
    public static void updateEventByReference(DocumentReference eventRef, String field, Object value, Transaction transaction) {
        transaction.update(eventRef, field, value);
    }

    /**
     * Updates a field in the event document by ID.
     * Finds the event across all possible paths and updates it within a transaction.
     *
     * @param eventId The event ID
     * @param field The field name to update
     * @param value The new value
     * @param transaction The Firestore transaction (required)
     * @throws Exception If the event is not found
     */
    public static void updateEventById(String eventId, String field, Object value, Transaction transaction) throws Exception {
        DocumentReference docRef = findEventDocumentReference(eventId, transaction);
        transaction.update(docRef, field, value);
    }

    /**
     * Updates the event metadata document by ID within a transaction.
     *
     * @param eventId The event ID
     * @param eventMetadata The updated event metadata object
     * @param transaction The Firestore transaction (required)
     * @throws Exception If the metadata document is not found
     */
    public static void updateEventMetadataById(String eventId, EventMetadata eventMetadata, Transaction transaction) throws Exception {
        Firestore db = FirebaseService.getFirestore();
        DocumentReference docRef = db.document(FirebaseService.CollectionPaths.EVENTS_METADATA + "/" + eventId);
        // Read first to ensure it exists (Firestore requires all reads before writes)
        DocumentSnapshot snapshot = transaction.get(docRef).get();
        if (!snapshot.exists()) {
            throw new Exception("Event metadata not found for eventId: " + eventId);
        }
        transaction.set(docRef, eventMetadata);
    }

    /**
     * Updates the event metadata document using a pre-fetched DocumentReference within a transaction.
     * This method should be used when the DocumentReference has already been read in the transaction
     * to avoid violating Firestore's read-before-write rule.
     *
     * @param docRef The document reference (must have been read earlier in the transaction)
     * @param eventMetadata The updated event metadata object
     * @param transaction The Firestore transaction (required)
     */
    public static void updateEventMetadataByReference(DocumentReference docRef, EventMetadata eventMetadata, Transaction transaction) throws Exception {
        transaction.set(docRef, eventMetadata);
    }

    /**
     * Gets the DocumentReference for event metadata by event ID.
     *
     * @param eventId The event ID
     * @return The DocumentReference for the event metadata
     */
    public static DocumentReference getEventMetadataDocumentReference(String eventId) {
        Firestore db = FirebaseService.getFirestore();
        return db.document(FirebaseService.CollectionPaths.EVENTS_METADATA + "/" + eventId);
    }

    /**
     * Returns true if the event has already been archived into DeletedEvents.
     * Used by webhook restock so Stripe can be acknowledged when there is nothing left to update.
     */
    public static boolean deletedEventExists(String eventId) throws Exception {
        return deletedEventExists(eventId, Optional.empty());
    }

    public static boolean deletedEventExists(String eventId, Optional<Transaction> transaction) throws Exception {
        Firestore db = FirebaseService.getFirestore();
        DocumentReference deletedEventRef = db.collection(FirebaseService.CollectionPaths.DELETED_EVENTS)
                .document(eventId);
        DocumentSnapshot snapshot = transaction.isPresent()
                ? transaction.get().get(deletedEventRef).get()
                : deletedEventRef.get().get();
        return snapshot.exists();
    }

    /**
     * @return the DeletedEvents copy, or empty while a live copy of the event also exists
     */
    public static Optional<DocumentSnapshot> getDeletedEvent(String eventId, Optional<Transaction> transaction)
            throws ExecutionException, InterruptedException {
        DocumentReference[] refs = eventRefs(List.of(eventId), true);
        ApiFuture<List<DocumentSnapshot>> snapshots = transaction.isPresent()
                ? transaction.get().getAll(refs)
                : FirebaseService.getFirestore().getAll(refs);
        List<DocumentSnapshot> copies = snapshots.get().stream().filter(DocumentSnapshot::exists).toList();
        boolean deleted = copies.size() == 1 && FirebaseService.CollectionPaths.DELETED_EVENTS
                .equals(copies.get(0).getReference().getParent().getId());
        return deleted ? Optional.of(copies.get(0)) : Optional.empty();
    }

    /**
     * Gets an event that an organiser may have deleted while a booking for it was still open.
     */
    public static Optional<EventData> getEventOrDeletedEventById(String eventId)
            throws ExecutionException, InterruptedException {
        Optional<EventData> deletedEvent = getDeletedEvent(eventId, Optional.empty())
                .map(snapshot -> snapshot.toObject(EventData.class));
        if (deletedEvent.isEmpty()) {
            return getEventById(eventId);
        }
        deletedEvent.get().setEventId(eventId);
        return deletedEvent;
    }

    private static DocumentReference findEventDocumentReference(String eventId, Transaction transaction) throws Exception {
        Firestore db = FirebaseService.getFirestore();
        for (String path : FirebaseService.CollectionPaths.EVENT_PATHS) {
            DocumentReference docRef = db.document(path + "/" + eventId);
            DocumentSnapshot snapshot = transaction.get(docRef).get();
            if (snapshot.exists()) {
                return docRef;
            }
        }
        throw new Exception("No event document found for eventId: " + eventId);
    }

    /**
     * The same ID can exist in both Events and DeletedEvents.
     *
     * @param startDate the live event's start, or null if no timestamp is available
     * @param hasEventCopy whether the event exists under Events, including InActive
     * @param hasDeletedCopy whether the event exists under DeletedEvents
     */
    public record StoredEvent(Timestamp startDate, boolean hasEventCopy, boolean hasDeletedCopy) {
    }

    public static List<DocumentSnapshot> readEventCopiesInTransaction(Collection<String> eventIds,
            boolean includeArchive, Transaction transaction) throws ExecutionException, InterruptedException {
        if (eventIds.isEmpty()) {
            return List.of();
        }
        DocumentReference[] refs = eventRefs(eventIds, includeArchive);
        ApiFuture<List<DocumentSnapshot>> snapshots = includeArchive
                ? transaction.getAll(refs)
                : transaction.getAll(refs, FieldMask.of("startDate"));
        return snapshots.get().stream()
                .filter(DocumentSnapshot::exists)
                .toList();
    }

    /**
     * Reads the four live paths and DeletedEvents of each event in one read of the transaction.
     *
     * @return by event ID; an event that is in none of the paths is left out
     */
    public static Map<String, StoredEvent> getStoredEventsInTransaction(Collection<String> eventIds,
            Transaction transaction) throws ExecutionException, InterruptedException {
        if (eventIds.isEmpty()) {
            return Map.of();
        }
        Map<String, StoredEvent> stored = new HashMap<>();
        readStoredEvents(eventRefs(eventIds, true), transaction, stored);
        return stored;
    }

    /**
     * Without custom links, only an archive entry can change a created session. A live copy
     * anywhere still prevents cancellation, even if the archive entry exists.
     */
    public static Map<String, StoredEvent> getArchivedEventsInTransaction(Collection<String> eventIds,
            Transaction transaction) throws ExecutionException, InterruptedException {
        if (eventIds.isEmpty()) {
            return Map.of();
        }
        Firestore db = FirebaseService.getFirestore();
        var archive = db.collection(FirebaseService.CollectionPaths.DELETED_EVENTS);
        Map<String, StoredEvent> stored = new HashMap<>();
        readStoredEvents(eventIds.stream().map(archive::document).toArray(DocumentReference[]::new), transaction, stored);
        if (!stored.isEmpty()) {
            readStoredEvents(eventRefs(stored.keySet(), false), transaction, stored);
        }
        return stored;
    }

    private static void readStoredEvents(DocumentReference[] refs, Transaction transaction,
            Map<String, StoredEvent> stored) throws ExecutionException, InterruptedException {
        for (DocumentSnapshot snapshot : transaction.getAll(refs, FieldMask.of("startDate")).get()) {
            if (!snapshot.exists()) {
                continue;
            }
            boolean deleted = snapshot.getReference().getParent().getId()
                    .equals(FirebaseService.CollectionPaths.DELETED_EVENTS);
            StoredEvent previous = stored.getOrDefault(snapshot.getId(), new StoredEvent(null, false, false));
            if (deleted) {
                stored.put(snapshot.getId(), new StoredEvent(previous.startDate(), previous.hasEventCopy(), true));
            } else if (!previous.hasEventCopy()) {
                Timestamp start = snapshot.get("startDate") instanceof Timestamp time ? time : null;
                stored.put(snapshot.getId(), new StoredEvent(start, true, previous.hasDeletedCopy()));
            }
        }
    }

    private static DocumentReference[] eventRefs(Collection<String> eventIds, boolean includeArchive) {
        Firestore db = FirebaseService.getFirestore();
        List<DocumentReference> refs = new ArrayList<>();
        for (String eventId : eventIds) {
            for (String path : FirebaseService.CollectionPaths.EVENT_PATHS) {
                refs.add(db.document(path + "/" + eventId));
            }
            if (includeArchive) {
                refs.add(db.collection(FirebaseService.CollectionPaths.DELETED_EVENTS).document(eventId));
            }
        }
        return refs.toArray(DocumentReference[]::new);
    }
}
