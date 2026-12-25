package com.functions.events.repositories;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import com.functions.events.models.EventTicketType;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.ReservedSlot;
import com.functions.events.repositories.RecurrenceSeriesRepository.SeriesWrite;
import com.google.cloud.firestore.FieldValue;

public class RecurrenceSeriesRepositoryTest {
    private static final RecurrenceSchedule SCHEDULE = RecurrenceSchedule.builder().version(2L).build();

    @Test
    public void writeAcceptsANullValue() {
        Map<String, Object> fields = new HashMap<>();
        fields.put("formId", null);

        SeriesWrite write = new SeriesWrite(SCHEDULE, Instant.EPOCH, fields, Map.of());

        assertTrue(write.eventDataFields().containsKey("formId"));
        assertNull(write.eventDataFields().get("formId"));
    }

    @Test
    public void writeRejectsMirroredFields() {
        assertInvalidFields(Map.of("startDate", "caller value"), Map.of());
        for (String key : List.of("allRecurrences", "pastRecurrences", "createDaysBefore", "reservedSlots")) {
            assertInvalidFields(Map.of(), Map.of(key, "caller value"));
        }
    }

    @Test
    public void writeRejectsChildNamesThatAreNotJavaFieldNames() {
        assertInvalidFields(Map.of("attendees.player", 1), Map.of());
        assertInvalidFields(Map.of("attendees[0]", 1), Map.of());
    }

    @Test
    public void writeRejectsSentinelsInsideMapsAndLists() {
        assertInvalidFields(Map.of("attendees", Map.of("player@example.com", FieldValue.increment(1))), Map.of());
        assertInvalidFields(Map.of(), Map.of("unknown", List.of(Map.of("child", FieldValue.delete()))));
    }

    @Test
    public void writeRejectsModelObjectsThatStayMutable() {
        assertInvalidFields(Map.of("ticketTypes", List.of(new EventTicketType())), Map.of());
    }

    @Test
    public void writeDropsNullReservedSlots() {
        ReservedSlot slot = new ReservedSlot("player@example.com", "Player", 2);
        SeriesWrite write = new SeriesWrite(SCHEDULE.toBuilder().reservedSlots(Arrays.asList(null, slot)).build(),
                Instant.EPOCH, Map.of(), Map.of());
        assertEquals(List.of(slot), write.schedule().getReservedSlots());
    }

    private static void assertInvalidFields(Map<String, Object> eventData, Map<String, Object> recurrenceData) {
        try {
            new SeriesWrite(SCHEDULE, Instant.EPOCH, eventData, recurrenceData);
        } catch (IllegalArgumentException expected) {
            return;
        }
        fail("Accepted invalid fields " + eventData + " " + recurrenceData);
    }
}
