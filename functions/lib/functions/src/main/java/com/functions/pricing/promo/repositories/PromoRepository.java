package com.functions.pricing.promo.repositories;

import static com.functions.firebase.services.FirebaseService.CollectionPaths.ACTIVE;
import static com.functions.firebase.services.FirebaseService.CollectionPaths.INACTIVE;
import static com.functions.firebase.services.FirebaseService.CollectionPaths.PROMOTIONS;
import static com.functions.firebase.services.FirebaseService.CollectionPaths.PUBLIC;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;

import javax.annotation.Nullable;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.firebase.services.FirebaseService;
import com.functions.pricing.promo.models.EarlyBirdPromo;
import com.functions.pricing.promo.models.GroupDealPromo;
import com.functions.pricing.promo.models.Promo;
import com.functions.pricing.promo.models.PromoRecord;
import com.functions.pricing.promo.models.PromoType;
import com.google.api.core.ApiFuture;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.QueryDocumentSnapshot;
import com.google.cloud.firestore.Transaction;

public class PromoRepository {
    private static final Logger logger = LoggerFactory.getLogger(PromoRepository.class);
    private static final List<Boolean> ACTIVE_STATES = List.of(true, false);

    public static Optional<PromoRecord> findById(String promoId) {
        for (boolean isActive : ACTIVE_STATES) {
            DocumentSnapshot snapshot = getSnapshot(getDocRef(promoId, isActive), null);
            if (snapshot.exists()) {
                Promo promo = toPromo(snapshot);
                if (promo != null) {
                    return Optional.of(new PromoRecord(promo, isActive));
                }
            }
        }
        return Optional.empty();
    }

    public static Optional<Promo> findActiveById(String promoId, @Nullable Transaction transaction) {
        DocumentSnapshot snapshot = getSnapshot(getDocRef(promoId, true), transaction);
        return snapshot.exists() ? Optional.ofNullable(toPromo(snapshot)) : Optional.empty();
    }

    public static List<PromoRecord> listByOrganiser(String organiserId) {
        List<PromoRecord> records = new ArrayList<>();
        for (boolean isActive : ACTIVE_STATES) {
            List<QueryDocumentSnapshot> docs = await(
                    getCollection(isActive).whereEqualTo("organiserId", organiserId).get(),
                    "list promos for organiser " + organiserId)
                    .getDocuments();
            for (QueryDocumentSnapshot doc : docs) {
                Promo promo = toPromo(doc);
                if (promo != null) {
                    records.add(new PromoRecord(promo, isActive));
                }
            }
        }
        return records;
    }

    public static PromoRecord create(Promo promo, boolean isActive) {
        DocumentReference docRef = getCollection(isActive).document();
        promo.setPromoId(docRef.getId());
        await(docRef.create(promo), "create promo " + promo.getPromoId());
        return new PromoRecord(promo, isActive);
    }

    public static PromoRecord update(PromoRecord existing, Promo updated, boolean targetActive) {
        String promoId = existing.promo().getPromoId();
        updated.setPromoId(promoId);
        DocumentReference currentRef = getDocRef(promoId, existing.isActive());
        DocumentReference targetRef = getDocRef(promoId, targetActive);

        if (existing.isActive() == targetActive) {
            await(currentRef.set(updated), "update promo " + promoId);
        } else {
            try {
                FirebaseService.createFirestoreTransaction(transaction -> {
                    transaction.set(targetRef, updated);
                    transaction.delete(currentRef);
                    return null;
                });
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while moving promo " + promoId, e);
            } catch (Exception e) {
                throw new IllegalStateException("Failed to move promo " + promoId, e);
            }
        }
        return new PromoRecord(updated, targetActive);
    }

    public static void delete(PromoRecord existing) {
        String promoId = existing.promo().getPromoId();
        await(getDocRef(promoId, existing.isActive()).delete(), "delete promo " + promoId);
    }

    private static CollectionReference getCollection(boolean isActive) {
        return FirebaseService.getFirestore()
                .collection(PROMOTIONS)
                .document(isActive ? ACTIVE : INACTIVE)
                .collection(PUBLIC);
    }

    private static DocumentReference getDocRef(String promoId, boolean isActive) {
        return getCollection(isActive).document(promoId);
    }

    private static DocumentSnapshot getSnapshot(DocumentReference ref, @Nullable Transaction transaction) {
        ApiFuture<DocumentSnapshot> future = transaction == null ? ref.get() : transaction.get(ref);
        return await(future, "read promo " + ref.getId());
    }

    private static <T> T await(ApiFuture<T> future, String action) {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while attempting to " + action, e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("Failed to " + action, e);
        }
    }

    private static Promo toPromo(DocumentSnapshot snapshot) {
        String rawType = snapshot.getString("type");
        if (rawType == null || rawType.isBlank()) {
            logger.warn("Skipping promo {} with missing type", snapshot.getId());
            return null;
        }
        PromoType type;
        try {
            type = PromoType.valueOf(rawType);
        } catch (IllegalArgumentException e) {
            logger.warn("Skipping promo {} with unknown type {}", snapshot.getId(), rawType);
            return null;
        }
        Class<? extends Promo> promoClass = switch (type) {
            case GROUP_DEAL -> GroupDealPromo.class;
            case EARLY_BIRD -> EarlyBirdPromo.class;
        };
        Promo promo = snapshot.toObject(promoClass);
        if (promo != null && (promo.getPromoId() == null || promo.getPromoId().isBlank())) {
            promo.setPromoId(snapshot.getId());
        }
        return promo;
    }
}
