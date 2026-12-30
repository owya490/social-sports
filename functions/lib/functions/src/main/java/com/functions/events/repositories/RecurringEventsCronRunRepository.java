package com.functions.events.repositories;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import com.functions.firebase.services.FirebaseService;
import com.functions.firebase.services.FirebaseService.CollectionPaths;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.SetOptions;

/** The record that shows whether the nightly recurringEventsCron run finished. Dates are Sydney dates. */
public class RecurringEventsCronRunRepository {
    private static final String DOCUMENT = "recurringEventsCron";
    private static final String LAST_COMPLETED_DATE = "lastCompletedDate";
    private static final String ALERTED_DATE = "alertedDate";
    private static final String ALERT_OWNER = "alertOwner";

    public static void recordCompleted(LocalDate date) throws Exception {
        DocumentReference ref = document();
        FirebaseService.createFirestoreTransaction(transaction -> {
            String last = transaction.get(ref).get().getString(LAST_COMPLETED_DATE);
            // A run that started before midnight can finish after the run of the next day.
            if (last == null || LocalDate.parse(last).isBefore(date)) {
                transaction.set(ref, Map.of(LAST_COMPLETED_DATE, date.toString()), SetOptions.merge());
            }
            return null;
        });
    }

    /**
     * @return true for only one caller per day, when no run is recorded for today
     */
    public static boolean claimMissedRunAlert(LocalDate today) throws Exception {
        DocumentReference ref = document();
        // Made outside the transaction. If a commit succeeds and its reply is lost, the retry knows its own claim.
        String owner = UUID.randomUUID().toString();
        return FirebaseService.createFirestoreTransaction(transaction -> {
            DocumentSnapshot state = transaction.get(ref).get();
            if (!state.exists()) {
                // Nothing shows when the last run was, so the watch starts with the next night.
                transaction.set(ref, Map.of(LAST_COMPLETED_DATE, today.toString()));
                return false;
            }
            String last = state.getString(LAST_COMPLETED_DATE);
            if (last != null && !LocalDate.parse(last).isBefore(today)) {
                return false;
            }
            if (today.toString().equals(state.getString(ALERTED_DATE))) {
                return owner.equals(state.getString(ALERT_OWNER));
            }
            transaction.set(ref, Map.of(ALERTED_DATE, today.toString(), ALERT_OWNER, owner), SetOptions.merge());
            return true;
        });
    }

    private static DocumentReference document() {
        return FirebaseService.getFirestore().collection(CollectionPaths.CRON_RUNS).document(DOCUMENT);
    }
}
