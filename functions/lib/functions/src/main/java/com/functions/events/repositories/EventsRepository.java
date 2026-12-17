package com.functions.events.repositories;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.events.models.EventData;
import com.functions.events.models.EventMetadata;
import com.functions.events.utils.EventsUtils;
import com.functions.firebase.services.FirebaseService;
import com.functions.firebase.services.FirebaseService.CollectionPaths;
import com.functions.utils.TimeUtils;
import com.google.api.core.ApiFuture;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.google.cloud.firestore.QueryDocumentSnapshot;
import com.google.cloud.firestore.QuerySnapshot;
import com.google.cloud.firestore.Transaction;

public class EventsRepository {
    private static final Logger logger = LoggerFactory.getLogger(EventsRepository.class);

    public record ReminderEvent(String id, String name, String location, Timestamp start, Timestamp end) {
    }

    public static List<ReminderEvent> getActiveEventsStartingOn(LocalDate date, ZoneId zone)
            throws ExecutionException, InterruptedException {
        Timestamp start = TimeUtils.convertZonedDateTimeToTimestamp(date.atStartOfDay(zone));
        Timestamp end = TimeUtils.convertZonedDateTimeToTimestamp(date.plusDays(1).atStartOfDay(zone));
        DocumentReference active = FirebaseService.getFirestore()
                .collection(CollectionPaths.EVENTS).document(CollectionPaths.ACTIVE);

        List<ReminderEvent> events = new ArrayList<>();
        for (String visibility : List.of(CollectionPaths.PUBLIC, CollectionPaths.PRIVATE)) {
            QuerySnapshot result = active.collection(visibility)
                    .whereGreaterThanOrEqualTo("startDate", start)
                    .whereLessThan("startDate", end)
                    .select("name", "location", "startDate", "endDate")
                    .get().get();

            for (QueryDocumentSnapshot doc : result.getDocuments()) {
                if (!(doc.get("startDate") instanceof Timestamp startDate)
                        || !(doc.get("endDate") instanceof Timestamp endDate)) {
                    logger.warn("Skipping event with invalid dates. eventId={}", doc.getId());
                    continue;
                }
                String name = doc.get("name") instanceof String value ? value : "";
                String location = doc.get("location") instanceof String value ? value : "";
                events.add(new ReminderEvent(doc.getId(), name, location, startDate, endDate));
            }
        }
        return events;
    }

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
}
