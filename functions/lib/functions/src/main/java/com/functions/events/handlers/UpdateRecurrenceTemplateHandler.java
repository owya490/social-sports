package com.functions.events.handlers;

import java.io.IOException;
import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectReader;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.requests.UpdateRecurrenceTemplateRequest;
import com.functions.events.models.responses.UpdateRecurrenceTemplateResponse;
import com.functions.events.models.responses.UpdateRecurrenceTemplateResponse.Warning;
import com.functions.events.services.RecurrenceScheduleCronService;
import com.functions.events.services.RecurrenceScheduleCronService.SeriesResult;
import com.functions.events.services.RecurringEventsService;
import com.functions.global.models.AuthContext;
import com.functions.global.models.Handler;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.utils.JavaUtils;

public class UpdateRecurrenceTemplateHandler
        implements Handler<UpdateRecurrenceTemplateRequest, UpdateRecurrenceTemplateResponse> {
    private static final Logger logger = LoggerFactory.getLogger(UpdateRecurrenceTemplateHandler.class);
    private static final ObjectReader requestReader = JavaUtils.objectMapper
            .readerFor(UpdateRecurrenceTemplateRequest.class).without(DeserializationFeature.ACCEPT_FLOAT_AS_INT);

    @Override
    public UpdateRecurrenceTemplateRequest parse(UnifiedRequest data) {
        JsonNode version = data.data().get("version");
        if (version != null && !version.isNull() && !version.isIntegralNumber()) {
            throw new IllegalArgumentException("version must be an integer");
        }
        JsonNode createDaysBefore = data.data().get("createDaysBefore");
        if (createDaysBefore != null && !createDaysBefore.isNull() && !createDaysBefore.isIntegralNumber()) {
            throw new IllegalArgumentException("createDaysBefore must be an integer");
        }
        CreateRecurrenceSeriesHandler.validateBooleanFields(data.data());
        try {
            return requestReader.readValue(data.data());
        } catch (IOException e) {
            throw new IllegalArgumentException("Failed to parse recurrence series request", e);
        }
    }

    @Override
    public UpdateRecurrenceTemplateResponse handle(UpdateRecurrenceTemplateRequest request, AuthContext authContext)
            throws Exception {
        if (request == null || request.recurrenceTemplateId() == null || request.recurrenceTemplateId().isBlank()
                || request.recurrenceTemplateId().contains("/")) {
            throw new IllegalArgumentException("A valid recurrenceTemplateId is required");
        }
        String uid = authContext.requireUid();
        String id = request.recurrenceTemplateId();
        edit(request, uid, Clock.systemUTC());
        // The edit has committed. A session can end before the next cron run.
        Warning warning = null;
        try {
            if (publish(id).holdReason() != null) {
                warning = Warning.SERIES_HELD;
            }
        } catch (Exception e) {
            logger.error("Publishing due dates failed after editing series {}", id, e);
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
                return new UpdateRecurrenceTemplateResponse(id, null, null, Warning.PUBLICATION_INCOMPLETE);
            }
            warning = Warning.PUBLICATION_INCOMPLETE;
        }
        try {
            RecurrenceSchedule schedule = readSchedule(id, uid);
            return new UpdateRecurrenceTemplateResponse(id, schedule.getVersion(), schedule, warning);
        } catch (Exception e) {
            // Publication can advance the version. Never return the edit's version as current.
            logger.error("Could not reload saved series {}", id, e);
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return new UpdateRecurrenceTemplateResponse(id, null, null,
                    warning == null ? Warning.REFRESH_REQUIRED : warning);
        }
    }

    protected void edit(UpdateRecurrenceTemplateRequest request, String uid, Clock clock) throws Exception {
        RecurringEventsService.updateRecurrenceSeries(request, uid, clock);
    }

    protected SeriesResult publish(String recurrenceTemplateId) throws Exception {
        return new RecurrenceScheduleCronService(Clock.systemUTC(), RecurrenceScheduleCronService.configuredCutoverDate())
                .runSeries(recurrenceTemplateId);
    }

    protected RecurrenceSchedule readSchedule(String recurrenceTemplateId, String uid) throws Exception {
        return RecurringEventsService.readRecurrenceSeriesSchedule(recurrenceTemplateId, uid);
    }
}
