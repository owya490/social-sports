package com.functions.events.models.responses;

import com.functions.events.models.RecurrenceSchedule;

public record CreateRecurrenceSeriesResponse(String recurrenceTemplateId, Long version, RecurrenceSchedule schedule) {
}
