package com.functions.events.exceptions;

public class RecurrenceTemplateConflictException extends RuntimeException {
    private final String recurrenceTemplateId;

    public RecurrenceTemplateConflictException(String recurrenceTemplateId) {
        super("This series is being updated. Refresh the page and try again.");
        this.recurrenceTemplateId = recurrenceTemplateId;
    }

    public String getRecurrenceTemplateId() {
        return recurrenceTemplateId;
    }
}
