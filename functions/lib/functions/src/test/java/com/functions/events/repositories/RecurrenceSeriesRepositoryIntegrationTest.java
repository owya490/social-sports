package com.functions.events.repositories;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeTrue;

import java.lang.reflect.Field;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
import com.functions.events.repositories.RecurrenceSeriesRepository.SeriesCopy;
import com.functions.events.repositories.RecurrenceSeriesRepository.SeriesWrite;
import com.functions.events.services.OldFieldProjection.OldFields;
import com.functions.firebase.services.FirebaseService;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreOptions;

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
    private static final Timestamp START = Timestamp.parseTimestamp("2027-01-04T08:00:00Z");
    private static final RecurrenceSchedule NEW_SCHEDULE = RecurrenceSchedule.builder()
            .dates(Map.of("2027-01-11", RecurrenceDate.builder().status(RecurrenceDateStatus.SCHEDULED).build()))
            .startTime("19:00")
            .timeZone("Australia/Sydney")
            .createDaysBefore(2)
            .version(2L)
            .build();
    private static final OldFields NEW_OLD_FIELDS = new OldFields(
            List.of(Timestamp.parseTimestamp("2027-01-11T08:00:00Z")), Map.of());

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
                .dates(Map.of("2027-01-04", RecurrenceDate.builder()
                        .status(RecurrenceDateStatus.CREATED).eventId("event-1").build()))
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

        assertEquals(Map.of(SERIES_ID, List.of(ACTIVE_PUBLIC, INACTIVE_PUBLIC)), Map.of(SERIES_ID,
                all.copies().get(SERIES_ID).stream().map(copy -> copy.ref().getPath()).sorted().toList()));
        assertEquals(Set.of("RecurringEvents/Active/Private/series-2"), all.unreadable().keySet());
    }

    @Test
    public void updateRejectsAVisibilityChangeThatOnlyAMoveCanMake() throws Exception {
        db.document(ACTIVE_PUBLIC).set(seriesDocument(true, false)).get();

        try {
            FirebaseService.createFirestoreTransaction(transaction -> {
                SeriesCopy copy = RecurrenceSeriesRepository.readAllCopies(SERIES_ID, transaction).get(0);
                RecurrenceSeriesRepository.update(copy, new SeriesWrite(NEW_SCHEDULE, NEW_OLD_FIELDS,
                        Map.of("eventData.isPrivate", true)), transaction);
                return null;
            });
            fail("A visibility change was written in place");
        } catch (IllegalArgumentException expected) {
            assertEquals(seriesDocument(true, false), doc(ACTIVE_PUBLIC));
        }
    }

    @Test
    public void moveFailsWhenACopyAlreadyExistsAtTheNewPath() throws Exception {
        db.document(ACTIVE_PUBLIC).set(seriesDocument(true, false)).get();
        db.document(ACTIVE_PRIVATE).set(seriesDocument(true, true)).get();

        try {
            FirebaseService.createFirestoreTransaction(transaction -> {
                SeriesCopy copy = RecurrenceSeriesRepository.readAllCopies(SERIES_ID, transaction).get(1);
                RecurrenceSeriesRepository.move(copy, true, true, new SeriesWrite(NEW_SCHEDULE, NEW_OLD_FIELDS,
                        Map.of()), transaction);
                return null;
            });
            fail("The move replaced the copy at the new path");
        } catch (Exception expected) {
            assertEquals(seriesDocument(true, false), doc(ACTIVE_PUBLIC));
            assertEquals(seriesDocument(true, true), doc(ACTIVE_PRIVATE));
        }
    }

    @Test
    public void updateReplacesTheWholeScheduleAndOldFieldsAndKeepsUnmappedFields() throws Exception {
        db.document(ACTIVE_PUBLIC).set(seriesDocument(true, false)).get();

        FirebaseService.createFirestoreTransaction(transaction -> {
            SeriesCopy copy = RecurrenceSeriesRepository.readAllCopies(SERIES_ID, transaction).get(0);
            RecurrenceSeriesRepository.update(copy, new SeriesWrite(NEW_SCHEDULE, NEW_OLD_FIELDS,
                    Map.of("eventData.paused", true)), transaction);
            return null;
        });

        Map<String, Object> expected = expectedAfterWrite(seriesDocument(true, false));
        assertEquals(expected, doc(ACTIVE_PUBLIC));
    }

    @Test
    public void moveWritesTheRawDocumentToTheNewPathAndDeletesTheOldCopy() throws Exception {
        db.document(ACTIVE_PUBLIC).set(seriesDocument(true, false)).get();

        FirebaseService.createFirestoreTransaction(transaction -> {
            SeriesCopy copy = RecurrenceSeriesRepository.readAllCopies(SERIES_ID, transaction).get(0);
            RecurrenceSeriesRepository.move(copy, true, true, new SeriesWrite(NEW_SCHEDULE, NEW_OLD_FIELDS,
                    Map.of("eventData.paused", true)), transaction);
            return null;
        });

        assertFalse(db.document(ACTIVE_PUBLIC).get().get().exists());
        assertEquals(expectedAfterWrite(seriesDocument(true, true)), doc(ACTIVE_PRIVATE));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> expectedAfterWrite(Map<String, Object> before) {
        Map<String, Object> eventData = new HashMap<>((Map<String, Object>) before.get("eventData"));
        eventData.put("paused", true);
        Map<String, Object> recurrenceData = new HashMap<>((Map<String, Object>) before.get("recurrenceData"));
        recurrenceData.put("allRecurrences", NEW_OLD_FIELDS.allRecurrences());
        recurrenceData.put("pastRecurrences", Map.of());
        Map<String, Object> scheduledDate = new HashMap<>();
        scheduledDate.put("status", "SCHEDULED");
        scheduledDate.put("eventId", null);
        Map<String, Object> schedule = new HashMap<>();
        // The old date key is gone: the schedule is replaced, not merged.
        schedule.put("dates", Map.of("2027-01-11", scheduledDate));
        schedule.put("startTime", "19:00");
        schedule.put("timeZone", "Australia/Sydney");
        schedule.put("createDaysBefore", 2L);
        schedule.put("reservedSlots", List.of());
        schedule.put("version", 2L);
        schedule.put("lastPattern", null);
        Map<String, Object> expected = new HashMap<>(before);
        expected.put("eventData", eventData);
        expected.put("recurrenceData", recurrenceData);
        expected.put("schedule", schedule);
        return expected;
    }

    private static Map<String, Object> seriesDocument(boolean isActive, boolean isPrivate) {
        Map<String, Object> eventData = new HashMap<>();
        eventData.put("name", "Weekly Social");
        eventData.put("organiserId", "organiser-1");
        eventData.put("startDate", START);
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
        schedule.put("dates", Map.of("2027-01-04", Map.of("status", "CREATED", "eventId", "event-1")));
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
