package com.functions.events.models;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The dates of a series. Each session starts at {@code startTime} on its date in {@code timeZone};
 * the instant is computed only when the session is created, so daylight saving cannot move it.
 */
@Value
@Builder(toBuilder = true)
@NoArgsConstructor(force = true, access = AccessLevel.PRIVATE)
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class RecurrenceSchedule {
    /**
     * Keyed by local date in {@code timeZone}, formatted as YYYY-MM-DD.
     */
    @Builder.Default
    Map<String, RecurrenceDate> dates = new HashMap<>();

    /**
     * Local time, formatted as {@link java.time.LocalTime#toString()} (HH:mm).
     */
    String startTime;

    /**
     * IANA time zone ID, for example Australia/Sydney.
     */
    String timeZone;

    Integer createDaysBefore;

    @Builder.Default
    List<ReservedSlot> reservedSlots = new ArrayList<>();

    /**
     * Increases on every write, so a save based on an older read can be rejected.
     */
    Long version;

    RecurrencePattern lastPattern;
}
