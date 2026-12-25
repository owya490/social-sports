package com.functions.events.exceptions;

public class RecurrenceTemplateConflictException extends RuntimeException {
    private final String recurrenceTemplateId;

    public RecurrenceTemplateConflictException(String recurrenceTemplateId) {
        this(recurrenceTemplateId, "This series is being updated. Refresh the page and try again.");
    }

    public RecurrenceTemplateConflictException(String recurrenceTemplateId, String message) {
        super(message);
        this.recurrenceTemplateId = recurrenceTemplateId;
    }

    public RecurrenceTemplateConflictException(String recurrenceTemplateId, String message, Throwable cause) {
        super(message, cause);
        this.recurrenceTemplateId = recurrenceTemplateId;
    }

    public String getRecurrenceTemplateId() {
        return recurrenceTemplateId;
    }
}
