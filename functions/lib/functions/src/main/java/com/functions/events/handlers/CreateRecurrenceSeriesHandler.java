package com.functions.events.handlers;

import java.io.IOException;
import java.time.Clock;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectReader;
import com.functions.events.exceptions.RecurrenceTemplateConflictException;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.requests.CreateRecurrenceSeriesRequest;
import com.functions.events.models.responses.CreateRecurrenceSeriesResponse;
import com.functions.events.models.responses.UpdateRecurrenceTemplateResponse.Warning;
import com.functions.events.services.RecurrenceScheduleCronService;
import com.functions.events.services.RecurringEventsService;
import com.functions.global.exceptions.AuthorizationException;
import com.functions.global.models.AuthContext;
import com.functions.global.models.Handler;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.utils.JavaUtils;

public class CreateRecurrenceSeriesHandler
        implements Handler<CreateRecurrenceSeriesRequest, CreateRecurrenceSeriesResponse> {
    private static final Logger logger = LoggerFactory.getLogger(CreateRecurrenceSeriesHandler.class);
    private static final ObjectReader requestReader = JavaUtils.objectMapper
            .readerFor(CreateRecurrenceSeriesRequest.class).without(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
    private static final List<String> eventBooleanFields = List.of("isActive", "isPrivate", "paymentsActive",
            "stripeFeeToCustomer", "promotionalCodesEnabled", "paused", "hideVacancy", "waitlistEnabled",
            "bookingApprovalEnabled", "showAttendeesOnEventPage");

    @Override
    public CreateRecurrenceSeriesRequest parse(UnifiedRequest data) {
        JsonNode id = data.data().get("recurrenceTemplateId");
        if (id != null && !id.isNull() && !id.isTextual()) {
            throw new IllegalArgumentException("recurrenceTemplateId must be a string");
        }
        JsonNode createDaysBefore = data.data().get("createDaysBefore");
        if (createDaysBefore != null && !createDaysBefore.isNull() && !createDaysBefore.isIntegralNumber()) {
            throw new IllegalArgumentException("createDaysBefore must be an integer");
        }
        validateBooleanFields(data.data());
        try {
            return requestReader.readValue(data.data());
        } catch (IOException e) {
            throw new IllegalArgumentException("Failed to parse recurrence series request", e);
        }
    }

    static void validateBooleanFields(JsonNode data) {
        if (data.has("recurrenceEnabled") && !data.get("recurrenceEnabled").isBoolean()) {
            throw new IllegalArgumentException("recurrenceEnabled must be a boolean");
        }
        JsonNode eventData = data.path("eventData");
        for (String field : eventBooleanFields) {
            if (eventData.has(field) && !eventData.get(field).isBoolean()) {
                throw new IllegalArgumentException("eventData." + field + " must be a boolean");
            }
        }
    }

    @Override
    public CreateRecurrenceSeriesResponse handle(CreateRecurrenceSeriesRequest request, AuthContext authContext)
            throws Exception {
        if (request == null) {
            throw new IllegalArgumentException("A recurrence series request is required");
        }
        String uid = authContext.requireUid();
        String id = request.recurrenceTemplateId();
        Clock clock = clock();
        RecurrenceSchedule schedule;
        try {
            create(request, uid, clock);
        } catch (RecurrenceTemplateConflictException conflict) {
            // A timed-out create may already have committed. Only its owner can recover the response.
            try {
                schedule = readSchedule(id, uid);
            } catch (AuthorizationException | RecurrenceTemplateConflictException e) {
                throw conflict;
            }
            return new CreateRecurrenceSeriesResponse(id, schedule.getVersion(), schedule, null);
        }
        // The create is committed; the daily cron creates any date this call misses, unless the session ends first.
        Warning warning = null;
        try {
            publish(id, clock);
        } catch (Exception e) {
            logger.error("Publishing due dates failed after creating series {}", id, e);
            warning = Warning.PUBLICATION_INCOMPLETE;
        }
        schedule = readSchedule(id, uid);
        return new CreateRecurrenceSeriesResponse(id, schedule.getVersion(), schedule, warning);
    }

    protected Clock clock() {
        return Clock.systemUTC();
    }

    protected void create(CreateRecurrenceSeriesRequest request, String uid, Clock clock) throws Exception {
        RecurringEventsService.createRecurrenceSeries(request, uid, clock);
    }

    protected void publish(String recurrenceTemplateId, Clock clock) throws Exception {
        new RecurrenceScheduleCronService(clock, null).runSeries(recurrenceTemplateId);
    }

    protected RecurrenceSchedule readSchedule(String recurrenceTemplateId, String uid) throws Exception {
        return RecurringEventsService.readRecurrenceSeriesSchedule(recurrenceTemplateId, uid);
    }
}
