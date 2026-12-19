package com.functions.events.repositories;

import com.functions.events.models.RecurrenceTemplate;
import com.functions.firebase.services.FirebaseService;
import com.functions.utils.JavaUtils;
import com.google.cloud.firestore.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.functions.firebase.services.FirebaseService.CollectionPaths.*;

public class RecurrenceTemplateRepository {
    private static final Logger logger = LoggerFactory.getLogger(RecurrenceTemplateRepository.class);


    public static Optional<RecurrenceTemplate> getRecurrenceTemplate(String recurrenceTemplateId) {
        for (DocumentReference ref : getRecurrenceTemplateRefs(recurrenceTemplateId)) {
            try {
                DocumentSnapshot snapshot = ref.get().get();
                if (snapshot.exists()) {
                    return Optional.ofNullable(snapshot.toObject(RecurrenceTemplate.class));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while loading recurrence template "
                        + recurrenceTemplateId, e);
            } catch (ExecutionException e) {
                throw new IllegalStateException("Failed to load recurrence template "
                        + recurrenceTemplateId, e);
            }
        }
        return Optional.empty();
    }

    public static List<DocumentSnapshot> getRecurrenceTemplateSnapshots(String recurrenceTemplateId) {
        List<DocumentReference> refs = getRecurrenceTemplateRefs(recurrenceTemplateId);
        try {
            return FirebaseService.getFirestore().getAll(refs.toArray(DocumentReference[]::new)).get()
                    .stream().filter(DocumentSnapshot::exists).toList();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while loading recurrence template "
                    + recurrenceTemplateId, e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Failed to load recurrence template " + recurrenceTemplateId, e);
        }
    }

    public static Optional<DocumentSnapshot> getRecurrenceTemplateSnapshotInTransaction(
            String recurrenceTemplateId, Transaction transaction) throws Exception {
        for (DocumentReference ref : getRecurrenceTemplateRefs(recurrenceTemplateId)) {
            DocumentSnapshot snapshot = transaction.get(ref).get();
            if (snapshot.exists()) {
                return Optional.of(snapshot);
            }
        }
        return Optional.empty();
    }

    public static List<DocumentSnapshot> getRecurrenceTemplateSnapshots(String recurrenceTemplateId,
            Transaction transaction) throws Exception {
        List<DocumentSnapshot> snapshots = new ArrayList<>();
        for (DocumentReference ref : getRecurrenceTemplateRefs(recurrenceTemplateId)) {
            DocumentSnapshot snapshot = transaction.get(ref).get();
            if (snapshot.exists()) {
                snapshots.add(snapshot);
            }
        }
        return snapshots;
    }

    public static String createRecurrenceTemplate(boolean isActive, boolean isPrivate, RecurrenceTemplate recurrenceTemplate) throws ExecutionException, InterruptedException {
        DocumentReference recurrenceTemplateDocRef = getRecurrenceTemplateDocRef(isActive, isPrivate);
        recurrenceTemplateDocRef.create(recurrenceTemplate).get();
        return recurrenceTemplateDocRef.getId();
    }

    public static String createRecurrenceTemplate(String recurrenceTemplateId, boolean isActive, boolean isPrivate, RecurrenceTemplate recurrenceTemplate) throws ExecutionException, InterruptedException {
        DocumentReference recurrenceTemplateDocRef = getRecurrenceTemplateDocRef(recurrenceTemplateId, isActive, isPrivate);
        recurrenceTemplateDocRef.create(recurrenceTemplate).get();
        return recurrenceTemplateDocRef.getId();
    }

    public static String updateRecurrenceTemplate(String recurrenceTemplateId, RecurrenceTemplate recurrenceTemplate) throws ExecutionException, InterruptedException {
        return updateRecurrenceTemplate(recurrenceTemplateId, recurrenceTemplate, null);
    }

    public static String updateRecurrenceTemplate(String recurrenceTemplateId, RecurrenceTemplate recurrenceTemplate, Transaction transaction) throws ExecutionException, InterruptedException {
        boolean isActive = recurrenceTemplate.getEventData().getIsActive();
        boolean isPrivate = recurrenceTemplate.getEventData().getIsPrivate();
        DocumentReference recurrenceTemplateDocRef = getRecurrenceTemplateDocRef(recurrenceTemplateId, isActive, isPrivate);
        if (transaction == null) {
            recurrenceTemplateDocRef.set(recurrenceTemplate, SetOptions.merge()).get();
        } else {
            transaction.set(recurrenceTemplateDocRef, JavaUtils.toMap(recurrenceTemplate), SetOptions.merge());
        }
        return recurrenceTemplateDocRef.getId();
    }

    public static String deleteRecurrenceTemplate(String recurrenceTemplateId, boolean isActive, boolean isPrivate) throws ExecutionException, InterruptedException {
        return deleteRecurrenceTemplate(recurrenceTemplateId, isActive, isPrivate, null);
    }

    public static String deleteRecurrenceTemplate(String recurrenceTemplateId, boolean isActive, boolean isPrivate, Transaction transaction) throws ExecutionException, InterruptedException {
        DocumentReference recurrenceTemplateDocRef = getRecurrenceTemplateDocRef(recurrenceTemplateId, isActive, isPrivate);
        if (transaction == null) {
            recurrenceTemplateDocRef.delete().get();
        } else {
            transaction.delete(recurrenceTemplateDocRef);
        }
        return recurrenceTemplateDocRef.getId();
    }

    public static void moveRecurrenceTemplateToInactive(
            DocumentSnapshot source, RecurrenceTemplate recurrenceTemplate, Transaction transaction) {
        String recurrenceTemplateId = source.getId();
        boolean isPrivate = recurrenceTemplate.getEventData().getIsPrivate();
        DocumentReference destination = getRecurrenceTemplateDocRef(recurrenceTemplateId, false, isPrivate);
        transaction.set(destination, JavaUtils.toMap(recurrenceTemplate), SetOptions.merge());

        Map<String, Object> stored = source.getData();
        if (stored.containsKey("schedule")) {
            transaction.set(destination, Collections.singletonMap("schedule", stored.get("schedule")),
                    SetOptions.mergeFields("schedule"));
        }
        transaction.delete(getRecurrenceTemplateDocRef(recurrenceTemplateId, true, isPrivate));
    }

    public static String moveRecurrenceTemplateToActive(String recurrenceTemplateId, RecurrenceTemplate recurrenceTemplate) throws ExecutionException, InterruptedException {
        boolean isRecurrencePrivate = recurrenceTemplate.getEventData().getIsPrivate();

        // 1. Update the recurrence template back to active
        recurrenceTemplate.getEventData().setIsActive(true);
        // 2. Recreate the recurrence template in the active folder with the same ID
        createRecurrenceTemplate(recurrenceTemplateId, true, isRecurrencePrivate, recurrenceTemplate);
        // 3. Delete the old recurrence template in the inactive folder with the same ID
        deleteRecurrenceTemplate(recurrenceTemplateId, false, isRecurrencePrivate);

        return recurrenceTemplateId;
    }


    public static Map<String, RecurrenceTemplate> getAllActiveRecurrenceTemplates() {
        Firestore db = FirebaseService.getFirestore();

        final CollectionReference activePrivateRecurrenceTemplateRef = db.collection(RECURRING_EVENTS)
                .document(ACTIVE).collection(PRIVATE);
        final CollectionReference activePublicRecurrenceTemplateRef = db.collection(RECURRING_EVENTS)
                .document(ACTIVE).collection(PUBLIC);

        try {
            return Stream.concat(
                            activePrivateRecurrenceTemplateRef.get().get().getDocuments().stream(),
                            activePublicRecurrenceTemplateRef.get().get().getDocuments().stream()
                    ).map(snapshot -> Map.entry(snapshot.getId(), snapshot.toObject(RecurrenceTemplate.class)))
                    .collect(Collectors.toMap(
                            Map.Entry::getKey,
                            Map.Entry::getValue
                    ));
        } catch (InterruptedException | ExecutionException e) {
            //Noop
            logger.error("Unable to get all active recurrence templates", e);
        }
        return Map.of();
    }

    public static Set<String> getAllActiveRecurrenceTemplateIds() {
        Firestore db = FirebaseService.getFirestore();

        final CollectionReference activePrivateRecurrenceTemplateRef = db.collection(RECURRING_EVENTS)
                .document(ACTIVE).collection(PRIVATE);
        final CollectionReference activePublicRecurrenceTemplateRef = db.collection(RECURRING_EVENTS)
                .document(ACTIVE).collection(PUBLIC);

        try {
            Set<String> privateTemplateIds = new java.util.HashSet<>();
            for (DocumentReference docRef : activePrivateRecurrenceTemplateRef.listDocuments()) {
                privateTemplateIds.add(docRef.getId());
            }

            Set<String> publicTemplateIds = new java.util.HashSet<>();
            for (DocumentReference docRef : activePublicRecurrenceTemplateRef.listDocuments()) {
                publicTemplateIds.add(docRef.getId());
            }

            Set<String> allTemplateIds = new java.util.HashSet<>(privateTemplateIds);
            allTemplateIds.addAll(publicTemplateIds);

            return allTemplateIds;
        } catch (Exception e) {
            logger.error("Unable to get all active recurrence template IDs", e);
        }
        return Set.of();
    }

    private static DocumentReference getRecurrenceTemplateDocRef(boolean isActive, boolean isPrivate) {
        return getRecurrenceTemplateCollectionRef(isActive, isPrivate).document();
    }

    private static List<DocumentReference> getRecurrenceTemplateRefs(String recurrenceTemplateId) {
        return List.of(
                getRecurrenceTemplateDocRef(recurrenceTemplateId, true, true),
                getRecurrenceTemplateDocRef(recurrenceTemplateId, true, false),
                getRecurrenceTemplateDocRef(recurrenceTemplateId, false, true),
                getRecurrenceTemplateDocRef(recurrenceTemplateId, false, false));
    }

    static DocumentReference getRecurrenceTemplateDocRef(String recurrenceTemplateId, boolean isActive, boolean isPrivate) {
        return getRecurrenceTemplateCollectionRef(isActive, isPrivate).document(recurrenceTemplateId);
    }

    static CollectionReference getRecurrenceTemplateCollectionRef(boolean isActive, boolean isPrivate) {
        return FirebaseService.getFirestore().collection(RECURRING_EVENTS)
                .document(isActive ? ACTIVE : INACTIVE)
                .collection(isPrivate ? PRIVATE : PUBLIC);
    }


}
