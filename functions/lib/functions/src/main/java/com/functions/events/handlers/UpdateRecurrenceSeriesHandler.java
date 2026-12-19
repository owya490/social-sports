package com.functions.events.handlers;

import java.time.Clock;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.requests.UpdateRecurrenceSeriesRequest;
import com.functions.events.models.responses.UpdateRecurrenceSeriesResponse;
import com.functions.events.services.RecurringEventsService;
import com.functions.global.models.AuthContext;
import com.functions.global.models.Handler;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.utils.JavaUtils;

public class UpdateRecurrenceSeriesHandler
        implements Handler<UpdateRecurrenceSeriesRequest, UpdateRecurrenceSeriesResponse> {

    @Override
    public UpdateRecurrenceSeriesRequest parse(UnifiedRequest data) {
        JsonNode version = data.data().get("version");
        if (version != null && !version.isNull() && !version.isIntegralNumber()) {
            throw new IllegalArgumentException("version must be an integer");
        }
        JsonNode createDaysBefore = data.data().get("createDaysBefore");
        if (createDaysBefore != null && !createDaysBefore.isNull() && !createDaysBefore.isIntegralNumber()) {
            throw new IllegalArgumentException("createDaysBefore must be an integer");
        }
        try {
            return JavaUtils.objectMapper.treeToValue(data.data(), UpdateRecurrenceSeriesRequest.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to parse recurrence series request", e);
        }
    }

    @Override
    public UpdateRecurrenceSeriesResponse handle(UpdateRecurrenceSeriesRequest request, AuthContext authContext)
            throws Exception {
        if (request == null || request.recurrenceTemplateId() == null || request.recurrenceTemplateId().isBlank()
                || request.recurrenceTemplateId().contains("/")) {
            throw new IllegalArgumentException("A valid recurrenceTemplateId is required");
        }
        String uid = authContext.requireUid();
        edit(request, uid, Clock.systemUTC());
        // TODO(cutover-plan J3): Publish due dates with runSeries after the edit commits.
        RecurrenceSchedule schedule = readSchedule(request.recurrenceTemplateId(), uid);
        return new UpdateRecurrenceSeriesResponse(request.recurrenceTemplateId(), schedule.getVersion(), schedule);
    }

    protected void edit(UpdateRecurrenceSeriesRequest request, String uid, Clock clock) throws Exception {
        RecurringEventsService.updateRecurrenceSeries(request, uid, clock);
    }

    protected RecurrenceSchedule readSchedule(String recurrenceTemplateId, String uid) throws Exception {
        return RecurringEventsService.readRecurrenceSeriesSchedule(recurrenceTemplateId, uid);
    }
}
