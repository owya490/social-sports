package com.functions.events.models.requests;

import java.util.List;
import java.util.Map;

import com.functions.events.models.RecurrencePattern;
import com.functions.events.models.ReservedSlot;

public record CreateRecurrenceSeriesRequest(
        String recurrenceTemplateId,
        Map<String, Object> eventData,
        List<String> dates,
        String startTime,
        String timeZone,
        Integer createDaysBefore,
        Boolean recurrenceEnabled,
        List<ReservedSlot> reservedSlots,
        RecurrencePattern pattern) {
}
