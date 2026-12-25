package com.functions.events.models;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.*;

import javax.annotation.Nullable;

@Value
@Builder(toBuilder = true)
@NoArgsConstructor(force = true, access = AccessLevel.PRIVATE)
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class RecurrenceDate {
    RecurrenceDateStatus status;

    /**
     * Set for a created date. A cancelled date keeps the event ID of its deleted session, if it had one.
     */
    @Nullable
    String eventId;
}
