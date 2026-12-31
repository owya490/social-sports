package com.functions.events.models.requests;

public record CreateRecurrenceSessionRequest(String recurrenceTemplateId, String date, Long version) {
}
