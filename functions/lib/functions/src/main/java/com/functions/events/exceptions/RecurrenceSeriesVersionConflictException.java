package com.functions.events.exceptions;

public class RecurrenceSeriesVersionConflictException extends RuntimeException {
    public RecurrenceSeriesVersionConflictException(String message) {
        super(message);
    }

    public RecurrenceSeriesVersionConflictException(String message, Throwable cause) {
        super(message, cause);
    }
}
