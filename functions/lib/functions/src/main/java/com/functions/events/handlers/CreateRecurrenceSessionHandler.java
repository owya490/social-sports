package com.functions.events.handlers;

import java.io.IOException;
import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.requests.CreateRecurrenceSessionRequest;
import com.functions.events.models.responses.CreateRecurrenceSessionResponse;
import com.functions.events.services.RecurrenceScheduleCronService;
import com.functions.events.services.RecurringEventsService;
import com.functions.global.models.AuthContext;
import com.functions.global.models.Handler;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.utils.JavaUtils;

public class CreateRecurrenceSessionHandler
        implements Handler<CreateRecurrenceSessionRequest, CreateRecurrenceSessionResponse> {
    private static final Logger logger = LoggerFactory.getLogger(CreateRecurrenceSessionHandler.class);

    @Override
    public CreateRecurrenceSessionRequest parse(UnifiedRequest data) {
        JsonNode version = data.data().get("version");
        if (version == null || !version.isIntegralNumber()) {
            throw new IllegalArgumentException("version must be an integer");
        }
        try {
            return JavaUtils.objectMapper.treeToValue(data.data(), CreateRecurrenceSessionRequest.class);
        } catch (IOException e) {
            throw new IllegalArgumentException("Failed to parse recurrence session request", e);
        }
    }

    @Override
    public CreateRecurrenceSessionResponse handle(CreateRecurrenceSessionRequest request, AuthContext authContext)
            throws Exception {
        if (request == null || request.recurrenceTemplateId() == null || request.recurrenceTemplateId().isBlank()
                || request.recurrenceTemplateId().contains("/")) {
            throw new IllegalArgumentException("A valid recurrenceTemplateId is required");
        }
        if (request.date() == null || !request.date().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            throw new IllegalArgumentException("date must use YYYY-MM-DD");
        }
        String uid = authContext.requireUid();
        String id = request.recurrenceTemplateId();
        String eventId = create(request, uid);
        try {
            RecurrenceSchedule schedule = readSchedule(id, uid);
            return new CreateRecurrenceSessionResponse(id, eventId, schedule.getVersion(), schedule);
        } catch (Exception e) {
            // The session exists, so the request must not report a failure.
            logger.error("Could not reload series {} after creating event {}", id, eventId, e);
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return new CreateRecurrenceSessionResponse(id, eventId, null, null);
        }
    }

    protected String create(CreateRecurrenceSessionRequest request, String uid) throws Exception {
        return new RecurrenceScheduleCronService(Clock.systemUTC(), null)
                .createSessionNow(request.recurrenceTemplateId(), request.date(), request.version(), uid);
    }

    protected RecurrenceSchedule readSchedule(String recurrenceTemplateId, String uid) throws Exception {
        return RecurringEventsService.readRecurrenceSeriesSchedule(recurrenceTemplateId, uid);
    }
}
