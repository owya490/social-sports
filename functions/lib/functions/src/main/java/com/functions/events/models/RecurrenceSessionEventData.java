package com.functions.events.models;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * A new session of a series. It links back to its series and date, because a session can move to
 * another day and the date map is keyed by the date it was created for.
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class RecurrenceSessionEventData extends NewEventData {
    private String recurrenceTemplateId;

    /**
     * The key of the session in the series date map: a local date in the series time zone, YYYY-MM-DD.
     */
    private String recurrenceDate;
}
