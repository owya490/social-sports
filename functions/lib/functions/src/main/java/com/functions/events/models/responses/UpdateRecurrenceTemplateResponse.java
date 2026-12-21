package com.functions.events.models.responses;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.functions.events.models.RecurrenceSchedule;

/** A missing schedule and version require a refresh before editing, even with a publication warning. */
public record UpdateRecurrenceTemplateResponse(String recurrenceTemplateId, Long version, RecurrenceSchedule schedule,
        @JsonInclude(JsonInclude.Include.NON_NULL) Warning warning) {
    public enum Warning {
        PUBLICATION_INCOMPLETE,
        SERIES_HELD,
        REFRESH_REQUIRED
    }
}
