package com.functions.events.services;

import java.time.Clock;
import java.util.List;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.functions.events.exceptions.RecurrenceTemplateConflictException;
import com.functions.events.exceptions.RecurrenceTemplateNotFoundException;
import com.functions.events.models.CustomEventLink;
import com.functions.events.models.NewEventData;
import com.functions.events.repositories.CustomEventLinksRepository;
import com.functions.events.repositories.EventsRepository;
import com.functions.events.repositories.RecurrenceSeriesRepository;
import com.functions.events.repositories.RecurrenceSeriesRepository.SeriesCopy;
import com.functions.firebase.services.FirebaseService;
import com.functions.global.services.EventAuthorizationService;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Transaction;

public class CustomEventLinksService {
  private static final Logger logger = LoggerFactory.getLogger(CustomEventLinksService.class);

  public static CustomEventLink saveRecurrenceCustomLink(CustomEventLink request, String uid, Clock clock)
      throws Exception {
    String seriesId = request.getReferenceId();
    String slug = request.getCustomEventLink();
    String id = request.getId();
    return FirebaseService.createFirestoreTransaction(transaction -> {
      List<SeriesCopy> copies = RecurrenceSeriesRepository.readAllCopies(seriesId, transaction);
      if (copies.size() != 1) {
        throw new RecurrenceTemplateNotFoundException(seriesId);
      }
      SeriesCopy copy = copies.get(0);
      NewEventData eventData = copy.template().getEventData();
      EventAuthorizationService.requireMatchingUser(uid, eventData == null ? null : eventData.getOrganiserId(),
          "You are not allowed to save a custom link for this series");
      if (copy.schedule() == null
          || RecurrenceScheduleConversion.oldFieldsChanged(copy.template(), copy.schedule()).isPresent()) {
        throw new RecurrenceTemplateConflictException(seriesId);
      }

      DocumentSnapshot existingLink = CustomEventLinksRepository.getCustomEventLink(uid, slug, transaction);
      if (existingLink.exists() && !id.equals(existingLink.get("id"))) {
        throw new IllegalArgumentException("This link name is already used");
      }
      var linksWithSameId = CustomEventLinksRepository.getEventLinkDocumentsById(uid, id, transaction);
      var storedEvents = EventsRepository.getStoredEventsInTransaction(
          RecurrenceCustomLinkResolver.createdEventIds(copy.schedule()), transaction);
      var sessions = RecurrenceCustomLinkResolver.linkSessions(copy.schedule(), storedEvents, null, null);
      String target = RecurrenceCustomLinkResolver.resolveTarget(sessions, clock.instant()).orElse(null);
      CustomEventLink savedLink = new CustomEventLink(slug, request.getCustomEventLinkName(), id,
          target, seriesId, request.getReferenceName(), request.getType());
      for (DocumentSnapshot previousLink : linksWithSameId) {
        if (!previousLink.getReference().equals(existingLink.getReference())) {
          CustomEventLinksRepository.deleteCustomEventLink(previousLink.getReference(), transaction);
        }
      }
      CustomEventLinksRepository.saveCustomEventLink(existingLink.getReference(), savedLink, transaction);
      return savedLink;
    });
  }

  public static List<DocumentSnapshot> getEventLinkDocumentsPointedToRecurrence(String userId,
      String recurrenceTemplateId, Transaction transaction) throws Exception {
    return CustomEventLinksRepository.getEventLinkDocumentsPointedToRecurrence(
        userId, recurrenceTemplateId, transaction);
  }

  public static List<String> updateEventLinks(List<DocumentSnapshot> eventLinkDocuments,
      String eventId, Transaction transaction) {
    List<String> updatedEventLinks = eventLinkDocuments.stream().map(eventLinkDocument -> {
      CustomEventLink eventLink = eventLinkDocument.toObject(CustomEventLink.class);
      CustomEventLink updatedEventLink = new CustomEventLink(
          eventLink.getCustomEventLink(),
          eventLink.getCustomEventLinkName(),
          eventLink.getId(),
          eventId,
          eventLink.getReferenceId(),
          eventLink.getReferenceName(),
          eventLink.getType());
      CustomEventLinksRepository.saveCustomEventLink(
          eventLinkDocument.getReference(), updatedEventLink, transaction);
      return updatedEventLink.getCustomEventLink();
    }).collect(Collectors.toList());
    logger.info("Updated {} event links: {}", updatedEventLinks.size(), updatedEventLinks);
    return updatedEventLinks;
  }

  public static void clearRecurrenceTemplateReference(List<DocumentSnapshot> eventLinkDocuments,
      Transaction transaction) {
    CustomEventLinksRepository.clearRecurrenceTemplateReference(eventLinkDocuments, transaction);
    logger.info("Cleared recurrence template reference on {} event links", eventLinkDocuments.size());
  }
}
