package com.functions.events.services;

import static com.functions.events.services.RecurringEventsIntegrationTest.clearEmulator;
import static com.functions.events.services.RecurringEventsIntegrationTest.setStaticDb;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.functions.events.exceptions.RecurrenceTemplateConflictException;
import com.functions.events.handlers.CreateRecurrenceSeriesHandler;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrencePattern;
import com.functions.events.models.ReservedSlot;
import com.functions.events.models.requests.CreateRecurrenceSeriesRequest;
import com.functions.events.models.responses.CreateRecurrenceSeriesResponse;
import com.functions.events.models.responses.UpdateRecurrenceTemplateResponse.Warning;
import com.functions.events.repositories.CustomEventLinksRepository;
import com.functions.events.repositories.EventCollectionsRepository;
import com.functions.firebase.services.FirebaseService;
import com.functions.global.exceptions.AuthorizationException;
import com.functions.global.models.AuthContext;
import com.google.api.gax.rpc.NotFoundException;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreException;
import com.google.cloud.firestore.FirestoreOptions;

public class RecurrenceSeriesCreateIntegrationTest {
    private static final String PROJECT_ID = "recurrence-series-create-test";
    private static final String ID = "series-1";
    private static final String OWNER = "organiser-1";
    private static final String OTHER_OWNER = "organiser-2";
    private static final String ACTIVE_PUBLIC = "RecurringEvents/Active/Public/" + ID;
    private static final String ACTIVE_PRIVATE = "RecurringEvents/Active/Private/" + ID;
    private static final List<String> SERIES_PATHS = List.of(ACTIVE_PUBLIC, ACTIVE_PRIVATE,
            "RecurringEvents/InActive/Public/" + ID, "RecurringEvents/InActive/Private/" + ID);
    private static final String PRIVATE_PROFILE = "Users/Active/Private/" + OWNER;
    private static final String OTHER_PROFILE = "Users/Active/Private/" + OTHER_OWNER;
    private static final String DUE = "2027-01-11";
    private static final String FUTURE = "2027-02-01";
    private static final String ZONE = "Australia/Sydney";
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2027-01-11T06:30:00Z"), ZoneOffset.UTC);

    private static Firestore db;
    private final Map<Class<?>, Object> previousHandles = new HashMap<>();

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
        clearEmulator(emulator, PROJECT_ID);
        for (Class<?> holder : List.of(FirebaseService.class, CustomEventLinksRepository.class,
                EventCollectionsRepository.class)) {
            previousHandles.put(holder, setStaticDb(holder, db));
        }
    }

    @After
    public void tearDown() throws Exception {
        for (var previous : previousHandles.entrySet()) {
            setStaticDb(previous.getKey(), previous.getValue());
        }
    }

    @Test
    public void createsPrivateSeriesAndOrganiserEntryTogetherWithLegacyFields() throws Exception {
        db.document(PRIVATE_PROFILE).set(Map.of("recurrenceTemplates", List.of("other-series"))).get();
        Map<String, Object> event = eventData(true);
        event.put("isActive", false);
        RecurrencePattern pattern = new RecurrencePattern(RecurrenceData.Frequency.FORTNIGHTLY, FUTURE, "2027-02-15");
        List<ReservedSlot> slots = List.of(new ReservedSlot("player@example.com", "Player", 2));

        CreateRecurrenceSeriesResponse response = handle(new CreateRecurrenceSeriesRequest(ID, event,
                List.of("2027-02-15", FUTURE), "19:00", ZONE, 2, false, slots, pattern), OWNER);

        DocumentSnapshot saved = snapshot(ACTIVE_PRIVATE);
        DocumentSnapshot profile = snapshot(PRIVATE_PROFILE);
        assertEquals(saved.getUpdateTime(), profile.getUpdateTime());
        assertEquals(List.of("other-series", ID), profile.get("recurrenceTemplates"));
        assertFalse(snapshot(ACTIVE_PUBLIC).exists());
        assertEquals(OWNER, saved.getString("eventData.organiserId"));
        assertEquals(true, saved.getBoolean("eventData.isActive"));
        assertEquals(true, saved.getBoolean("eventData.isPrivate"));
        assertEquals(Timestamp.parseTimestamp("2027-02-01T08:00:00Z"), saved.getTimestamp("eventData.startDate"));
        assertEquals(Timestamp.parseTimestamp("2027-02-01T10:00:00Z"), saved.getTimestamp("eventData.endDate"));
        assertEquals(Timestamp.parseTimestamp("2027-02-01T07:00:00Z"),
                saved.getTimestamp("eventData.registrationDeadline"));
        assertEquals(List.of(Timestamp.parseTimestamp("2027-02-01T08:00:00Z"),
                Timestamp.parseTimestamp("2027-02-15T08:00:00Z")), saved.get("recurrenceData.allRecurrences"));
        assertEquals(Map.of(), saved.get("recurrenceData.pastRecurrences"));
        assertEquals(Long.valueOf(2L), saved.getLong("recurrenceData.createDaysBefore"));
        assertEquals(false, saved.getBoolean("recurrenceData.recurrenceEnabled"));
        assertEquals("FORTNIGHTLY", saved.getString("recurrenceData.frequency"));
        assertEquals(Long.valueOf(1L), saved.getLong("recurrenceData.recurrenceAmount"));
        assertEquals(saved.get("schedule.reservedSlots"), saved.get("recurrenceData.reservedSlots"));
        assertEquals(Long.valueOf(1L), response.version());
        assertNull(response.warning());
        assertEquals(pattern, response.schedule().getLastPattern());
        assertEquals(slots, response.schedule().getReservedSlots());
        assertEquals(2, response.schedule().getDates().size());
        response.schedule().getDates().values().forEach(date -> {
            assertEquals(RecurrenceDateStatus.SCHEDULED, date.getStatus());
            assertNull(date.getEventId());
        });
    }

    @Test
    public void missingOrganiserProfileRollsBackTheSeriesWrite() throws Exception {
        try {
            handle(request(eventData(false), List.of(FUTURE), "19:00", ZONE), OWNER);
            fail("Saved a series without an organiser profile");
        } catch (FirestoreException expected) {
            assertTrue(expected.getCause() instanceof NotFoundException);
            assertNoSeries();
            assertFalse(snapshot(PRIVATE_PROFILE).exists());
        }
    }

    @Test
    public void publishesADueDateAndReturnsTheUpdatedSchedule() throws Exception {
        db.document(PRIVATE_PROFILE).set(Map.of()).get();
        db.document("Users/Active/Public/" + OWNER).set(Map.of()).get();
        Map<String, Object> event = eventData(false);
        event.put("organiserId", OWNER);

        CreateRecurrenceSeriesResponse response = handle(request(event, List.of(DUE, FUTURE), "19:00", ZONE), OWNER);

        assertEquals(ID, response.recurrenceTemplateId());
        assertEquals(Long.valueOf(2L), response.version());
        assertEquals(RecurrenceDateStatus.CREATED, response.schedule().getDates().get(DUE).getStatus());
        String eventId = response.schedule().getDates().get(DUE).getEventId();
        assertNotNull(eventId);
        DocumentSnapshot session = snapshot("Events/Active/Public/" + eventId);
        assertEquals(ID, session.getString("recurrenceTemplateId"));
        assertEquals(DUE, session.getString("recurrenceDate"));
        assertEquals(Timestamp.parseTimestamp("2027-01-11T08:00:00Z"), session.getTimestamp("startDate"));
        assertEquals(RecurrenceDateStatus.SCHEDULED, response.schedule().getDates().get(FUTURE).getStatus());
        assertEquals(List.of(ID), snapshot(PRIVATE_PROFILE).get("recurrenceTemplates"));
        assertNull(response.schedule().getLastPattern());
        assertEquals("WEEKLY", snapshot(ACTIVE_PUBLIC).getString("recurrenceData.frequency"));
    }

    @Test
    public void sameOwnerRetryPublishesAnInterruptedCreateOnlyOnce() throws Exception {
        db.document(PRIVATE_PROFILE).set(Map.of()).get();
        db.document("Users/Active/Public/" + OWNER).set(Map.of()).get();
        var request = new CreateRecurrenceSeriesRequest(ID, eventData(false), List.of(DUE), "19:00", ZONE,
                2, true, List.of(new ReservedSlot("player@example.com", "Player", 2)), null);
        RecurringEventsService.createRecurrenceSeries(request, OWNER, CLOCK);

        var recovered = handle(request, OWNER);
        var session = recovered.schedule().getDates().get(DUE);
        assertEquals(RecurrenceDateStatus.CREATED, session.getStatus());
        assertEquals(recovered, handle(request, OWNER));
        assertEquals(1, db.collection("Events/Active/Public").get().get().size());
        assertEquals(Long.valueOf(2), snapshot("EventsMetadata/" + session.getEventId()).getLong("completeTicketCount"));
        assertEquals(List.of(ID), snapshot(PRIVATE_PROFILE).get("recurrenceTemplates"));
    }

    @Test
    public void retryReportsAHoldWhenTheReservedTicketsAreUnavailable() throws Exception {
        db.document(PRIVATE_PROFILE).set(Map.of()).get();
        db.document("Users/Active/Public/" + OWNER).set(Map.of()).get();
        var request = new CreateRecurrenceSeriesRequest(ID, eventData(false), List.of(DUE), "19:00", ZONE,
                2, true, List.of(new ReservedSlot("player@example.com", "Player", 2)), null);
        RecurringEventsService.createRecurrenceSeries(request, OWNER, CLOCK);
        db.document(ACTIVE_PUBLIC).update("eventData.eventTicketTypes.general.vacancy", 1).get();

        var response = handle(request, OWNER);
        assertEquals(Warning.SERIES_HELD, response.warning());
        assertEquals(RecurrenceDateStatus.SCHEDULED, response.schedule().getDates().get(DUE).getStatus());
        assertTrue(db.collection("Events/Active/Public").get().get().isEmpty());
    }

    @Test
    public void sameOwnerRetryIgnoresMapOrderAndDoesNotRewriteTheSeries() throws Exception {
        db.document(PRIVATE_PROFILE).set(Map.of()).get();
        CreateRecurrenceSeriesResponse created = handle(request(eventData(false), List.of(FUTURE), "19:00", ZONE), OWNER);
        DocumentSnapshot saved = snapshot(ACTIVE_PUBLIC);
        DocumentSnapshot profile = snapshot(PRIVATE_PROFILE);

        var retry = handle(request(new TreeMap<>(eventData(false)), List.of(FUTURE), "19:00", ZONE), OWNER);

        assertEquals(created, retry);
        assertEquals(saved.getUpdateTime(), snapshot(ACTIVE_PUBLIC).getUpdateTime());
        assertEquals(profile.getUpdateTime(), snapshot(PRIVATE_PROFILE).getUpdateTime());
        assertFalse(snapshot(ACTIVE_PRIVATE).exists());
    }

    @Test
    public void changedRetryConflictsBeforePublishingOrWriting() throws Exception {
        db.document(PRIVATE_PROFILE).set(Map.of()).get();
        db.document("Users/Active/Public/" + OWNER).set(Map.of()).get();
        var request = request(eventData(false), List.of(DUE), "19:00", ZONE);
        RecurringEventsService.createRecurrenceSeries(request, OWNER, CLOCK);
        DocumentSnapshot saved = snapshot(ACTIVE_PUBLIC);
        DocumentSnapshot profile = snapshot(PRIVATE_PROFILE);

        for (var changed : List.of(request(eventData(true), List.of(DUE), "19:00", ZONE),
                request(eventData(false), List.of(FUTURE), "19:00", ZONE),
                request(eventData(false), List.of(DUE), "20:00", ZONE))) {
            try {
                handle(changed, OWNER);
                fail("Accepted a changed create request");
            } catch (RecurrenceTemplateConflictException expected) {
                assertEquals(ID, expected.getRecurrenceTemplateId());
            }
        }
        assertEquals(saved.getUpdateTime(), snapshot(ACTIVE_PUBLIC).getUpdateTime());
        assertEquals(profile.getUpdateTime(), snapshot(PRIVATE_PROFILE).getUpdateTime());
        assertTrue(db.collection("Events/Active/Public").get().get().isEmpty());
    }

    @Test
    public void anotherOrganiserGetsAConflictForAnyExistingPath() throws Exception {
        db.document(PRIVATE_PROFILE).set(Map.of()).get();
        db.document(OTHER_PROFILE).set(Map.of("recurrenceTemplates", List.of())).get();
        handle(request(eventData(false), List.of(FUTURE), "19:00", ZONE), OWNER);
        Map<String, Object> stored = snapshot(ACTIVE_PUBLIC).getData();
        db.document(ACTIVE_PUBLIC).delete().get();
        DocumentSnapshot otherProfile = snapshot(OTHER_PROFILE);

        for (String path : SERIES_PATHS) {
            Timestamp updateTime = db.document(path).set(stored).get().getUpdateTime();
            try {
                handle(request(eventData(false), List.of(FUTURE), "19:00", ZONE), OTHER_OWNER);
                fail("Reused a series ID at " + path);
            } catch (RecurrenceTemplateConflictException expected) {
                assertEquals(updateTime, snapshot(path).getUpdateTime());
                assertEquals(otherProfile.getUpdateTime(), snapshot(OTHER_PROFILE).getUpdateTime());
                for (String candidate : SERIES_PATHS) {
                    assertEquals(path.equals(candidate), snapshot(candidate).exists());
                }
            }
            db.document(path).delete().get();
        }
    }

    @Test
    public void concurrentIdenticalCreatesPublishOneSession() throws Exception {
        db.document(PRIVATE_PROFILE).set(Map.of()).get();
        db.document("Users/Active/Public/" + OWNER).set(Map.of()).get();
        var request = request(eventData(false), List.of(DUE, FUTURE), "19:00", ZONE);
        CyclicBarrier start = new CyclicBarrier(2);
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Callable<CreateRecurrenceSeriesResponse> create = () -> {
                start.await(5, TimeUnit.SECONDS);
                return handle(request, OWNER);
            };
            var first = threads.submit(create);
            var second = threads.submit(create);
            var session = first.get(40, TimeUnit.SECONDS).schedule().getDates().get(DUE);
            assertEquals(RecurrenceDateStatus.CREATED, session.getStatus());
            assertEquals(session, second.get(40, TimeUnit.SECONDS).schedule().getDates().get(DUE));
            assertEquals(1, db.collection("Events/Active/Public").get().get().size());
            assertEquals(List.of(ID), snapshot(PRIVATE_PROFILE).get("recurrenceTemplates"));
        } finally {
            threads.shutdownNow();
        }
    }

    @Test
    public void concurrentCreatesInDifferentPathsCommitOnlyOneSeries() throws Exception {
        db.document(PRIVATE_PROFILE).set(Map.of("recurrenceTemplates", List.of())).get();
        db.document(OTHER_PROFILE).set(Map.of("recurrenceTemplates", List.of())).get();
        CyclicBarrier start = new CyclicBarrier(2);
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> publicCreate = threads.submit(() -> tryConcurrentCreate(start, OWNER, false));
            Future<Boolean> privateCreate = threads.submit(() -> tryConcurrentCreate(start, OTHER_OWNER, true));
            boolean publicWon = publicCreate.get(40, TimeUnit.SECONDS);
            assertEquals(!publicWon, privateCreate.get(40, TimeUnit.SECONDS));
            assertEquals(publicWon, snapshot(ACTIVE_PUBLIC).exists());
            assertEquals(!publicWon, snapshot(ACTIVE_PRIVATE).exists());
            assertEquals(publicWon ? List.of(ID) : List.of(), snapshot(PRIVATE_PROFILE).get("recurrenceTemplates"));
            assertEquals(publicWon ? List.of() : List.of(ID), snapshot(OTHER_PROFILE).get("recurrenceTemplates"));
        } finally {
            threads.shutdownNow();
        }
    }

    @Test
    public void unreadableCopyStillBlocksTheId() throws Exception {
        db.document(PRIVATE_PROFILE).set(Map.of()).get();
        String path = SERIES_PATHS.get(3);
        Timestamp updateTime = db.document(path).set(Map.of("eventData", "invalid")).get().getUpdateTime();

        try {
            handle(request(eventData(false), List.of(FUTURE), "19:00", ZONE), OWNER);
            fail("Reused the ID of an unreadable series");
        } catch (RecurrenceTemplateConflictException expected) {
            assertEquals(updateTime, snapshot(path).getUpdateTime());
            assertFalse(snapshot(ACTIVE_PUBLIC).exists());
            assertNull(snapshot(PRIVATE_PROFILE).get("recurrenceTemplates"));
        }
    }

    @Test
    public void rejectsInvalidZoneAndPastOrEndedDatesWithoutWriting() throws Exception {
        db.document(PRIVATE_PROFILE).set(Map.of()).get();
        assertRejected(request(eventData(false), List.of(FUTURE), "19:00", "Australia/Invalid"));
        assertRejected(request(eventData(false), List.of(FUTURE), "19:00", "+11:00"));
        assertRejected(request(eventData(false), List.of("2027-01-10"), "19:00", ZONE));
        assertRejected(request(eventData(false), List.of(DUE), "15:30", ZONE));
    }

    @Test
    public void createsAnOngoingSessionWithClosedRegistration() throws Exception {
        db.document(PRIVATE_PROFILE).set(Map.of()).get();
        db.document("Users/Active/Public/" + OWNER).set(Map.of()).get();
        CreateRecurrenceSeriesResponse response = handle(request(eventData(false), List.of(DUE), "17:00", ZONE), OWNER);

        assertEquals(RecurrenceDateStatus.CREATED, response.schedule().getDates().get(DUE).getStatus());
    }

    @Test
    public void accepts99DatesAndRejects100WithoutWriting() throws Exception {
        db.document(PRIVATE_PROFILE).set(Map.of()).get();
        List<String> dates = IntStream.range(0, 100)
                .mapToObj(days -> LocalDate.parse(FUTURE).plusDays(days).toString()).toList();
        assertRejected(request(eventData(false), dates, "19:00", ZONE));

        CreateRecurrenceSeriesResponse response = handle(request(eventData(false), dates.subList(0, 99), "19:00", ZONE), OWNER);
        assertEquals(99, response.schedule().getDates().size());
    }

    @Test
    public void rejectsSpoofedOrganiserWithoutWriting() throws Exception {
        db.document(PRIVATE_PROFILE).set(Map.of()).get();
        db.document(OTHER_PROFILE).set(Map.of()).get();
        Map<String, Object> event = eventData(false);
        event.put("organiserId", OTHER_OWNER);

        try {
            handle(request(event, List.of(FUTURE), "19:00", ZONE), OWNER);
            fail("Accepted a client-supplied owner");
        } catch (AuthorizationException expected) {
            assertNoSeries();
            assertNull(snapshot(PRIVATE_PROFILE).get("recurrenceTemplates"));
            assertNull(snapshot(OTHER_PROFILE).get("recurrenceTemplates"));
        }
    }

    @Test
    public void rejectsInvalidTimeDateTicketTypesAndReservationsWithoutWriting() throws Exception {
        db.document(PRIVATE_PROFILE).set(Map.of()).get();
        assertRejected(request(eventData(false), List.of(FUTURE), "24:00", ZONE));
        assertRejected(request(eventData(false), List.of("2027-02-30"), "19:00", ZONE));
        assertRejected(new CreateRecurrenceSeriesRequest(ID, eventData(false), List.of(FUTURE), "19:00", ZONE,
                366, true, List.of(), null));
        assertRejected(new CreateRecurrenceSeriesRequest(ID, eventData(false), List.of(FUTURE), "19:00", ZONE,
                2, true, List.of(new ReservedSlot("player@example.com", "Player", 0)), null));
        Map<String, Object> event = eventData(false);
        event.put("eventTicketTypes", Map.of("general", Map.of("id", "general", "name", "General Admission",
                "price", 1000.5, "capacity", 10, "vacancy", 10)));
        assertRejected(request(event, List.of(FUTURE), "19:00", ZONE));
        event.put("eventTicketTypes", Map.of("general", Map.of("id", "general", "name", "General Admission")));
        assertRejected(request(event, List.of(FUTURE), "19:00", ZONE));
    }

    private static void assertRejected(CreateRecurrenceSeriesRequest request) throws Exception {
        try {
            handle(request, OWNER);
            fail("Saved invalid series data");
        } catch (IllegalArgumentException expected) {
            assertNoSeries();
            assertNull(snapshot(PRIVATE_PROFILE).get("recurrenceTemplates"));
        }
    }

    private static boolean tryConcurrentCreate(CyclicBarrier start, String uid, boolean isPrivate) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        try {
            handle(request(eventData(isPrivate), List.of(FUTURE), "19:00", ZONE), uid);
            return true;
        } catch (RecurrenceTemplateConflictException expected) {
            return false;
        }
    }

    private static void assertNoSeries() throws Exception {
        for (String path : SERIES_PATHS) {
            assertFalse(snapshot(path).exists());
        }
    }

    private static CreateRecurrenceSeriesResponse handle(CreateRecurrenceSeriesRequest request, String uid) throws Exception {
        return new CreateRecurrenceSeriesHandler() {
            @Override
            protected Clock clock() {
                return CLOCK;
            }
        }.handle(request, AuthContext.authenticated(uid));
    }

    private static CreateRecurrenceSeriesRequest request(Map<String, Object> event, List<String> dates, String startTime,
            String zone) {
        return new CreateRecurrenceSeriesRequest(ID, event, dates, startTime, zone, 2, true, List.of(), null);
    }

    private static DocumentSnapshot snapshot(String path) throws Exception {
        return db.document(path).get().get();
    }

    private static Map<String, Object> eventData(boolean isPrivate) {
        return new HashMap<>(Map.of("name", "Weekly social", "isPrivate", isPrivate,
                "startDate", "2027-02-01T07:00:00Z", "endDate", "2027-02-01T09:00:00Z",
                "registrationDeadline", "2027-02-01T06:00:00Z", "eventTicketTypes", Map.of("general",
                        Map.of("id", "general", "name", "General Admission", "price", 1000, "capacity", 10, "vacancy", 10))));
    }
}
