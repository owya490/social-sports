package com.functions.events.handlers;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.functions.events.exceptions.RecurrenceTemplateConflictException;
import com.functions.events.exceptions.RecurrenceTemplateNotFoundException;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.models.requests.UpdateRecurrenceTemplateRequest;
import com.functions.events.models.responses.UpdateRecurrenceTemplateResponse;
import com.functions.events.repositories.RecurrenceTemplateRepository;
import com.functions.events.services.RecurringEventsService;
import com.functions.global.exceptions.AuthorizationException;
import com.functions.global.models.AuthContext;
import com.functions.global.models.Handler;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.global.services.EventAuthorizationService;
import com.functions.utils.JavaUtils;
import com.google.cloud.firestore.DocumentSnapshot;

public class UpdateRecurrenceTemplateHandler
        implements Handler<UpdateRecurrenceTemplateRequest, UpdateRecurrenceTemplateResponse> {

    @Override
    public UpdateRecurrenceTemplateRequest parse(UnifiedRequest data) {
        try {
            return JavaUtils.objectMapper.treeToValue(data.data(), UpdateRecurrenceTemplateRequest.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to parse recurrence template request", e);
        }
    }

    @Override
    public UpdateRecurrenceTemplateResponse handle(UpdateRecurrenceTemplateRequest request, AuthContext authContext) {
        if (request == null || request.recurrenceTemplateId() == null || request.recurrenceTemplateId().isBlank()) {
            throw new IllegalArgumentException("recurrenceTemplateId is required");
        }
        if (request.eventData() == null && request.recurrenceData() == null) {
            throw new IllegalArgumentException("eventData or recurrenceData is required");
        }

        List<DocumentSnapshot> snapshots = find(request.recurrenceTemplateId());
        if (snapshots.isEmpty()) {
            throw new RecurrenceTemplateNotFoundException(request.recurrenceTemplateId());
        }
        DocumentSnapshot existingSnapshot = snapshots.get(0);
        String organiserId = existingSnapshot.getString("eventData.organiserId");
        EventAuthorizationService.requireMatchingUser(authContext.requireUid(), organiserId,
                "You are not allowed to update this recurrence template");
        if (request.eventData() != null
                && !Objects.equals(organiserId, request.eventData().getOrganiserId())) {
            throw new AuthorizationException("A recurrence template cannot be transferred to another organiser");
        }

        // A save can write to a different partition from the copy used for authorisation.
        if (snapshots.stream().anyMatch(snapshot -> snapshot.getData().containsKey("schedule"))) {
            throw new RecurrenceTemplateConflictException(request.recurrenceTemplateId());
        }

        String recurrenceTemplateId = update(request, existingSnapshot.toObject(RecurrenceTemplate.class))
                .orElseThrow(() -> new RuntimeException("Failed to update recurrence template"));
        return new UpdateRecurrenceTemplateResponse(recurrenceTemplateId);
    }

    protected List<DocumentSnapshot> find(String recurrenceTemplateId) {
        return RecurrenceTemplateRepository.getRecurrenceTemplateSnapshots(recurrenceTemplateId);
    }

    protected Optional<String> update(UpdateRecurrenceTemplateRequest request, RecurrenceTemplate existingTemplate) {
        return RecurringEventsService.updateRecurrenceTemplate(request.recurrenceTemplateId(), existingTemplate,
                request.eventData(), request.recurrenceData());
    }
}
