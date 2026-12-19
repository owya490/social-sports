package com.functions.events.models.requests;

import java.util.List;
import java.util.Map;

import com.functions.events.models.RecurrencePattern;
import com.functions.events.models.ReservedSlot;

public record UpdateRecurrenceTemplateRequest(
        String recurrenceTemplateId,
        Long version,
        List<String> scheduledDates,
        List<String> cancelDates,
        List<String> restoreDates,
        String startTime,
        RecurrencePattern pattern,
        Integer createDaysBefore,
        Boolean recurrenceEnabled,
        List<ReservedSlot> reservedSlots,
        Map<String, Object> eventData) {
}
