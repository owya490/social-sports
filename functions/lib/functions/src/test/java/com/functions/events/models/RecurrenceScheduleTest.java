package com.functions.events.models;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import com.functions.utils.JavaUtils;
import com.google.cloud.firestore.FirestoreMappingTestBridge;

public class RecurrenceScheduleTest {
    private static final RecurrenceSchedule SCHEDULE = RecurrenceSchedule.builder()
            .dates(Map.of(
                    "2027-02-15", RecurrenceDate.builder()
                            .status(RecurrenceDateStatus.CREATED).eventId("event-1").build(),
                    "2027-02-22", RecurrenceDate.builder().status(RecurrenceDateStatus.CANCELLED).build(),
                    "2027-03-01", RecurrenceDate.builder().status(RecurrenceDateStatus.SCHEDULED).build()))
            .startTime("19:00")
            .timeZone("Australia/Sydney")
            .createDaysBefore(6)
            .reservedSlots(List.of(new ReservedSlot("player@example.com", "Player", 2)))
            .version(3L)
            .lastPattern(RecurrencePattern.builder()
                    .frequency(RecurrenceData.Frequency.WEEKLY)
                    .startDate("2027-02-15")
                    .endDate("2027-03-01")
                    .build())
            .build();

    @Test
    public void firestoreStoresTheDocumentShape() {
        Map<String, Object> createdDate = new HashMap<>();
        createdDate.put("status", "CREATED");
        createdDate.put("eventId", "event-1");
        Map<String, Object> cancelledDate = new HashMap<>();
        cancelledDate.put("status", "CANCELLED");
        cancelledDate.put("eventId", null);
        Map<String, Object> scheduledDate = new HashMap<>();
        scheduledDate.put("status", "SCHEDULED");
        scheduledDate.put("eventId", null);

        Map<String, Object> stored = FirestoreMappingTestBridge.toFirestoreMap(SCHEDULE);

        assertEquals(Map.of(
                "dates", Map.of(
                        "2027-02-15", createdDate,
                        "2027-02-22", cancelledDate,
                        "2027-03-01", scheduledDate),
                "startTime", "19:00",
                "timeZone", "Australia/Sydney",
                "createDaysBefore", 6,
                "reservedSlots", List.of(Map.of("email", "player@example.com", "name", "Player", "slots", 2)),
                "version", 3L,
                "lastPattern", Map.of(
                        "frequency", "WEEKLY",
                        "startDate", "2027-02-15",
                        "endDate", "2027-03-01")), stored);
    }

    @Test
    public void firestoreReadsBackWhatItStores() {
        Map<String, Object> stored = FirestoreMappingTestBridge.toFirestoreMap(SCHEDULE);

        assertEquals(SCHEDULE, FirestoreMappingTestBridge.fromFirestoreMap(stored, RecurrenceSchedule.class));
    }

    @Test
    public void jacksonCopyKeepsEveryField() {
        assertEquals(SCHEDULE, JavaUtils.deepCopy(SCHEDULE, RecurrenceSchedule.class));
    }

    @Test
    public void emptyDocumentReadsAsEmptyDatesAndSlots() {
        RecurrenceSchedule schedule = FirestoreMappingTestBridge.fromFirestoreMap(Map.of(), RecurrenceSchedule.class);

        assertEquals(Map.of(), schedule.getDates());
        assertEquals(List.of(), schedule.getReservedSlots());
        assertNull(schedule.getStartTime());
        assertNull(schedule.getVersion());
    }
}
