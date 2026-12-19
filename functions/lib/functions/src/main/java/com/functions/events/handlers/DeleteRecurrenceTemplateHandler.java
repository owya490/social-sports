package com.functions.events.handlers;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.functions.events.models.requests.DeleteRecurrenceTemplateRequest;
import com.functions.events.models.responses.DeleteRecurrenceTemplateResponse;
import com.functions.events.services.RecurringEventsService;
import com.functions.global.models.AuthContext;
import com.functions.global.models.Handler;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.utils.JavaUtils;

public class DeleteRecurrenceTemplateHandler
        implements Handler<DeleteRecurrenceTemplateRequest, DeleteRecurrenceTemplateResponse> {

    @Override
    public DeleteRecurrenceTemplateRequest parse(UnifiedRequest data) {
        try {
            return JavaUtils.objectMapper.treeToValue(data.data(), DeleteRecurrenceTemplateRequest.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to parse recurrence template request", e);
        }
    }

    @Override
    public DeleteRecurrenceTemplateResponse handle(DeleteRecurrenceTemplateRequest request, AuthContext authContext)
            throws Exception {
        if (request == null || request.recurrenceTemplateId() == null || request.recurrenceTemplateId().isBlank()
                || request.recurrenceTemplateId().contains("/")) {
            throw new IllegalArgumentException("recurrenceTemplateId is required");
        }

        delete(request.recurrenceTemplateId(), authContext.requireUid());
        return new DeleteRecurrenceTemplateResponse(request.recurrenceTemplateId());
    }

    protected void delete(String recurrenceTemplateId, String organiserId) throws Exception {
        RecurringEventsService.deleteRecurrenceTemplate(recurrenceTemplateId, organiserId);
    }
}
