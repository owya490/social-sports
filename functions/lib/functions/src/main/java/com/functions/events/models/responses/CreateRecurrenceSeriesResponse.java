package com.functions.events.models.responses;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.responses.UpdateRecurrenceTemplateResponse.Warning;

public record CreateRecurrenceSeriesResponse(String recurrenceTemplateId, Long version, RecurrenceSchedule schedule,
        @JsonInclude(JsonInclude.Include.NON_NULL) Warning warning) {
}
