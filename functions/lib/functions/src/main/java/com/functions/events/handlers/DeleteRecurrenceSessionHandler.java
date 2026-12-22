package com.functions.events.handlers;

import java.time.Clock;

import com.fasterxml.jackson.databind.JsonNode;
import com.functions.events.models.requests.GetEventByIdRequest;
import com.functions.events.models.responses.DeleteRecurrenceSessionResponse;
import com.functions.events.services.RecurringEventsService;
import com.functions.global.models.AuthContext;
import com.functions.global.models.Handler;
import com.functions.global.models.requests.UnifiedRequest;

public class DeleteRecurrenceSessionHandler implements Handler<GetEventByIdRequest, DeleteRecurrenceSessionResponse> {
    @Override
    public GetEventByIdRequest parse(UnifiedRequest data) {
        JsonNode eventId = data.data().get("eventId");
        if (eventId == null || !eventId.isTextual()) {
            throw new IllegalArgumentException("eventId must be a string");
        }
        return new GetEventByIdRequest(eventId.textValue());
    }

    @Override
    public DeleteRecurrenceSessionResponse handle(GetEventByIdRequest request, AuthContext authContext)
            throws Exception {
        if (request == null || request.eventId() == null || request.eventId().isBlank()
                || request.eventId().contains("/")) {
            throw new IllegalArgumentException("A valid eventId is required");
        }
        return RecurringEventsService.deleteRecurrenceSession(request.eventId(), authContext.requireUid(), Clock.systemUTC());
    }
}
