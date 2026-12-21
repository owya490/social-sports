package com.functions.events.repositories;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeTrue;

import java.lang.reflect.Field;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.ReservedSlot;
import com.functions.events.repositories.RecurrenceSeriesRepository.SeriesCopy;
import com.functions.events.repositories.RecurrenceSeriesRepository.SeriesWrite;
import com.functions.events.services.OldFieldProjection;
import com.functions.events.services.OldFieldProjection.OldFields;
import com.functions.firebase.services.FirebaseService;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreOptions;
import io.grpc.Status;

/**
 * Runs the series reads and writes against the Firestore emulator, so the stored document shape and
 * the fields that the Java models do not map are checked for real.
 */
public class RecurrenceSeriesRepositoryIntegrationTest {
    private static final String PROJECT_ID = "recurrence-series-repository-test";
    private static final String SERIES_ID = "series-1";
    private static final String ACTIVE_PUBLIC = "RecurringEvents/Active/Public/" + SERIES_ID;
    private static final String ACTIVE_PRIVATE = "RecurringEvents/Active/Private/" + SERIES_ID;
    private static final String INACTIVE_PUBLIC = "RecurringEvents/InActive/Public/" + SERIES_ID;
    private static final String INACTIVE_PRIVATE = "RecurringEvents/InActive/Private/" + SERIES_ID;
    private static final Timestamp START = Timestamp.parseTimestamp("2027-01-04T08:00:00Z");
    private static final Instant NOW = Instant.parse("2027-01-11T06:30:00Z");
    private static final RecurrenceDate CREATED = RecurrenceDate.builder()
            .status(RecurrenceDateStatus.CREATED).eventId("event-1").build();
    private static final RecurrenceDate SCHEDULED = RecurrenceDate.builder()
            .status(RecurrenceDateStatus.SCHEDULED).build();
    private static final RecurrenceSchedule NEW_SCHEDULE = RecurrenceSchedule.builder()
            .dates(Map.of("2027-01-04", CREATED, "2027-01-11", SCHEDULED, "2027-01-18", SCHEDULED))
            .startTime("18:30")
            .timeZone("Australia/Sydney")
            .createDaysBefore(5)
            .reservedSlots(List.of(new ReservedSlot("player@example.com", "Player", 2)))
            .version(2L)
            .build();

    private static Firestore db;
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
        // Firestore runs transaction callbacks on its own threads, where a thread-local static mock is
        // not active, so the static handle is set directly.
        Field field = dbField();
        previousDb = field.get(null);
        field.set(null, db);
        swapped = true;
    }

    @After
    public void tearDown() throws Exception {
        if (swapped) {
            dbField().set(null, previousDb);
        }
    }

    @Test
    public void readsEachCopyWithItsPathTemplateAndSchedule() throws Exception {
        db.document(ACTIVE_PUBLIC).set(seriesDocument(true, false)).get();
        Map<String, Object> unconverted = seriesDocument(false, false);
        unconverted.remove("schedule");
        db.document(INACTIVE_PUBLIC).set(unconverted).get();

        List<SeriesCopy> copies = FirebaseService.createFirestoreTransaction(
                transaction -> RecurrenceSeriesRepository.readAllCopies(SERIES_ID, transaction));

        assertEquals(2, copies.size());
        SeriesCopy active = copies.get(0);
        assertEquals(ACTIVE_PUBLIC, active.ref().getPath());
        assertEquals(List.of(true, false), List.of(active.isActive(), active.isPrivate()));
        assertEquals("Weekly Social", active.template().getEventData().getName());
        assertEquals(RecurrenceSchedule.builder()
                .dates(Map.of("2027-01-04", CREATED, "2027-01-25", SCHEDULED))
                .startTime("19:00")
                .timeZone("Australia/Sydney")
                .createDaysBefore(2)
                .version(1L)
                .build(), active.schedule());
        assertEquals("kept", active.data().get("unknownTop"));
        SeriesCopy inactive = copies.get(1);
        assertEquals(List.of(false, false), List.of(inactive.isActive(), inactive.isPrivate()));
        assertNull(inactive.schedule());
    }

    @Test
    public void readAllSeriesGroupsCopiesByIdAndReportsADocumentThatDoesNotMap() throws Exception {
        db.document(ACTIVE_PUBLIC).set(seriesDocument(true, false)).get();
        db.document(INACTIVE_PUBLIC).set(seriesDocument(false, false)).get();
        Map<String, Object> broken = seriesDocument(true, false);
        broken.put("schedule", Map.of("dates", Map.of("2027-01-04", Map.of("status", "UNKNOWN"))));
        db.document("RecurringEvents/Active/Private/series-2").set(broken).get();

        RecurrenceSeriesRepository.AllSeries all = RecurrenceSeriesRepository.readAllSeries();

        assertEquals(Set.of(SERIES_ID), all.copies().keySet());
        assertEquals(List.of(ACTIVE_PUBLIC, INACTIVE_PUBLIC),
                all.copies().get(SERIES_ID).stream().map(copy -> copy.ref().getPath()).sorted().toList());
        assertEquals(Set.of("RecurringEvents/Active/Private/series-2"), all.unreadable().keySet());
    }

    @Test
    public void updateRejectsAVisibilityChangeThatOnlyAMoveCanMake() throws Exception {
        db.document(ACTIVE_PUBLIC).set(seriesDocument(true, false)).get();

        try {
            FirebaseService.createFirestoreTransaction(transaction -> {
                SeriesCopy copy = RecurrenceSeriesRepository.readAllCopies(SERIES_ID, transaction).get(0);
                RecurrenceSeriesRepository.update(copy, new SeriesWrite(NEW_SCHEDULE, NOW,
                        Map.of("isPrivate", true), Map.of()), transaction);
                return null;
            });
            fail("A visibility change was written in place");
        } catch (IllegalArgumentException expected) {
            assertEquals(seriesDocument(true, false), doc(ACTIVE_PUBLIC));
        }
    }

    @Test
    public void updateRejectsADeadlineAfterTheShiftedEnd() throws Exception {
        db.document(ACTIVE_PUBLIC).set(seriesDocument(true, false)).get();

        try {
            FirebaseService.createFirestoreTransaction(transaction -> {
                SeriesCopy copy = RecurrenceSeriesRepository.readAllCopies(SERIES_ID, transaction).get(0);
                RecurrenceSeriesRepository.update(copy, new SeriesWrite(NEW_SCHEDULE, NOW,
                        Map.of("registrationDeadline", Timestamp.parseTimestamp("2027-01-04T09:15:00Z")), Map.of()),
                        transaction);
                return null;
            });
            fail("A deadline after the shifted end was written");
        } catch (IllegalArgumentException expected) {
            assertEquals(seriesDocument(true, false), doc(ACTIVE_PUBLIC));
        }
    }

    @Test
    public void updateAcceptsAnEndEqualToTheStart() throws Exception {
        db.document(ACTIVE_PUBLIC).set(seriesDocument(true, false)).get();

        FirebaseService.createFirestoreTransaction(transaction -> {
            SeriesCopy copy = RecurrenceSeriesRepository.readAllCopies(SERIES_ID, transaction).get(0);
            RecurrenceSeriesRepository.update(copy, new SeriesWrite(NEW_SCHEDULE, NOW, Map.of(
                    "endDate", Timestamp.parseTimestamp("2027-01-04T07:30:00Z"),
                    "registrationDeadline", Timestamp.parseTimestamp("2027-01-04T07:30:00Z")), Map.of()), transaction);
            return null;
        });

        DocumentSnapshot snapshot = db.document(ACTIVE_PUBLIC).get().get();
        assertEquals(snapshot.get("eventData.startDate"), snapshot.get("eventData.endDate"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void updateRejectsASeriesWithoutARegistrationDeadline() throws Exception {
        Map<String, Object> stored = seriesDocument(true, false);
        ((Map<String, Object>) stored.get("eventData")).remove("registrationDeadline");
        db.document(ACTIVE_PUBLIC).set(stored).get();

        try {
            FirebaseService.createFirestoreTransaction(transaction -> {
                SeriesCopy copy = RecurrenceSeriesRepository.readAllCopies(SERIES_ID, transaction).get(0);
                RecurrenceSeriesRepository.update(copy, new SeriesWrite(NEW_SCHEDULE, NOW, Map.of(), Map.of()),
                        transaction);
                return null;
            });
            fail("A series without a registration deadline was written");
        } catch (IllegalArgumentException expected) {
            assertEquals(stored, doc(ACTIVE_PUBLIC));
        }
    }

    @Test
    public void moveFailsWhenACopyAlreadyExistsAtTheNewPath() throws Exception {
        db.document(ACTIVE_PUBLIC).set(seriesDocument(true, false)).get();
        db.document(ACTIVE_PRIVATE).set(seriesDocument(true, true)).get();

        try {
            FirebaseService.createFirestoreTransaction(transaction -> {
                SeriesCopy copy = RecurrenceSeriesRepository.readAllCopies(SERIES_ID, transaction).get(1);
                RecurrenceSeriesRepository.move(copy, true, true, new SeriesWrite(NEW_SCHEDULE, NOW,
                        Map.of(), Map.of()), transaction);
                return null;
            });
            fail("The move replaced the copy at the new path");
        } catch (Exception expected) {
            assertEquals(expected.toString(), Status.Code.ALREADY_EXISTS, Status.fromThrowable(expected).getCode());
        }
        assertEquals(seriesDocument(true, false), doc(ACTIVE_PUBLIC));
        assertEquals(seriesDocument(true, true), doc(ACTIVE_PRIVATE));
    }

    @Test
    public void updateReplacesTheWholeScheduleAndOldFieldsAndKeepsUnmappedFields() throws Exception {
        db.document(ACTIVE_PUBLIC).set(seriesDocument(true, false)).get();
        SeriesWrite write = writeWithCallerMutations(Map.of());

        FirebaseService.createFirestoreTransaction(transaction -> {
            SeriesCopy copy = RecurrenceSeriesRepository.readAllCopies(SERIES_ID, transaction).get(0);
            RecurrenceSeriesRepository.update(copy, write, transaction);
            return null;
        });

        assertWrite(ACTIVE_PUBLIC, true, false);
    }

    @Test
    public void updateProjectsWithTheEditedDurationEvenWhenRegistrationHasClosed() throws Exception {
        Instant duringSession = Instant.parse("2027-01-11T10:00:00Z");
        db.document(ACTIVE_PUBLIC).set(seriesDocument(true, false)).get();

        FirebaseService.createFirestoreTransaction(transaction -> {
            SeriesCopy copy = RecurrenceSeriesRepository.readAllCopies(SERIES_ID, transaction).get(0);
            RecurrenceSeriesRepository.update(copy, new SeriesWrite(NEW_SCHEDULE, duringSession, Map.of(
                    "endDate", Timestamp.parseTimestamp("2027-01-04T11:00:00Z"),
                    "registrationDeadline", Timestamp.parseTimestamp("2027-01-04T07:30:00Z")), Map.of()), transaction);
            return null;
        });

        DocumentSnapshot snapshot = db.document(ACTIVE_PUBLIC).get().get();
        assertEquals(Timestamp.parseTimestamp("2027-01-04T07:30:00Z"), snapshot.get("eventData.startDate"));
        assertEquals(Timestamp.parseTimestamp("2027-01-04T11:00:00Z"), snapshot.get("eventData.endDate"));
        assertEquals(Timestamp.parseTimestamp("2027-01-04T07:30:00Z"), snapshot.get("eventData.registrationDeadline"));
        assertEquals(OldFieldProjection.project(NEW_SCHEDULE, Duration.ofMinutes(210), duringSession).allRecurrences(),
                snapshot.get("recurrenceData.allRecurrences"));
        assertNotEquals(OldFieldProjection.project(NEW_SCHEDULE, Duration.ofMinutes(90), duringSession).allRecurrences(),
                snapshot.get("recurrenceData.allRecurrences"));
    }

    @Test
    public void moveWritesTheRawDocumentToTheNewPathAndDeletesTheOldCopy() throws Exception {
        db.document(ACTIVE_PUBLIC).set(seriesDocument(true, false)).get();
        SeriesWrite write = writeWithCallerMutations(Map.of("isActive", true, "isPrivate", false));

        FirebaseService.createFirestoreTransaction(transaction -> {
            SeriesCopy copy = RecurrenceSeriesRepository.readAllCopies(SERIES_ID, transaction).get(0);
            RecurrenceSeriesRepository.move(copy, false, true, write, transaction);
            return null;
        });

        assertFalse(db.document(ACTIVE_PUBLIC).get().get().exists());
        assertWrite(INACTIVE_PRIVATE, false, true);
    }

    private static SeriesWrite writeWithCallerMutations(Map<String, Object> flags) {
        Map<String, RecurrenceDate> dates = new HashMap<>(NEW_SCHEDULE.getDates());
        ReservedSlot slot = new ReservedSlot("player@example.com", "Player", 2);
        List<ReservedSlot> slots = new ArrayList<>(List.of(slot));
        RecurrenceSchedule callerSchedule = NEW_SCHEDULE.toBuilder().dates(dates).reservedSlots(slots).build();
        Map<String, Object> eventFields = new HashMap<>(flags);
        eventFields.put("paused", true);
        eventFields.put("formId", null);
        SeriesWrite write = new SeriesWrite(callerSchedule, NOW, eventFields, Map.of("recurrenceEnabled", false));
        dates.clear();
        slot.setSlots(9);
        slots.clear();
        return write;
    }

    private static void assertWrite(String path, boolean isActive, boolean isPrivate) throws Exception {
        DocumentSnapshot snapshot = db.document(path).get().get();
        assertTrue(snapshot.exists());
        RecurrenceSchedule schedule = snapshot.get("schedule", RecurrenceSchedule.class);
        assertEquals(NEW_SCHEDULE, schedule);
        OldFields projected = OldFieldProjection.project(schedule, Duration.ofMinutes(90), NOW);
        assertEquals(projected.allRecurrences(), snapshot.get("recurrenceData.allRecurrences"));
        assertEquals(projected.pastRecurrences(), snapshot.get("recurrenceData.pastRecurrences"));
        assertEquals(5L, snapshot.get("recurrenceData.createDaysBefore"));
        assertEquals(List.of(Map.of("email", "player@example.com", "name", "Player", "slots", 2L)),
                snapshot.get("recurrenceData.reservedSlots"));
        assertEquals(false, snapshot.get("recurrenceData.recurrenceEnabled"));
        assertEquals(Timestamp.parseTimestamp("2027-01-04T07:30:00Z"), snapshot.get("eventData.startDate"));
        assertEquals(Timestamp.parseTimestamp("2027-01-04T09:00:00Z"), snapshot.get("eventData.endDate"));
        assertEquals(Timestamp.parseTimestamp("2027-01-04T06:30:00Z"), snapshot.get("eventData.registrationDeadline"));
        assertEquals(isActive, snapshot.get("eventData.isActive"));
        assertEquals(isPrivate, snapshot.get("eventData.isPrivate"));
        assertEquals(true, snapshot.get("eventData.paused"));
        assertTrue(((Map<?, ?>) snapshot.get("eventData")).containsKey("formId"));
        assertNull(snapshot.get("eventData.formId"));
        assertEquals(Map.of("team.member@example.com", 1L), snapshot.get("eventData.attendees"));
        assertEquals("kept", snapshot.get("unknownTop"));
        assertEquals("kept", snapshot.get("eventData.unknownNested"));
        assertEquals("kept", snapshot.get("recurrenceData.unknownNested"));
    }

    private static Map<String, Object> seriesDocument(boolean isActive, boolean isPrivate) {
        Map<String, Object> eventData = new HashMap<>();
        eventData.put("name", "Weekly Social");
        eventData.put("organiserId", "organiser-1");
        eventData.put("startDate", START);
        eventData.put("endDate", Timestamp.parseTimestamp("2027-01-04T09:30:00Z"));
        eventData.put("registrationDeadline", Timestamp.parseTimestamp("2027-01-04T07:00:00Z"));
        eventData.put("formId", "old-form");
        eventData.put("attendees", Map.of("team.member@example.com", 1L));
        eventData.put("isActive", isActive);
        eventData.put("isPrivate", isPrivate);
        eventData.put("paused", false);
        eventData.put("unknownNested", "kept");
        Map<String, Object> recurrenceData = new HashMap<>();
        recurrenceData.put("frequency", "WEEKLY");
        recurrenceData.put("createDaysBefore", 2L);
        recurrenceData.put("recurrenceEnabled", true);
        recurrenceData.put("allRecurrences", List.of(START));
        recurrenceData.put("pastRecurrences", Map.of("2027-01-04 19:00:00 GMT+11", "event-1"));
        recurrenceData.put("unknownNested", "kept");
        Map<String, Object> schedule = new HashMap<>();
        schedule.put("dates", Map.of("2027-01-04", Map.of("status", "CREATED", "eventId", "event-1"),
                "2027-01-25", Map.of("status", "SCHEDULED")));
        schedule.put("startTime", "19:00");
        schedule.put("timeZone", "Australia/Sydney");
        schedule.put("createDaysBefore", 2L);
        schedule.put("version", 1L);
        Map<String, Object> document = new HashMap<>();
        document.put("eventData", eventData);
        document.put("recurrenceData", recurrenceData);
        document.put("schedule", schedule);
        document.put("unknownTop", "kept");
        return document;
    }

    private static Map<String, Object> doc(String path) throws Exception {
        DocumentSnapshot snapshot = db.document(path).get().get();
        assertEquals("Missing document " + path, true, snapshot.exists());
        return snapshot.getData();
    }

    private static Field dbField() throws Exception {
        Field field = FirebaseService.class.getDeclaredField("db");
        field.setAccessible(true);
        return field;
    }
}
