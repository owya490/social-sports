package com.functions.events.models;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.*;

/**
 * The pattern the organiser last used to fill in dates. Only the editor reads it; the backend never
 * creates dates from it.
 */
@Value
@Builder(toBuilder = true)
@NoArgsConstructor(force = true, access = AccessLevel.PRIVATE)
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class RecurrencePattern {
    RecurrenceData.Frequency frequency;

    /**
     * Local date in the series time zone, formatted as YYYY-MM-DD.
     */
    String startDate;

    /**
     * Local date in the series time zone, formatted as YYYY-MM-DD.
     */
    String endDate;
}
