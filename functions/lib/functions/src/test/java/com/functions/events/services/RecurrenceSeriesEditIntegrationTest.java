package com.functions.events.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeTrue;

import java.lang.reflect.Field;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.functions.events.exceptions.RecurrenceSeriesVersionConflictException;
import com.functions.events.exceptions.RecurrenceTemplateNotFoundException;
import com.functions.events.models.EventTicketType;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrencePattern;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.ReservedSlot;
import com.functions.events.models.requests.UpdateRecurrenceSeriesRequest;
import com.functions.firebase.services.FirebaseService;
import com.functions.global.exceptions.AuthorizationException;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreOptions;

public class RecurrenceSeriesEditIntegrationTest {
    private static final String PROJECT_ID = "recurrence-series-edit-test";
    private static final String ID = "series-1";
    private static final String OWNER = "organiser-1";
    private static final String ACTIVE_PUBLIC = "RecurringEvents/Active/Public/" + ID;
    private static final String ACTIVE_PRIVATE = "RecurringEvents/Active/Private/" + ID;
    private static final String INACTIVE_PUBLIC = "RecurringEvents/InActive/Public/" + ID;
    private static final String NEXT_DATE = "2027-01-25";
    private static final String NEW_DATE = "2027-02-01";
    private static final String CANCELLED_DATE = "2027-02-08";
    private static final Timestamp START = Timestamp.parseTimestamp("2027-01-04T08:00:00Z");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2027-01-11T06:30:00Z"), ZoneOffset.UTC);

    private static Firestore db;
    private Field dbField;
    private Object previousDb;
    private boolean swapped;

    @Before
    public void setUp() throws Exception {
        String emulator = System.getenv("FIRESTORE_EMULATOR_HOST");
        assumeTrue("Requires the local Firestore emulator", emulator != null);
        if (!emulator.matches("(localhost|127\\.0\\.0\\.1):[0-9]+")) {
            throw new IllegalStateException("Integration tests require a localhost emulator");
        }
        if (db == null) {
            db = FirestoreOptions.newBuilder().setProjectId(PROJECT_ID).build().getService();
        }
        HttpResponse<String> response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(
                "http://" + emulator + "/emulator/v1/projects/" + PROJECT_ID + "/databases/(default)/documents"))
                .DELETE().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        dbField = FirebaseService.class.getDeclaredField("db");
        dbField.setAccessible(true);
        previousDb = dbField.get(null);
        dbField.set(null, db);
        swapped = true;
    }

    @After
    public void tearDown() throws Exception {
        if (swapped) {
            dbField.set(null, previousDb);
        }
    }

    @Test
    public void rejectsStaleVersionWithoutWriting() throws Exception {
        db.document(ACTIVE_PUBLIC).set(seriesDocument(true)).get();
        Map<String, Object> before = snapshot(ACTIVE_PUBLIC).getData();

        expectConflict(edit(0L, null, null, null, Map.of("name", "Stale")), "changed");

        assertEquals(before, snapshot(ACTIVE_PUBLIC).getData());
    }

    @Test
    public void concurrentEditsWithTheSameVersionCommitExactlyOnce() throws Exception {
        db.document(ACTIVE_PUBLIC).set(seriesDocument(true)).get();
        CyclicBarrier start = new CyclicBarrier(2);
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> first = threads.submit(() -> tryConcurrentEdit(start, "First"));
            Future<Boolean> second = threads.submit(() -> tryConcurrentEdit(start, "Second"));
            boolean firstCommitted = first.get(40, TimeUnit.SECONDS);
            boolean secondCommitted = second.get(40, TimeUnit.SECONDS);

            assertTrue(firstCommitted ^ secondCommitted);
            DocumentSnapshot saved = snapshot(ACTIVE_PUBLIC);
            assertEquals(Long.valueOf(2L), saved.getLong("schedule.version"));
            assertEquals(firstCommitted ? "First" : "Second", saved.getString("eventData.name"));
        } finally {
            threads.shutdownNow();
        }
    }

    @Test
    public void movesPublicSeriesToPrivateAndKeepsUnknownFields() throws Exception {
        db.document(ACTIVE_PUBLIC).set(seriesDocument(true)).get();

        save(edit(1L, null, null, null, Map.of("isPrivate", true, "isActive", false, "paused", true)));

        assertFalse(snapshot(ACTIVE_PUBLIC).exists());
        DocumentSnapshot saved = snapshot(ACTIVE_PRIVATE);
        assertTrue(saved.exists());
        assertEquals(true, saved.getBoolean("eventData.isPrivate"));
        assertEquals(true, saved.getBoolean("eventData.isActive"));
        assertEquals(true, saved.getBoolean("eventData.paused"));
        assertEquals("keep", saved.getString("unknownTop"));
        assertEquals("keep", saved.getString("eventData.unknownNested"));
        assertEquals("keep", saved.getString("recurrenceData.unknownNested"));
    }

    @Test
    public void reactivatesWhenAddingADateAndEnablesGenerationByDefault() throws Exception {
        db.document(INACTIVE_PUBLIC).set(seriesDocument(false)).get();

        save(edit(1L, List.of(NEXT_DATE, NEW_DATE), null, null, Map.of()));

        assertFalse(snapshot(INACTIVE_PUBLIC).exists());
        DocumentSnapshot saved = snapshot(ACTIVE_PUBLIC);
        assertEquals(true, saved.getBoolean("eventData.isActive"));
        assertEquals(true, saved.getBoolean("recurrenceData.recurrenceEnabled"));
        assertEquals("SCHEDULED", saved.getString("schedule.dates." + NEW_DATE + ".status"));
    }

    @Test
    public void reactivatesWhenRestoringADateAndHonorsExplicitlyDisabledGeneration() throws Exception {
        db.document(INACTIVE_PUBLIC).set(seriesDocument(false)).get();

        save(edit(1L, null, List.of(CANCELLED_DATE), false, null));

        assertFalse(snapshot(INACTIVE_PUBLIC).exists());
        DocumentSnapshot saved = snapshot(ACTIVE_PUBLIC);
        assertEquals(false, saved.getBoolean("recurrenceData.recurrenceEnabled"));
        assertEquals("SCHEDULED", saved.getString("schedule.dates." + CANCELLED_DATE + ".status"));
    }

    @Test
    public void settingsAndNoOpRestoreDoNotReactivateASeries() throws Exception {
        db.document(INACTIVE_PUBLIC).set(seriesDocument(false)).get();

        save(edit(1L, null, null, true, Map.of("isActive", true)));
        save(edit(2L, null, List.of(NEXT_DATE), null, null));

        assertFalse(snapshot(ACTIVE_PUBLIC).exists());
        DocumentSnapshot saved = snapshot(INACTIVE_PUBLIC);
        assertEquals(false, saved.getBoolean("eventData.isActive"));
        assertEquals(true, saved.getBoolean("recurrenceData.recurrenceEnabled"));
        assertEquals(Long.valueOf(3L), saved.getLong("schedule.version"));
    }

    @Test
    public void settingsSaveKeepsValidLegacyReservedSlots() throws Exception {
        db.document(ACTIVE_PUBLIC).set(seriesDocument(true)).get();
        Map<String, Object> slot = Map.of("email", "player@example.com", "name", "Player", "slots", 2L);
        db.document(ACTIVE_PUBLIC).update("schedule.reservedSlots", Arrays.asList(null, slot)).get();

        save(edit(1L, null, null, null, Map.of("paused", true)));

        DocumentSnapshot saved = snapshot(ACTIVE_PUBLIC);
        assertEquals(true, saved.getBoolean("eventData.paused"));
        assertEquals(List.of(slot), saved.get("schedule.reservedSlots"));
        assertEquals(List.of(slot), saved.get("recurrenceData.reservedSlots"));
    }

    @Test
    public void reprojectsOldFieldsAndWritesOnlySuppliedEventSettings() throws Exception {
        db.document(ACTIVE_PUBLIC).set(seriesDocument(true)).get();
        EventTicketType ticket = new EventTicketType();
        ticket.setName("General admission");
        ticket.setCapacity(10);
        Map<String, Object> eventData = new HashMap<>();
        eventData.put("formId", null);
        eventData.put("eventTicketTypes", Map.of("general-admission", ticket));
        RecurrencePattern pattern = new RecurrencePattern(RecurrenceData.Frequency.FORTNIGHTLY, NEW_DATE, NEW_DATE);
        List<ReservedSlot> slots = List.of(new ReservedSlot("player@example.com", "Player", 2));

        save(new UpdateRecurrenceSeriesRequest(ID, 1L, List.of(NEW_DATE), null, null,
                "18:30", pattern, 5, null, slots, eventData));

        DocumentSnapshot saved = snapshot(ACTIVE_PUBLIC);
        RecurrenceSchedule schedule = RecurringEventsService.readRecurrenceSeriesSchedule(ID, OWNER);
        assertEquals(Long.valueOf(2L), schedule.getVersion());
        assertEquals(pattern, schedule.getLastPattern());
        assertEquals(slots, schedule.getReservedSlots());
        assertEquals(RecurrenceDateStatus.CREATED, schedule.getDates().get("2027-01-04").getStatus());
        assertEquals(RecurrenceDateStatus.CANCELLED, schedule.getDates().get(CANCELLED_DATE).getStatus());
        assertFalse(schedule.getDates().containsKey(NEXT_DATE));
        assertEquals(List.of(Timestamp.parseTimestamp("2027-01-04T07:30:00Z"),
                Timestamp.parseTimestamp("2027-02-01T07:30:00Z")), saved.get("recurrenceData.allRecurrences"));
        assertEquals(Map.of("2027-01-04 18:30:00 GMT+11", "event-1"), saved.get("recurrenceData.pastRecurrences"));
        assertEquals(Timestamp.parseTimestamp("2027-01-04T07:30:00Z"), saved.getTimestamp("eventData.startDate"));
        assertEquals(Timestamp.parseTimestamp("2027-01-04T09:00:00Z"), saved.getTimestamp("eventData.endDate"));
        assertEquals(Timestamp.parseTimestamp("2027-01-04T06:30:00Z"),
                saved.getTimestamp("eventData.registrationDeadline"));
        assertEquals(Long.valueOf(5L), saved.getLong("recurrenceData.createDaysBefore"));
        assertEquals("FORTNIGHTLY", saved.getString("recurrenceData.frequency"));
        assertEquals(List.of(Map.of("name", "Player", "slots", 2L, "email", "player@example.com")),
                saved.get("recurrenceData.reservedSlots"));
        assertTrue(((Map<?, ?>) saved.get("eventData")).containsKey("formId"));
        assertNull(saved.get("eventData.formId"));
        assertEquals("Weekly social", saved.getString("eventData.name"));
        assertEquals("keep", saved.getString("eventData.unknownNested"));
        assertFalse(saved.contains("eventData.waitlistEnabled"));
        assertEquals("General admission", saved.getString("eventData.eventTicketTypes.general-admission.name"));
        assertEquals(Long.valueOf(10L), saved.getLong("eventData.eventTicketTypes.general-admission.capacity"));
    }

    @Test
    public void rejectsAnUnconvertedSeriesWithoutWriting() throws Exception {
        Map<String, Object> unconverted = seriesDocument(true);
        unconverted.remove("schedule");
        db.document(ACTIVE_PUBLIC).set(unconverted).get();

        expectConflict(edit(1L, null, null, null, null), "not converted");

        assertEquals(unconverted, snapshot(ACTIVE_PUBLIC).getData());
    }

    @Test
    public void rejectsMultipleCopiesWithoutWriting() throws Exception {
        Map<String, Object> active = seriesDocument(true);
        Map<String, Object> inactive = seriesDocument(false);
        db.document(ACTIVE_PUBLIC).set(active).get();
        db.document(INACTIVE_PUBLIC).set(inactive).get();

        expectConflict(edit(1L, null, null, null, null), "held");

        assertEquals(active, snapshot(ACTIVE_PUBLIC).getData());
        assertEquals(inactive, snapshot(INACTIVE_PUBLIC).getData());
    }

    @Test
    public void rejectsSeriesWithUntrackedOldSessionWithoutWriting() throws Exception {
        db.document(ACTIVE_PUBLIC).set(seriesDocument(true)).get();
        db.document(ACTIVE_PUBLIC).update("recurrenceData.pastRecurrences",
                Map.of("2027-01-04 19:00:00 GMT+11", "event-1", "2027-01-11 19:00:00 GMT+11", "old-cron-event")).get();
        Map<String, Object> before = snapshot(ACTIVE_PUBLIC).getData();

        expectConflict(edit(1L, null, null, null, Map.of("isPrivate", true)), "held");

        assertEquals(before, snapshot(ACTIVE_PUBLIC).getData());
        assertFalse(snapshot(ACTIVE_PRIVATE).exists());
    }

    @Test
    public void rejectsWrongOwnerAndOrganiserChangesWithoutWriting() throws Exception {
        Map<String, Object> stored = seriesDocument(true);
        db.document(ACTIVE_PUBLIC).set(stored).get();

        try {
            RecurringEventsService.updateRecurrenceSeries(edit(1L, null, null, null, Map.of("organiserId", OWNER)),
                    "other-organiser", CLOCK);
            fail("An organiser edited another organiser's series");
        } catch (AuthorizationException expected) {
            assertEquals(stored, snapshot(ACTIVE_PUBLIC).getData());
        }
        try {
            save(edit(1L, null, null, null, Map.of("organiserId", "other-organiser")));
            fail("The edit changed the owner");
        } catch (AuthorizationException expected) {
            assertEquals(stored, snapshot(ACTIVE_PUBLIC).getData());
        }
    }

    @Test
    public void rejectsBaseEventTimesWithoutWriting() throws Exception {
        Map<String, Object> stored = seriesDocument(true);
        db.document(ACTIVE_PUBLIC).set(stored).get();

        try {
            save(edit(1L, null, null, null, Map.of("endDate", Timestamp.parseTimestamp("2027-01-04T10:30:00Z"))));
            fail("The edit changed the base end time");
        } catch (IllegalArgumentException expected) {
            assertEquals(stored, snapshot(ACTIVE_PUBLIC).getData());
        }
    }

    @Test(expected = RecurrenceTemplateNotFoundException.class)
    public void reportsAMissingSeries() throws Exception {
        save(edit(1L, null, null, null, null));
    }

    private static boolean tryConcurrentEdit(CyclicBarrier start, String name) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        try {
            save(edit(1L, null, null, null, Map.of("name", name)));
            return true;
        } catch (RecurrenceSeriesVersionConflictException expected) {
            return false;
        }
    }

    private static void expectConflict(UpdateRecurrenceSeriesRequest request, String reason) throws Exception {
        try {
            save(request);
            fail("The edit did not report a conflict");
        } catch (RecurrenceSeriesVersionConflictException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains(reason));
        }
    }

    private static void save(UpdateRecurrenceSeriesRequest request) throws Exception {
        RecurringEventsService.updateRecurrenceSeries(request, OWNER, CLOCK);
    }

    private static UpdateRecurrenceSeriesRequest edit(Long version, List<String> scheduled, List<String> restore,
            Boolean enabled, Map<String, Object> eventData) {
        return new UpdateRecurrenceSeriesRequest(ID, version, scheduled, null, restore, null, null,
                null, enabled, null, eventData);
    }

    private static DocumentSnapshot snapshot(String path) throws Exception {
        return db.document(path).get().get();
    }

    private static Map<String, Object> seriesDocument(boolean active) {
        Map<String, Object> eventData = Map.of("name", "Weekly social", "organiserId", OWNER, "isActive", active,
                "isPrivate", false, "startDate", START, "endDate", Timestamp.parseTimestamp("2027-01-04T09:30:00Z"),
                "registrationDeadline", Timestamp.parseTimestamp("2027-01-04T07:00:00Z"), "formId", "old-form",
                "unknownNested", "keep");
        Map<String, Object> recurrenceData = Map.of("frequency", "WEEKLY", "createDaysBefore", 2L,
                "recurrenceEnabled", active, "allRecurrences",
                List.of(START, Timestamp.parseTimestamp("2027-01-25T08:00:00Z")),
                "pastRecurrences", Map.of("2027-01-04 19:00:00 GMT+11", "event-1"), "unknownNested", "keep");
        Map<String, Object> schedule = Map.of("dates", Map.of(
                "2027-01-04", Map.of("status", "CREATED", "eventId", "event-1"),
                NEXT_DATE, Map.of("status", "SCHEDULED"),
                CANCELLED_DATE, Map.of("status", "CANCELLED")),
                "startTime", "19:00", "timeZone", "Australia/Sydney", "createDaysBefore", 2L, "version", 1L);
        return new HashMap<>(Map.of("eventData", eventData, "recurrenceData", recurrenceData,
                "schedule", schedule, "unknownTop", "keep"));
    }
}
