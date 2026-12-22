package com.functions.events.models;

import com.google.cloud.firestore.annotation.IgnoreExtraProperties;
import lombok.*;

// The series repository reads the schedule and create request hash separately.
@IgnoreExtraProperties
@Value
@Builder(toBuilder = true)
@NoArgsConstructor(force = true, access = AccessLevel.PRIVATE)
@AllArgsConstructor
public class RecurrenceTemplate {
    NewEventData eventData;
    RecurrenceData recurrenceData;
}
