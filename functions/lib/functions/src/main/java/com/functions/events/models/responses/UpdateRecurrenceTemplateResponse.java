package com.functions.events.models.responses;

import com.functions.events.models.RecurrenceSchedule;

public record UpdateRecurrenceTemplateResponse(String recurrenceTemplateId, Long version, RecurrenceSchedule schedule) {
}
