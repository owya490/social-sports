package com.functions.events.models.responses;

import javax.annotation.Nullable;

public record DeleteRecurrenceSessionResponse(String eventId, @Nullable String recurrenceTemplateId, boolean emailSent) {
}
