package com.functions.events.services;

import static com.functions.events.services.RecurringEventsIntegrationTest.clearEmulator;
import static com.functions.events.services.RecurringEventsIntegrationTest.setStaticDb;
import static com.functions.events.models.responses.DeleteRecurrenceSessionResponse.ALREADY_DELETED;
import static com.functions.events.models.responses.DeleteRecurrenceSessionResponse.DELETED;
import static com.functions.events.models.responses.DeleteRecurrenceSessionResponse.EMAIL_INCOMPLETE;
import static com.functions.events.models.responses.DeleteRecurrenceSessionResponse.EMAIL_REVIEW_REQUIRED;
import static com.functions.events.models.responses.DeleteRecurrenceSessionResponse.ORDINARY_EVENT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import com.functions.emails.EmailService;
import com.functions.events.exceptions.RecurrenceTemplateConflictException;
import com.functions.events.models.responses.DeleteRecurrenceSessionResponse;
import com.functions.firebase.services.FirebaseService;
import com.functions.global.exceptions.AuthorizationException;
import com.functions.global.exceptions.NotFoundException;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreOptions;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.UserRecord;

public class RecurrenceSessionDeleteIntegrationTest {
    private static final String PROJECT_ID = "recurrence-session-delete-test";
    private static final String OWNER = "organiser-1";
    private static final String SERIES_ID = "series-1";
    private static final String EVENT_ID = "event-1";
    private static final String NEXT_ID = "event-2";
    private static final String EVENT = "Events/Active/Public/" + EVENT_ID;
    private static final String NEXT = "Events/Active/Private/" + NEXT_ID;
    private static final String ARCHIVE = "DeletedEvents/" + EVENT_ID;
    private static final String PENDING = ARCHIVE + "/notifications/cancellation";
    private static final String SERIES = "RecurringEvents/Active/Public/" + SERIES_ID;
    private static final String PRIVATE_USER = "Users/Active/Private/" + OWNER;
    private static final String PUBLIC_USER = "Users/Active/Public/" + OWNER;
    private static final String METADATA = "EventsMetadata/" + EVENT_ID;
    private static final String LINK = "CustomLinks/Events/" + OWNER + "/link";
    private static final String DATE = "2027-01-04";
    private static final String NEXT_DATE = "2027-01-11";
    private static final String KEY = DATE + " 19:00:00 GMT+11";
    private static final String NEXT_KEY = NEXT_DATE + " 19:00:00 GMT+11";
    private static final Timestamp START = Timestamp.parseTimestamp(DATE + "T08:00:00Z");
    private static final Timestamp NEXT_START = Timestamp.parseTimestamp(NEXT_DATE + "T08:00:00Z");
    private static final Instant NOW = Instant.parse("2027-01-03T01:02:03.123456Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static Firestore db;
    private final Map<Class<?>, Object> previousHandles = new HashMap<>();
    private MockedStatic<FirebaseAuth> authFactory;
    private MockedStatic<EmailService> emails;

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
        previousHandles.put(FirebaseService.class, setStaticDb(FirebaseService.class, db));
        authFactory = mockStatic(FirebaseAuth.class);
        FirebaseAuth auth = mock(FirebaseAuth.class);
        UserRecord user = mock(UserRecord.class);
        authFactory.when(FirebaseAuth::getInstance).thenReturn(auth);
        when(auth.getUser(OWNER)).thenReturn(user);
        when(user.getEmail()).thenReturn("login@example.com");
        emails = mockStatic(EmailService.class);
        emails.when(() -> EmailService.sendRecurrenceSessionDeleteEmails(EVENT_ID, OWNER, db.document(PENDING))).thenReturn(DELETED);
        db.document(PRIVATE_USER).set(Map.of("recurrenceTemplates", List.of(SERIES_ID),
                "organiserEvents", List.of(EVENT_ID, NEXT_ID), "deletedEvents", List.of("old"),
                "contactInformation", Map.of("email", "contact@example.com"))).get();
        db.document(PUBLIC_USER).set(Map.of("publicUpcomingOrganiserEvents", List.of(EVENT_ID, NEXT_ID))).get();
        db.document(METADATA).set(Map.of("organiserId", OWNER, "orderIds", List.of(), "unknown", "keep")).get();
        db.document(LINK).set(Map.of("type", "recurring", "referenceId", SERIES_ID, "eventReference", EVENT_ID)).get();
    }

    @After
    public void tearDown() throws Exception {
        if (emails != null) {
            emails.close();
        }
        if (authFactory != null) {
            authFactory.close();
        }
        for (var previous : previousHandles.entrySet()) {
            setStaticDb(previous.getKey(), previous.getValue());
        }
    }

    @Test
    public void archivesSessionCancelsDateAndRepointsLink() throws Exception {
        seedEvent(OWNER, SERIES_ID);
        db.document(SERIES).set(series(OWNER, true)).get();
        db.document(NEXT).set(Map.of("startDate", NEXT_START)).get();
        Map<String, Object> expectedArchive = new HashMap<>(snapshot(EVENT).getData());
        expectedArchive.put("userEmail", "contact@example.com");
        expectedArchive.put("deletedAt", "2027-01-03T01:02:03.123Z");
        DocumentSnapshot metadata = snapshot(METADATA);
        emails.when(() -> EmailService.sendRecurrenceSessionDeleteEmails(EVENT_ID, OWNER, db.document(PENDING))).thenAnswer(call -> {
            assertTrue(snapshot(ARCHIVE).exists());
            assertFalse(snapshot(EVENT).exists());
            return DELETED;
        });

        assertEquals(DELETED, delete());

        assertEquals(expectedArchive, snapshot(ARCHIVE).getData());
        assertEquals("contact@example.com", snapshot(PENDING).getString("organiserEmail"));
        assertFalse(snapshot(EVENT).exists());
        assertEquals(List.of(NEXT_ID), snapshot(PRIVATE_USER).get("organiserEvents"));
        assertEquals(List.of("old", EVENT_ID), snapshot(PRIVATE_USER).get("deletedEvents"));
        assertEquals(List.of(NEXT_ID), snapshot(PUBLIC_USER).get("publicUpcomingOrganiserEvents"));
        assertEquals(metadata.getUpdateTime(), snapshot(METADATA).getUpdateTime());
        DocumentSnapshot saved = snapshot(SERIES);
        assertEquals("CANCELLED", saved.getString("schedule.dates." + DATE + ".status"));
        assertEquals(EVENT_ID, saved.getString("schedule.dates." + DATE + ".eventId"));
        assertEquals(Long.valueOf(2L), saved.getLong("schedule.version"));
        assertEquals(List.of(NEXT_START), saved.get("recurrenceData.allRecurrences"));
        assertEquals(Map.of(NEXT_KEY, NEXT_ID), saved.get("recurrenceData.pastRecurrences"));
        assertEquals("keep", saved.getString("unknownTop"));
        assertEquals("keep", saved.getString("eventData.unknown"));
        assertEquals("keep", saved.getString("recurrenceData.unknown"));
        assertEquals(NEXT_ID, snapshot(LINK).getString("eventReference"));
        emails.verify(() -> EmailService.sendRecurrenceSessionDeleteEmails(EVENT_ID, OWNER, db.document(PENDING)));
    }

    @Test
    public void findsOldSessionWithoutBacklinkAndClearsLinkWithNoLiveTarget() throws Exception {
        seedEvent(OWNER, null);
        db.document(SERIES).set(series(OWNER, true)).get();
        db.document(PRIVATE_USER).update("contactInformation", Map.of()).get();
        db.document(PUBLIC_USER).update("publicUpcomingOrganiserEvents", List.of(NEXT_ID)).get();
        DocumentSnapshot publicUser = snapshot(PUBLIC_USER);

        assertEquals(DELETED, delete());

        assertEquals("CANCELLED", snapshot(SERIES).getString("schedule.dates." + DATE + ".status"));
        assertEquals("login@example.com", snapshot(ARCHIVE).getString("userEmail"));
        assertEquals("login@example.com", snapshot(PENDING).getString("organiserEmail"));
        assertNull(snapshot(LINK).getString("eventReference"));
        assertEquals(publicUser.getUpdateTime(), snapshot(PUBLIC_USER).getUpdateTime());
    }

    @Test
    public void ignoresBacklinkThatDoesNotNameTheSession() throws Exception {
        seedEvent(OWNER, "stale-series");
        db.document(SERIES).set(series(OWNER, true)).get();
        assertEquals(DELETED, delete());
    }

    @Test
    public void rejectsForgedBacklinkToAnotherOrganisersSeries() throws Exception {
        seedEvent(OWNER, SERIES_ID);
        db.document(SERIES).set(series("other-organiser", true)).get();
        db.document(PRIVATE_USER).update("recurrenceTemplates", List.of()).get();
        assertRejectedWithoutWrites(AuthorizationException.class);
    }

    @Test
    public void rejectsWrongEventOwner() throws Exception {
        seedEvent("other-organiser", SERIES_ID);
        db.document(SERIES).set(series(OWNER, true)).get();
        assertRejectedWithoutWrites(AuthorizationException.class);
    }

    @Test
    public void returnsOrdinaryOnlyForLiveEventsWithoutSeriesMembership() throws Exception {
        seedEvent(OWNER, SERIES_ID);
        db.document("RecurringEvents/InActive/Public/unrelated").set(Map.of(
                "eventData", Map.of("organiserId", OWNER, "startDate", "invalid"))).get();
        var before = updateTimes();
        assertEquals(ORDINARY_EVENT, delete());
        assertEquals(before, updateTimes());
        emails.verifyNoInteractions();
        db.document(EVENT).delete().get();
        assertRejectedWithoutWrites(NotFoundException.class);
    }

    @Test
    public void findsUnlistedSeriesWithoutBacklinkAndSkipsUnlinkedSiblings() throws Exception {
        seedEvent(OWNER, null);
        db.document(PRIVATE_USER).update("recurrenceTemplates", List.of("stale")).get();
        db.document(SERIES).set(series(OWNER, true)).get();
        db.document(LINK).delete().get();
        db.document(NEXT).set(Map.of("missingStartDate", true)).get();
        assertEquals(DELETED, delete());
        assertEquals("CANCELLED", snapshot(SERIES).getString("schedule.dates." + DATE + ".status"));
    }

    @Test
    public void rejectsUnconfirmedBacklinkAndDuplicateEventCopies() throws Exception {
        seedEvent(OWNER, SERIES_ID);
        db.document(SERIES).set(Map.of("eventData", Map.of("organiserId", OWNER))).get();
        assertRejectedWithoutWrites(RecurrenceTemplateConflictException.class);
        db.document(SERIES).set(series(OWNER, true)).get();
        db.document(ARCHIVE).set(snapshot(EVENT).getData()).get();
        assertRejectedWithoutWrites(RecurrenceTemplateConflictException.class);
    }

    @Test
    public void resolvesLinksAtReadTimeUsingActualStarts() throws Exception {
        seedEvent(OWNER, SERIES_ID);
        db.document(SERIES).set(series(OWNER, true)).get();
        db.document(SERIES).update("schedule.dates.2027-01-18", Map.of("status", "CREATED", "eventId", "moved")).get();
        db.document(NEXT).set(Map.of("startDate", NEXT_START)).get();
        db.document("Events/Active/Public/moved").set(Map.of("startDate", START)).get();
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenReturn(NOW);
        try (var firebase = mockStatic(FirebaseService.class)) {
            firebase.when(FirebaseService::getFirestore).thenReturn(db);
            firebase.when(() -> FirebaseService.createFirestoreTransaction(org.mockito.ArgumentMatchers.any()))
                    .thenAnswer(call -> {
                        when(clock.instant()).thenReturn(Instant.parse("2027-01-04T08:00:01Z"));
                        return call.callRealMethod();
                    });
            delete(clock);
        }
        assertEquals(NEXT_ID, snapshot(LINK).getString("eventReference"));
    }

    @Test
    public void rejectsHeldSeries() throws Exception {
        seedEvent(OWNER, SERIES_ID);
        db.document(SERIES).set(series(OWNER, true)).get();
        db.document(SERIES).update("recurrenceData.pastRecurrences",
                Map.of(KEY, EVENT_ID, NEXT_KEY, "event-created-by-old-cron")).get();
        assertRejectedWithoutWrites(RecurrenceTemplateConflictException.class);
    }

    @Test
    public void resumesArchivedSessionEmailsEvenWhenSeriesIsHeld() throws Exception {
        seedEvent(OWNER, SERIES_ID);
        db.document(SERIES).set(series(OWNER, true)).get();
        emails.when(() -> EmailService.sendRecurrenceSessionDeleteEmails(EVENT_ID, OWNER, db.document(PENDING)))
                .thenReturn(EMAIL_INCOMPLETE, DELETED);
        assertEquals(EMAIL_INCOMPLETE, delete());
        db.document(SERIES).update("recurrenceData.pastRecurrences",
                Map.of(NEXT_KEY, "event-created-by-old-cron")).get();
        var before = updateTimes();
        assertEquals(DELETED, delete(Clock.offset(CLOCK, Duration.ofMinutes(6))));
        assertEquals(before, updateTimes());
    }

    @Test
    public void concurrentDeletesCancelOnceAndStartOneSender() throws Exception {
        seedEvent(OWNER, SERIES_ID);
        db.document(SERIES).set(series(OWNER, true)).get();
        var start = new CyclicBarrier(2);
        var sends = new AtomicInteger();
        var threads = Executors.newFixedThreadPool(2);
        try {
            var first = threads.submit(() -> concurrentDelete(start, sends));
            var second = threads.submit(() -> concurrentDelete(start, sends));
            assertEquals(Set.of(DELETED, EMAIL_INCOMPLETE),
                    Set.of(first.get(40, TimeUnit.SECONDS), second.get(40, TimeUnit.SECONDS)));
            assertEquals(1, sends.get());
            assertEquals(Long.valueOf(2), snapshot(SERIES).getLong("schedule.version"));
            assertEquals("CANCELLED", snapshot(SERIES).getString("schedule.dates." + DATE + ".status"));
        } finally {
            threads.shutdownNow();
        }
    }

    private static DeleteRecurrenceSessionResponse concurrentDelete(CyclicBarrier start, AtomicInteger sends)
            throws Exception {
        try (var auth = mockStatic(FirebaseAuth.class); var mail = mockStatic(EmailService.class)) {
            FirebaseAuth firebase = mock(FirebaseAuth.class);
            auth.when(FirebaseAuth::getInstance).thenReturn(firebase);
            when(firebase.getUser(OWNER)).thenReturn(mock(UserRecord.class));
            mail.when(() -> EmailService.sendRecurrenceSessionDeleteEmails(EVENT_ID, OWNER, db.document(PENDING)))
                    .thenAnswer(call -> {
                        sends.incrementAndGet();
                        return DELETED;
                    });
            start.await(5, TimeUnit.SECONDS);
            return delete();
        }
    }

    @Test
    public void rejectsAmbiguousSeriesEvenWhenBacklinkMatches() throws Exception {
        seedEvent(OWNER, SERIES_ID);
        db.document(SERIES).set(series(OWNER, true)).get();
        String other = "RecurringEvents/InActive/Private/series-2";
        db.document(other).set(series(OWNER, true)).get();
        assertRejectedWithoutWrites(RecurrenceTemplateConflictException.class, other);
    }

    @Test
    public void rejectsSeveralDatesNamingTheEvent() throws Exception {
        seedEvent(OWNER, SERIES_ID);
        db.document(SERIES).set(series(OWNER, true)).get();
        db.document(SERIES).update("schedule.dates." + NEXT_DATE, Map.of("status", "CANCELLED", "eventId", EVENT_ID)).get();
        assertRejectedWithoutWrites(RecurrenceTemplateConflictException.class);
    }

    @Test
    public void rejectsASecondCopyOfTheMatchingSeries() throws Exception {
        seedEvent(OWNER, SERIES_ID);
        db.document(SERIES).set(series(OWNER, true)).get();
        String duplicate = "RecurringEvents/InActive/Private/" + SERIES_ID;
        db.document(duplicate).set(Map.of("eventData", Map.of("organiserId", OWNER))).get();
        assertRejectedWithoutWrites(RecurrenceTemplateConflictException.class, duplicate);
    }

    @Test
    public void ignoresMalformedUnrelatedSeriesDuringMembershipLookup() throws Exception {
        seedEvent(OWNER, null);
        db.document(SERIES).set(series(OWNER, true)).get();
        String unrelated = "RecurringEvents/Active/Public/unrelated";
        db.document(unrelated).set(Map.of("eventData", Map.of("organiserId", OWNER),
                "schedule", Map.of("version", "invalid", "dates", Map.of(DATE, Map.of("status", "unknown"))),
                "recurrenceData", Map.of("allRecurrences", "invalid", "pastRecurrences", Map.of(KEY, "other")))).get();
        Timestamp before = snapshot(unrelated).getUpdateTime();
        assertEquals(DELETED, delete());
        assertEquals(before, snapshot(unrelated).getUpdateTime());
    }

    @Test
    public void archivesSessionFromUnconvertedSeriesWithoutWritingSeriesOrLink() throws Exception {
        seedEvent(OWNER, null);
        db.document(SERIES).set(series(OWNER, false)).get();
        DocumentSnapshot series = snapshot(SERIES);
        DocumentSnapshot link = snapshot(LINK);

        assertEquals(DELETED, delete());

        assertTrue(snapshot(ARCHIVE).exists());
        assertFalse(snapshot(EVENT).exists());
        assertEquals(series.getUpdateTime(), snapshot(SERIES).getUpdateTime());
        assertEquals(link.getUpdateTime(), snapshot(LINK).getUpdateTime());
    }

    @Test
    public void deletesASessionOfAnUnconvertedSeriesThatHasTwoCopies() throws Exception {
        seedEvent(OWNER, SERIES_ID);
        db.document(SERIES).set(series(OWNER, false)).get();
        String duplicate = "RecurringEvents/InActive/Private/" + SERIES_ID;
        db.document(duplicate).set(series(OWNER, false)).get();
        Timestamp series = snapshot(SERIES).getUpdateTime();
        Timestamp copy = snapshot(duplicate).getUpdateTime();

        assertEquals(DELETED, delete());

        assertTrue(snapshot(ARCHIVE).exists());
        assertEquals(series, snapshot(SERIES).getUpdateTime());
        assertEquals(copy, snapshot(duplicate).getUpdateTime());
    }

    @Test
    public void skipsBadEntriesInTheOrganiserSeriesList() throws Exception {
        seedEvent(OWNER, null);
        db.document(SERIES).set(series(OWNER, true)).get();
        db.document(PRIVATE_USER).update("recurrenceTemplates", Arrays.asList(null, " ", 7, "a/b")).get();

        assertEquals(DELETED, delete());

        assertEquals("CANCELLED", snapshot(SERIES).getString("schedule.dates." + DATE + ".status"));
    }

    @Test
    public void ignoresAnOrganiserSeriesListThatIsNotAList() throws Exception {
        seedEvent(OWNER, null);
        db.document(PRIVATE_USER).update("recurrenceTemplates", "broken").get();

        assertEquals(ORDINARY_EVENT, delete());
    }

    @Test
    public void completedDeleteNeverResends() throws Exception {
        seedEvent(OWNER, SERIES_ID);
        db.document(SERIES).set(series(OWNER, true)).get();
        assertEquals(DELETED, delete());
        var before = updateTimes();
        emails.clearInvocations();
        assertEquals(EMAIL_INCOMPLETE, delete());
        assertEquals(EMAIL_REVIEW_REQUIRED, delete(Clock.offset(CLOCK, Duration.ofDays(1))));
        db.document(PENDING).update("reviewRequired", true).get();
        assertEquals(EMAIL_REVIEW_REQUIRED, delete(Clock.offset(CLOCK, Duration.ofMinutes(6))));
        db.document(PENDING).delete().get();
        assertEquals(ALREADY_DELETED, delete());
        assertEquals(before, updateTimes());
        emails.verifyNoInteractions();
    }

    @Test
    public void unconvertedDeleteResumesOnlyUnfinishedWorkAfterTimeout() throws Exception {
        seedEvent(OWNER, null);
        db.document(SERIES).set(series(OWNER, false)).get();
        emails.when(() -> EmailService.sendRecurrenceSessionDeleteEmails(EVENT_ID, OWNER, db.document(PENDING)))
                .thenReturn(EMAIL_INCOMPLETE, DELETED);
        assertEquals(EMAIL_INCOMPLETE, delete());
        db.document(SERIES).delete().get();
        var before = updateTimes();
        assertEquals(OWNER, snapshot(PENDING).getString("organiserId"));
        assertEquals(DELETED, delete(Clock.offset(CLOCK, Duration.ofMinutes(6))));
        assertEquals(before, updateTimes());
        db.document(PENDING).delete().get();
        emails.clearInvocations();
        assertEquals(ALREADY_DELETED, delete());
        emails.verifyNoInteractions();
    }

    private void assertRejectedWithoutWrites(Class<? extends Exception> expected, String... extra) throws Exception {
        Map<String, Timestamp> before = updateTimes(extra);
        try {
            delete();
            fail("Expected " + expected.getSimpleName());
        } catch (Exception e) {
            if (!expected.isInstance(e)) {
                throw e;
            }
        }
        assertEquals(before, updateTimes(extra));
        emails.verifyNoInteractions();
    }

    private static Map<String, Timestamp> updateTimes(String... extra) throws Exception {
        Map<String, Timestamp> times = new HashMap<>();
        for (String path : List.of(EVENT, ARCHIVE, SERIES, PRIVATE_USER, PUBLIC_USER, METADATA, LINK)) {
            times.put(path, snapshot(path).getUpdateTime());
        }
        for (String path : extra) {
            times.put(path, snapshot(path).getUpdateTime());
        }
        return times;
    }

    private static DeleteRecurrenceSessionResponse delete() throws Exception {
        return delete(CLOCK);
    }

    private static DeleteRecurrenceSessionResponse delete(Clock clock) throws Exception {
        return RecurringEventsService.deleteRecurrenceSession(EVENT_ID, OWNER, clock);
    }

    private static DocumentSnapshot snapshot(String path) throws Exception {
        return db.document(path).get().get();
    }

    private static void seedEvent(String owner, String backlink) throws Exception {
        Map<String, Object> event = new HashMap<>(Map.of("organiserId", owner, "isActive", true,
                "name", "Weekly social", "price", 1500, "startDate", START, "unknownEventField", List.of("keep")));
        if (backlink != null) {
            event.put("recurrenceTemplateId", backlink);
        }
        db.document(EVENT).set(event).get();
    }

    private static Map<String, Object> series(String owner, boolean converted) {
        var series = new HashMap<String, Object>();
        series.put("eventData", Map.of("organiserId", owner, "startDate", START, "unknown", "keep",
                "endDate", Timestamp.parseTimestamp(DATE + "T09:30:00Z"),
                "registrationDeadline", Timestamp.parseTimestamp(DATE + "T07:00:00Z")));
        series.put("recurrenceData", Map.of("allRecurrences", List.of(START, NEXT_START),
                "pastRecurrences", Map.of(KEY, EVENT_ID, NEXT_KEY, NEXT_ID), "unknown", "keep"));
        series.put("unknownTop", "keep");
        if (converted) {
            series.put("schedule", Map.of("dates", Map.of(
                    DATE, Map.of("status", "CREATED", "eventId", EVENT_ID),
                    NEXT_DATE, Map.of("status", "CREATED", "eventId", NEXT_ID)),
                    "startTime", "19:00", "timeZone", "Australia/Sydney", "createDaysBefore", 2L, "version", 1L));
        }
        return series;
    }
}
