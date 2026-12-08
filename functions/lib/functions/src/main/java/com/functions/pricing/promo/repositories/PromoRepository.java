package com.functions.pricing.promo.repositories;

import static com.functions.firebase.services.FirebaseService.CollectionPaths.ACTIVE;
import static com.functions.firebase.services.FirebaseService.CollectionPaths.INACTIVE;
import static com.functions.firebase.services.FirebaseService.CollectionPaths.PRIVATE;
import static com.functions.firebase.services.FirebaseService.CollectionPaths.PROMOTIONS;
import static com.functions.firebase.services.FirebaseService.CollectionPaths.PUBLIC;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;

import javax.annotation.Nullable;

import com.functions.firebase.services.FirebaseService;
import com.functions.pricing.promo.models.Promo;
import com.functions.pricing.promo.models.PromoRecord;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.QueryDocumentSnapshot;
import com.google.cloud.firestore.Transaction;

public class PromoRepository {
    private static final List<Boolean> BOOL_STATES = List.of(true, false);

    public static Optional<PromoRecord> findById(String promoId) {
        for (boolean isActive : BOOL_STATES) {
            for (boolean isPrivate : BOOL_STATES) {
                DocumentSnapshot snapshot = getSnapshot(getDocRef(promoId, isActive, isPrivate), null);
                if (snapshot.exists()) {
                    Promo promo = toPromo(snapshot);
                    if (promo != null) {
                        return Optional.of(new PromoRecord(promo, isActive, isPrivate));
                    }
                }
            }
        }
        return Optional.empty();
    }

    public static Optional<Promo> findActiveById(String promoId, @Nullable Transaction transaction) {
        for (boolean isPrivate : List.of(false, true)) {
            DocumentSnapshot snapshot = getSnapshot(getDocRef(promoId, true, isPrivate), transaction);
            if (snapshot.exists()) {
                return Optional.ofNullable(toPromo(snapshot));
            }
        }
        return Optional.empty();
    }

    public static List<PromoRecord> listByOrganiser(String organiserId) {
        List<PromoRecord> records = new ArrayList<>();
        for (boolean isActive : BOOL_STATES) {
            for (boolean isPrivate : BOOL_STATES) {
                try {
                    List<QueryDocumentSnapshot> docs = getCollection(isActive, isPrivate)
                            .whereEqualTo("organiserId", organiserId)
                            .get()
                            .get()
                            .getDocuments();
                    for (QueryDocumentSnapshot doc : docs) {
                        Promo promo = toPromo(doc);
                        if (promo != null) {
                            records.add(new PromoRecord(promo, isActive, isPrivate));
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Interrupted while listing promos", e);
                } catch (ExecutionException e) {
                    throw new IllegalStateException("Failed to list promos", e);
                }
            }
        }
        return records;
    }

    public static PromoRecord create(Promo promo, boolean isActive, boolean isPrivate)
            throws ExecutionException, InterruptedException {
        DocumentReference docRef = getCollection(isActive, isPrivate).document();
        promo.setPromoId(docRef.getId());
        docRef.create(promo).get();
        return new PromoRecord(promo, isActive, isPrivate);
    }

    public static PromoRecord update(PromoRecord existing, Promo updated, boolean targetActive, boolean targetPrivate)
            throws Exception {
        String promoId = existing.promo().getPromoId();
        updated.setPromoId(promoId);
        DocumentReference currentRef = getDocRef(promoId, existing.isActive(), existing.isPrivate());
        DocumentReference targetRef = getDocRef(promoId, targetActive, targetPrivate);

        if (existing.isActive() == targetActive && existing.isPrivate() == targetPrivate) {
            currentRef.set(updated).get();
        } else {
            FirebaseService.createFirestoreTransaction(transaction -> {
                transaction.set(targetRef, updated);
                transaction.delete(currentRef);
                return null;
            });
        }
        return new PromoRecord(updated, targetActive, targetPrivate);
    }

    public static void delete(PromoRecord existing) throws ExecutionException, InterruptedException {
        getDocRef(existing.promo().getPromoId(), existing.isActive(), existing.isPrivate()).delete().get();
    }

    private static CollectionReference getCollection(boolean isActive, boolean isPrivate) {
        return FirebaseService.getFirestore()
                .collection(PROMOTIONS)
                .document(isActive ? ACTIVE : INACTIVE)
                .collection(isPrivate ? PRIVATE : PUBLIC);
    }

    private static DocumentReference getDocRef(String promoId, boolean isActive, boolean isPrivate) {
        return getCollection(isActive, isPrivate).document(promoId);
    }

    private static DocumentSnapshot getSnapshot(DocumentReference ref, @Nullable Transaction transaction) {
        try {
            return transaction == null ? ref.get().get() : transaction.get(ref).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while reading promo " + ref.getId(), e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Failed to read promo " + ref.getId(), e);
        }
    }

    private static Promo toPromo(DocumentSnapshot snapshot) {
        Promo promo = snapshot.toObject(Promo.class);
        if (promo != null && (promo.getPromoId() == null || promo.getPromoId().isBlank())) {
            promo.setPromoId(snapshot.getId());
        }
        return promo;
    }
}
