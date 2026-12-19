package com.functions.events.repositories;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.repositories.RecurrenceSeriesRepository.SeriesWrite;
import com.functions.events.services.OldFieldProjection.OldFields;
import com.google.cloud.firestore.FieldValue;

public class RecurrenceSeriesRepositoryTest {
    private static final RecurrenceSchedule SCHEDULE = RecurrenceSchedule.builder().version(2L).build();
    private static final OldFields OLD_FIELDS = new OldFields(List.of(), Map.of());

    @Test
    public void fieldUpdatesReplaceTheNamedValuesAndKeepEveryOtherField() {
        Map<String, Object> data = Map.of(
                "unknownTop", "kept",
                "eventData", Map.of("name", "Old", "unknownNested", "kept"),
                "schedule", Map.of("dates", Map.of("2027-01-04", Map.of("status", "SCHEDULED"))));

        Map<String, Object> result = RecurrenceSeriesRepository.applyFieldUpdates(data, Map.of(
                "eventData.name", "New",
                "schedule", Map.of("dates", Map.of()),
                "recurrenceData.allRecurrences", List.of()));

        assertEquals(Map.of(
                "unknownTop", "kept",
                "eventData", Map.of("name", "New", "unknownNested", "kept"),
                "schedule", Map.of("dates", Map.of()),
                "recurrenceData", Map.of("allRecurrences", List.of())), result);
        assertEquals("Old", ((Map<?, ?>) data.get("eventData")).get("name"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void fieldUpdatesRejectAPathThroughAValueThatIsNotAMap() {
        Map<String, Object> data = new HashMap<>();
        data.put("eventData", "text");

        RecurrenceSeriesRepository.applyFieldUpdates(data, Map.of("eventData.name", "New"));
    }

    @Test
    public void writeAlwaysReplacesTheScheduleAndTheOldFields() {
        Map<String, Object> updates = new SeriesWrite(SCHEDULE, OLD_FIELDS, Map.of("eventData.paused", true))
                .fieldUpdates();

        assertEquals(Map.of(
                "schedule", SCHEDULE,
                "recurrenceData.allRecurrences", List.of(),
                "recurrenceData.pastRecurrences", Map.of(),
                "eventData.paused", true), updates);
    }

    @Test
    public void writeAcceptsANullValue() {
        Map<String, Object> otherFields = new HashMap<>();
        otherFields.put("eventData.formId", null);

        assertEquals(null, new SeriesWrite(SCHEDULE, OLD_FIELDS, otherFields).fieldUpdates().get("eventData.formId"));
    }

    @Test
    public void writeRejectsOtherFieldsThatAreNotLeafPathsOrOverlap() {
        for (Map<String, Object> otherFields : List.<Map<String, Object>>of(
                Map.of("schedule.version", 3L),
                Map.of("recurrenceData", Map.of()),
                Map.of("eventData", Map.of()),
                Map.of("unknownTop", "value"),
                Map.of("eventData.", "value"),
                Map.of("eventData..name", "value"),
                Map.of("eventData.attendees[0]", "value"),
                Map.of("recurrenceData.allRecurrences", List.of()),
                Map.of("eventData.name", "New", "eventData.name.first", "New"),
                Map.of("eventData.paused", FieldValue.delete()))) {
            try {
                new SeriesWrite(SCHEDULE, OLD_FIELDS, otherFields).fieldUpdates();
                fail("Accepted " + otherFields);
            } catch (IllegalArgumentException expected) {
                // The write names each field once.
            }
        }
    }
}
