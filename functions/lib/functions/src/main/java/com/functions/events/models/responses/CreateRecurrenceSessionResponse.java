package com.functions.events.models.responses;

import com.functions.events.models.RecurrenceSchedule;

/** A missing schedule and version require a refresh before editing. */
public record CreateRecurrenceSessionResponse(String recurrenceTemplateId, String eventId, Long version,
        RecurrenceSchedule schedule) {
}
