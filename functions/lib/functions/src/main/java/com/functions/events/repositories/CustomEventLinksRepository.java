package com.functions.events.repositories;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.functions.events.models.CustomEventLink;
import com.functions.firebase.services.FirebaseService;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.FieldValue;
import com.google.cloud.firestore.Query;
import com.google.cloud.firestore.Transaction;

public class CustomEventLinksRepository {
  private static final String EVENT_REFERENCE = "eventReference";

  private static CollectionReference eventLinks(String userId) {
    return FirebaseService.getFirestore().collection("CustomLinks").document("Events").collection(userId);
  }

  public static DocumentSnapshot getCustomEventLink(String userId, String slug, Transaction transaction)
      throws Exception {
    return transaction.get(eventLinks(userId).document(slug)).get();
  }

  public static List<DocumentSnapshot> getEventLinkDocumentsById(String userId, String id, Transaction transaction)
      throws Exception {
    Query query = eventLinks(userId).whereEqualTo("id", id);
    return new ArrayList<>(transaction.get(query).get().getDocuments());
  }

  public static List<DocumentSnapshot> getEventLinkDocumentsPointedToRecurrence(
      String userId, String recurrenceTemplateId, Transaction transaction) throws Exception {
    Query query = eventLinks(userId)
        .whereEqualTo("type", CustomEventLink.Type.RECURRING_EVENT.getType())
        .whereEqualTo("referenceId", recurrenceTemplateId);
    return new ArrayList<>(transaction.get(query).get().getDocuments());
  }

  public static void saveCustomEventLink(DocumentReference documentReference,
      CustomEventLink customEventLink, Transaction transaction) {
    transaction.set(documentReference, customEventLink);
  }

  public static void deleteCustomEventLink(DocumentReference documentReference, Transaction transaction) {
    transaction.delete(documentReference);
  }

  /**
   * Points each link to {@code target}, or clears its target when it is empty. Writes only the links
   * whose target changes.
   *
   * @return the document IDs of the links that changed
   */
  public static List<String> pointLinks(List<DocumentSnapshot> links, Optional<String> target,
      Transaction transaction) {
    String eventReference = target.orElse(null);
    return links.stream()
        .filter(link -> !Objects.equals(link.getString(EVENT_REFERENCE), eventReference))
        .map(link -> {
          transaction.update(link.getReference(), EVENT_REFERENCE, eventReference);
          return link.getId();
        })
        .toList();
  }

  public static void clearRecurrenceTemplateReference(List<DocumentSnapshot> eventLinkDocuments,
      Transaction transaction) {
    Map<String, Object> clearedReference = Map.of(
        "referenceId", FieldValue.delete(),
        "referenceName", FieldValue.delete());
    for (DocumentSnapshot eventLinkDocument : eventLinkDocuments) {
      transaction.update(eventLinkDocument.getReference(), clearedReference);
    }
  }
}
