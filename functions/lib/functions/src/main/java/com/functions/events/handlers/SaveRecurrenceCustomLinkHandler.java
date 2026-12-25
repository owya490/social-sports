package com.functions.events.handlers;

import java.time.Clock;
import java.util.List;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.functions.events.exceptions.RecurrenceTemplateConflictException;
import com.functions.events.exceptions.RecurrenceTemplateNotFoundException;
import com.functions.events.models.CustomEventLink;
import com.functions.events.models.NewEventData;
import com.functions.events.repositories.CustomEventLinksRepository;
import com.functions.events.repositories.RecurrenceSeriesRepository;
import com.functions.events.repositories.RecurrenceSeriesRepository.SeriesCopy;
import com.functions.events.services.RecurrenceScheduleConversion;
import com.functions.events.services.RecurrenceScheduleCronService;
import com.functions.firebase.services.FirebaseService;
import com.functions.global.models.AuthContext;
import com.functions.global.models.Handler;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.global.services.EventAuthorizationService;
import com.functions.utils.JavaUtils;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;

public class SaveRecurrenceCustomLinkHandler implements Handler<CustomEventLink, CustomEventLink> {

    protected Clock clock() {
        return Clock.systemUTC();
    }

    @Override
    public CustomEventLink parse(UnifiedRequest data) {
        try {
            return JavaUtils.objectMapper.treeToValue(data.data(), CustomEventLink.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to parse recurring custom link", e);
        }
    }

    @Override
    public CustomEventLink handle(CustomEventLink request, AuthContext authContext) throws Exception {
        String uid = authContext.requireUid();
        if (request == null || !CustomEventLink.Type.RECURRING_EVENT.getType().equals(request.getType())) {
            throw new IllegalArgumentException("Link type must be recurring");
        }
        String seriesId = request.getReferenceId();
        if (seriesId == null || seriesId.isBlank() || seriesId.contains("/")) {
            throw new IllegalArgumentException("A valid referenceId is required");
        }
        String slug = request.getCustomEventLink();
        if (slug == null || slug.length() < 3 || slug.length() > 30 || !slug.matches("[a-z0-9]+(?:-[a-z0-9]+)*")) {
            throw new IllegalArgumentException("A valid custom link slug is required");
        }
        String id = request.getId();
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("A link ID is required");
        }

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

            DocumentReference linkRef = FirebaseService.getFirestore().collection("CustomLinks").document("Events")
                    .collection(uid).document(slug);
            DocumentSnapshot existingLink = transaction.get(linkRef).get();
            if (existingLink.exists() && !id.equals(existingLink.get("id"))) {
                throw new IllegalArgumentException("This link name is already used");
            }
            var sameLink = transaction.get(linkRef.getParent().whereEqualTo("id", id)).get().getDocuments();
            String target = RecurrenceScheduleCronService.resolveLinkTarget(copy.schedule(), clock(), transaction)
                    .orElse(null);
            CustomEventLink savedLink = new CustomEventLink(slug, request.getCustomEventLinkName(), id,
                    target, seriesId, request.getReferenceName(), request.getType());
            for (DocumentSnapshot previousLink : sameLink) {
                if (!previousLink.getReference().equals(linkRef)) {
                    transaction.delete(previousLink.getReference());
                }
            }
            CustomEventLinksRepository.saveCustomEventLink(linkRef, savedLink, transaction);
            return savedLink;
        });
    }
}
