package com.functions.emails;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.functions.emails.EmailService.EventReminderVariables;
import com.functions.emails.EmailService.ReminderPurchaser;
import com.functions.firebase.services.FirebaseService.CollectionPaths;
import com.google.api.core.ApiFutures;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.QueryDocumentSnapshot;
import com.google.cloud.firestore.QuerySnapshot;

public class EmailReminderTest {

    private Logger serviceJulLogger;
    private CapturingLogHandler logHandler;

    @Before
    public void setUp() {
        serviceJulLogger = Logger.getLogger(EmailService.class.getName());
        logHandler = new CapturingLogHandler();
        serviceJulLogger.addHandler(logHandler);
    }

    @After
    public void tearDown() {
        if (serviceJulLogger != null && logHandler != null) {
            serviceJulLogger.removeHandler(logHandler);
        }
    }

    @Test
    public void sendsRemindersForActivePublicAndPrivateEventsStartingTomorrow() throws Exception {
        LocalDate tomorrow = LocalDate.of(2026, 12, 2);
        // 2026-12-02 18:00 AEDT (+11) = 2026-12-02T07:00:00Z
        Timestamp tomorrowStart = timestampOf("2026-12-02T07:00:00Z");
        Timestamp tomorrowEnd = timestampOf("2026-12-02T09:00:00Z");
        // 2026-12-01 18:00 AEDT (+11) = 2026-12-01T07:00:00Z (today, should skip)
        Timestamp todayStart = timestampOf("2026-12-01T07:00:00Z");

        QueryDocumentSnapshot pubTomorrow = mockQueryDoc("pub-1", Map.of(
                "name", "Tuesday Volleyball",
                "location", "Sydney Olympic Park",
                "startDate", tomorrowStart,
                "endDate", tomorrowEnd));
        QueryDocumentSnapshot pubToday = mockQueryDoc("pub-today", Map.of(
                "name", "Today Event",
                "location", "CBD",
                "startDate", todayStart,
                "endDate", tomorrowStart));
        QueryDocumentSnapshot privTomorrow = mockQueryDoc("priv-1", Map.of(
                "name", "Private Futsal",
                "location", "Alexandria",
                "startDate", tomorrowStart,
                "endDate", tomorrowEnd));

        Map<String, DocumentSnapshot> metadataDocs = Map.of(
                "pub-1", mockDoc(true, Map.of("orderIds", List.of("ord-1", "ord-2", "ord-3"))),
                "priv-1", mockDoc(true, Map.of("orderIds", List.of("ord-4"))));
        Map<String, DocumentSnapshot> orderDocs = Map.of(
                "ord-1", mockDoc(true, Map.of(
                        "status", "APPROVED",
                        "email", "bob@example.com",
                        "fullName", "  Charlie  ",
                        "tickets", List.of("t-1"))),
                "ord-2", mockDoc(true, Map.of(
                        "status", "APPROVED",
                        "email", "bob@example.com",
                        "fullName", "Alice",
                        "tickets", List.of("t-2"))),
                "ord-3", mockDoc(true, Map.of(
                        "status", "APPROVED",
                        "email", "amy@example.com",
                        "fullName", "   ",
                        "tickets", List.of("t-3"))),
                "ord-4", mockDoc(true, Map.of(
                        "status", "APPROVED",
                        "email", "dan@example.com",
                        "fullName", "Dan",
                        "tickets", List.of("t-4"))));
        Map<String, DocumentSnapshot> ticketDocs = Map.of(
                "t-1", mockDoc(true, Map.of("eventId", "pub-1", "status", "APPROVED")),
                "t-2", mockDoc(true, Map.of("eventId", "pub-1", "status", "APPROVED")),
                "t-3", mockDoc(true, Map.of("eventId", "pub-1", "status", "APPROVED")),
                "t-4", mockDoc(true, Map.of("eventId", "priv-1", "status", "APPROVED")));

        Firestore db = mockFirestore(
                List.of(pubTomorrow, pubToday),
                List.of(privTomorrow),
                metadataDocs,
                orderDocs,
                ticketDocs);

        List<SentEmail> sentEmails = new ArrayList<>();
        List<Long> sleeps = new ArrayList<>();

        EmailService.sendUpcomingEventReminders(
                db,
                tomorrow,
                (templateId, email, variables) -> {
                    sentEmails.add(new SentEmail(templateId, email, variables));
                    return new HttpResponseResult(200, "OK", "{\"success\":true}");
                },
                sleeps::add);

        assertEquals(3, sentEmails.size());
        assertEquals(List.of(300L, 300L, 300L), sleeps);

        // Public event attendees sorted by email: amy@example.com, then bob@example.com
        SentEmail first = sentEmails.get(0);
        assertEquals("cm5dwlbsj034sasyzg1w6sg39", first.templateId());
        assertEquals("amy@example.com", first.email());
        assertEquals(Map.of(
                "name", "amy@example.com",
                "eventName", "Tuesday Volleyball",
                "eventId", "pub-1",
                "startDate", "12/02/2026, 18:00",
                "endDate", "12/02/2026, 20:00",
                "location", "Sydney Olympic Park"), first.variables());

        SentEmail second = sentEmails.get(1);
        assertEquals("bob@example.com", second.email());
        assertEquals("Alice and Charlie", second.variables().get("name"));
        assertEquals("pub-1", second.variables().get("eventId"));

        // Private event processed after public events
        SentEmail third = sentEmails.get(2);
        assertEquals("dan@example.com", third.email());
        assertEquals("Dan", third.variables().get("name"));
        assertEquals("priv-1", third.variables().get("eventId"));
        assertEquals("Private Futsal", third.variables().get("eventName"));
        assertEquals("Alexandria", third.variables().get("location"));
    }

    @Test
    public void matchesSydneyTimezoneBoundariesAcrossAedtAndAest() throws Exception {
        // Summer AEDT (UTC+11): 2026-12-01T13:30:00Z is 2026-12-02 00:30 AEDT
        LocalDate summerTomorrow = LocalDate.of(2026, 12, 2);
        QueryDocumentSnapshot aedtJustAfterMidnight = mockQueryDoc("aedt-in", Map.of(
                "name", "AEDT Event",
                "location", "Beach",
                "startDate", timestampOf("2026-12-01T13:30:00Z"),
                "endDate", timestampOf("2026-12-01T15:30:00Z")));
        QueryDocumentSnapshot aedtJustBeforeMidnight = mockQueryDoc("aedt-out", Map.of(
                "name", "Previous Day AEDT",
                "location", "Beach",
                "startDate", timestampOf("2026-12-01T12:30:00Z"),
                "endDate", timestampOf("2026-12-01T14:30:00Z")));

        Firestore summerDb = mockFirestore(
                List.of(aedtJustAfterMidnight, aedtJustBeforeMidnight),
                List.of(),
                Map.of("aedt-in", mockDoc(false, Map.of())),
                Map.of(),
                Map.of());

        List<EventReminderVariables> summerEvents = EmailService.getActiveEventsStartingTomorrow(
                summerDb, summerTomorrow, CollectionPaths.PUBLIC);
        assertEquals(1, summerEvents.size());
        assertEquals("aedt-in", summerEvents.get(0).eventId());
        assertEquals("12/02/2026, 00:30", summerEvents.get(0).startDate());
        assertEquals("12/02/2026, 02:30", summerEvents.get(0).endDate());

        // Winter AEST (UTC+10): 2026-07-01T14:15:00Z is 2026-07-02 00:15 AEST
        LocalDate winterTomorrow = LocalDate.of(2026, 7, 2);
        QueryDocumentSnapshot aestJustAfterMidnight = mockQueryDoc("aest-in", Map.of(
                "name", "AEST Event",
                "location", "Court",
                "startDate", timestampOf("2026-07-01T14:15:00Z"),
                "endDate", timestampOf("2026-07-01T16:15:00Z")));
        QueryDocumentSnapshot aestJustBeforeMidnight = mockQueryDoc("aest-out", Map.of(
                "name", "Previous Day AEST",
                "location", "Court",
                "startDate", timestampOf("2026-07-01T13:45:00Z"),
                "endDate", timestampOf("2026-07-01T15:45:00Z")));

        Firestore winterDb = mockFirestore(
                List.of(aestJustAfterMidnight, aestJustBeforeMidnight),
                List.of(),
                Map.of("aest-in", mockDoc(false, Map.of())),
                Map.of(),
                Map.of());

        List<EventReminderVariables> winterEvents = EmailService.getActiveEventsStartingTomorrow(
                winterDb, winterTomorrow, CollectionPaths.PUBLIC);
        assertEquals(1, winterEvents.size());
        assertEquals("aest-in", winterEvents.get(0).eventId());
        assertEquals("07/02/2026, 00:15", winterEvents.get(0).startDate());
        assertEquals("07/02/2026, 02:15", winterEvents.get(0).endDate());
    }

    @Test
    public void skipsEventsWithMissingOrInvalidDatesAndDefaultsMissingNameAndLocation() throws Exception {
        LocalDate tomorrow = LocalDate.of(2026, 12, 2);
        Timestamp tomorrowStart = timestampOf("2026-12-02T07:00:00Z");
        Timestamp tomorrowEnd = timestampOf("2026-12-02T08:00:00Z");

        QueryDocumentSnapshot missingStart = mockQueryDoc("missing-start", Map.of("name", "No Start"));
        QueryDocumentSnapshot invalidStart = mockQueryDoc("invalid-start", Map.of("startDate", "not-a-timestamp"));
        QueryDocumentSnapshot missingEnd = mockQueryDoc("missing-end", Map.of("startDate", tomorrowStart));
        QueryDocumentSnapshot invalidEnd = mockQueryDoc("invalid-end", Map.of(
                "startDate", tomorrowStart,
                "endDate", 12345L));
        QueryDocumentSnapshot minimalValid = mockQueryDoc("minimal-valid", Map.of(
                "startDate", tomorrowStart,
                "endDate", tomorrowEnd));

        Firestore db = mockFirestore(
                List.of(missingStart, invalidStart, missingEnd, invalidEnd, minimalValid),
                List.of(),
                Map.of("minimal-valid", mockDoc(false, Map.of())),
                Map.of(),
                Map.of());

        List<EventReminderVariables> events = EmailService.getActiveEventsStartingTomorrow(
                db, tomorrow, CollectionPaths.PUBLIC);

        assertEquals(1, events.size());
        assertEquals("minimal-valid", events.get(0).eventId());
        assertEquals("", events.get(0).eventName());
        assertEquals("", events.get(0).location());
        assertTrue(logHandler.hasMessage(Level.WARNING, "Event missing-start is missing startDate, skipping"));
        assertTrue(logHandler.hasMessage(Level.SEVERE, "Failed to get timestamp for event invalid-start"));
        assertTrue(logHandler.hasMessage(Level.WARNING, "Event missing-end is missing endDate, skipping"));
        assertTrue(logHandler.hasMessage(Level.SEVERE, "Failed to format dates for event invalid-end"));
    }

    @Test
    public void filtersPurchasersByApprovedOrdersAndTicketsAndDeduplicatesNames() {
        Map<String, Object> orderWithoutStatus = new HashMap<>();
        orderWithoutStatus.put("email", "nostatus@example.com");
        orderWithoutStatus.put("fullName", "No Status");
        orderWithoutStatus.put("tickets", List.of("t-valid"));

        Map<String, Object> orderNullName = new HashMap<>();
        orderNullName.put("status", "APPROVED");
        orderNullName.put("email", "noname@example.com");
        orderNullName.put("fullName", null);
        orderNullName.put("tickets", List.of("t-noname"));

        Map<String, Object> orderMissingEmail = new HashMap<>();
        orderMissingEmail.put("status", "APPROVED");
        orderMissingEmail.put("email", "");
        orderMissingEmail.put("fullName", "No Email");
        orderMissingEmail.put("tickets", List.of("t-noemail"));

        Map<String, DocumentSnapshot> metadataDocs = Map.of(
                "ev-1", mockDoc(true, Map.of("orderIds", List.of(
                        "missing-order",
                        "pending-order",
                        "no-status-order",
                        "no-tickets-order",
                        "wrong-event-ticket-order",
                        "pending-ticket-order",
                        "missing-ticket-order",
                        "missing-email-order",
                        "dup-1",
                        "dup-2",
                        "null-name-order"))));

        Map<String, DocumentSnapshot> orderDocs = new HashMap<>();
        orderDocs.put("missing-order", mockDoc(false, Map.of()));
        orderDocs.put("pending-order", mockDoc(true, Map.of(
                "status", "PENDING",
                "email", "pending@example.com",
                "fullName", "Pending",
                "tickets", List.of("t-valid"))));
        orderDocs.put("no-status-order", mockDoc(true, orderWithoutStatus));
        orderDocs.put("no-tickets-order", mockDoc(true, Map.of(
                "status", "APPROVED",
                "email", "notickets@example.com",
                "fullName", "No Tickets",
                "tickets", List.of())));
        orderDocs.put("wrong-event-ticket-order", mockDoc(true, Map.of(
                "status", "APPROVED",
                "email", "wrongevent@example.com",
                "fullName", "Wrong Event",
                "tickets", List.of("t-other-event"))));
        orderDocs.put("pending-ticket-order", mockDoc(true, Map.of(
                "status", "APPROVED",
                "email", "pendingticket@example.com",
                "fullName", "Pending Ticket",
                "tickets", List.of("t-pending"))));
        orderDocs.put("missing-ticket-order", mockDoc(true, Map.of(
                "status", "APPROVED",
                "email", "missingticket@example.com",
                "fullName", "Missing Ticket",
                "tickets", List.of("t-missing"))));
        orderDocs.put("missing-email-order", mockDoc(true, orderMissingEmail));
        orderDocs.put("dup-1", mockDoc(true, Map.of(
                "status", "APPROVED",
                "email", "same@example.com",
                "fullName", "Sam",
                "tickets", List.of("t-dup-1"))));
        orderDocs.put("dup-2", mockDoc(true, Map.of(
                "status", "APPROVED",
                "email", "same@example.com",
                "fullName", "  Sam  ",
                "tickets", List.of("t-dup-2"))));
        orderDocs.put("null-name-order", mockDoc(true, orderNullName));

        Map<String, DocumentSnapshot> ticketDocs = Map.of(
                "t-valid", mockDoc(true, Map.of("eventId", "ev-1", "status", "APPROVED")),
                "t-other-event", mockDoc(true, Map.of("eventId", "ev-other", "status", "APPROVED")),
                "t-pending", mockDoc(true, Map.of("eventId", "ev-1", "status", "PENDING")),
                "t-missing", mockDoc(false, Map.of()),
                "t-noemail", mockDoc(true, Map.of("eventId", "ev-1", "status", "APPROVED")),
                "t-dup-1", mockDoc(true, Map.of("eventId", "ev-1", "status", "APPROVED")),
                "t-dup-2", mockDoc(true, Map.of("eventId", "ev-1", "status", "APPROVED")),
                "t-noname", mockDoc(true, Map.of("eventId", "ev-1", "status", "APPROVED")));

        Firestore db = mockFirestore(List.of(), List.of(), metadataDocs, orderDocs, ticketDocs);

        List<ReminderPurchaser> purchasers = EmailService.getPurchasers(db, "ev-1");

        assertEquals(2, purchasers.size());
        assertEquals("noname@example.com", purchasers.get(0).email());
        assertEquals(List.of("noname@example.com"), purchasers.get(0).names());
        assertEquals("same@example.com", purchasers.get(1).email());
        assertEquals(List.of("Sam"), purchasers.get(1).names());
        assertTrue(logHandler.hasMessage(Level.WARNING,
                "Order missing while collecting reminder attendees. eventId=ev-1 orderId=missing-order"));
        assertTrue(logHandler.hasMessage(Level.WARNING,
                "Ticket missing while collecting reminder attendees. eventId=ev-1 ticketId=t-missing"));
    }

    @Test
    public void getPurchasersReturnsEmptyListWhenMetadataReadThrows() {
        Firestore db = mock(Firestore.class);
        CollectionReference metadataCol = mock(CollectionReference.class);
        DocumentReference docRef = mock(DocumentReference.class);
        when(db.collection(CollectionPaths.EVENTS_METADATA)).thenReturn(metadataCol);
        when(metadataCol.document("ev-err")).thenReturn(docRef);
        when(docRef.get()).thenReturn(ApiFutures.immediateFailedFuture(new RuntimeException("boom")));

        List<ReminderPurchaser> purchasers = EmailService.getPurchasers(db, "ev-err");

        assertTrue(purchasers.isEmpty());
        assertTrue(logHandler.hasMessage(Level.SEVERE, "Error getting event details. eventId=ev-err"));
    }

    @Test
    public void retriesOnceAfterOneSecondOnRateLimit429AndLogsSuccess() throws Exception {
        List<Long> sleeps = new ArrayList<>();
        int[] attempts = { 0 };

        EmailService.sendEventReminderEmail(
                "user@example.com",
                "User",
                "Volleyball",
                "ev-429",
                "12/02/2026, 18:00",
                "12/02/2026, 20:00",
                "Park",
                (templateId, email, variables) -> {
                    attempts[0]++;
                    if (attempts[0] == 1) {
                        return new HttpResponseResult(429, "Too Many Requests", "{\"message\":\"rate limited\"}");
                    }
                    return new HttpResponseResult(200, "OK", "{\"success\":true}");
                },
                sleeps::add);

        assertEquals(2, attempts[0]);
        assertEquals(List.of(1000L, 300L), sleeps);
        assertTrue(logHandler.hasMessage(Level.INFO, "We got rate limited, retrying after 1 second. eventId=ev-429"));
        assertTrue(logHandler.hasMessage(Level.INFO,
                "Successfully sent event reminder for eventId=ev-429 to user@example.com"));
        assertFalse(logHandler.hasLevel(Level.SEVERE));
    }

    @Test
    public void retriesOnlyOnceWhen429PersistsAndLogsError() throws Exception {
        List<Long> sleeps = new ArrayList<>();
        int[] attempts = { 0 };

        EmailService.sendEventReminderEmail(
                "user@example.com",
                "User",
                "Volleyball",
                "ev-429-fail",
                "12/02/2026, 18:00",
                "12/02/2026, 20:00",
                "Park",
                (templateId, email, variables) -> {
                    attempts[0]++;
                    return new HttpResponseResult(429, "Too Many Requests", "{\"message\":\"still limited\"}");
                },
                sleeps::add);

        assertEquals(2, attempts[0]);
        assertEquals(List.of(1000L, 300L), sleeps);
        assertTrue(logHandler.hasMessage(Level.SEVERE,
                "Failed to send event reminder for eventId=ev-429-fail, body={\"message\":\"still limited\"}"));
    }

    @Test
    public void logsWarningFor400InvalidEmailAndErrorForOtherFailures() throws Exception {
        List<Long> sleeps = new ArrayList<>();
        int[] attempts = { 0 };

        // 400 with error.path == "email" -> WARNING, no retry
        EmailService.sendEventReminderEmail(
                "bad-email",
                "User",
                "Volleyball",
                "ev-bad-email",
                "12/02/2026, 18:00",
                "12/02/2026, 20:00",
                "Park",
                (templateId, email, variables) -> {
                    attempts[0]++;
                    return new HttpResponseResult(
                            400,
                            "Bad Request",
                            "{\"success\":false,\"error\":{\"path\":\"email\",\"message\":\"Invalid email\"}}");
                },
                sleeps::add);

        assertEquals(1, attempts[0]);
        assertEquals(List.of(300L), sleeps);
        assertTrue(logHandler.hasMessage(Level.WARNING, "Failed to send event reminder for eventId=ev-bad-email"));
        assertFalse(logHandler.hasLevel(Level.SEVERE));

        // 400 with different path -> SEVERE
        logHandler.clear();
        EmailService.sendEventReminderEmail(
                "user@example.com",
                "User",
                "Volleyball",
                "ev-other-400",
                "12/02/2026, 18:00",
                "12/02/2026, 20:00",
                "Park",
                (templateId, email, variables) -> new HttpResponseResult(
                        400,
                        "Bad Request",
                        "{\"success\":false,\"error\":{\"path\":\"transactionalId\"}}"),
                sleeps::add);
        assertTrue(logHandler.hasMessage(Level.SEVERE, "Failed to send event reminder for eventId=ev-other-400"));

        // Non-JSON / non-object bodies must not throw and must log SEVERE
        assertFalse(EmailService.isInvalidEmailResponse(400, "not-json"));
        assertFalse(EmailService.isInvalidEmailResponse(400, "[]"));
        assertFalse(EmailService.isInvalidEmailResponse(400, "{\"error\":\"email\"}"));
        assertFalse(EmailService.isInvalidEmailResponse(500, "{\"error\":{\"path\":\"email\"}}"));
        assertTrue(EmailService.isInvalidEmailResponse(400, "{\"error\":{\"path\":\"email\"}}"));
    }

    private static Timestamp timestampOf(String isoInstant) {
        Instant instant = Instant.parse(isoInstant);
        return Timestamp.ofTimeSecondsAndNanos(instant.getEpochSecond(), instant.getNano());
    }

    private static QueryDocumentSnapshot mockQueryDoc(String id, Map<String, Object> fields) {
        QueryDocumentSnapshot doc = mock(QueryDocumentSnapshot.class);
        when(doc.getId()).thenReturn(id);
        when(doc.exists()).thenReturn(true);
        for (Map.Entry<String, Object> entry : fields.entrySet()) {
            when(doc.get(entry.getKey())).thenReturn(entry.getValue());
        }
        return doc;
    }

    private static DocumentSnapshot mockDoc(boolean exists, Map<String, Object> fields) {
        DocumentSnapshot doc = mock(DocumentSnapshot.class);
        when(doc.exists()).thenReturn(exists);
        for (Map.Entry<String, Object> entry : fields.entrySet()) {
            when(doc.get(entry.getKey())).thenReturn(entry.getValue());
        }
        return doc;
    }

    private static Firestore mockFirestore(
            List<QueryDocumentSnapshot> publicEvents,
            List<QueryDocumentSnapshot> privateEvents,
            Map<String, DocumentSnapshot> metadataDocs,
            Map<String, DocumentSnapshot> orderDocs,
            Map<String, DocumentSnapshot> ticketDocs) {
        Firestore db = mock(Firestore.class);

        CollectionReference eventsCol = mock(CollectionReference.class);
        DocumentReference activeDoc = mock(DocumentReference.class);
        CollectionReference publicCol = mock(CollectionReference.class);
        CollectionReference privateCol = mock(CollectionReference.class);
        QuerySnapshot publicQuery = mock(QuerySnapshot.class);
        QuerySnapshot privateQuery = mock(QuerySnapshot.class);

        when(db.collection(CollectionPaths.EVENTS)).thenReturn(eventsCol);
        when(eventsCol.document(CollectionPaths.ACTIVE)).thenReturn(activeDoc);
        when(activeDoc.collection(CollectionPaths.PUBLIC)).thenReturn(publicCol);
        when(activeDoc.collection(CollectionPaths.PRIVATE)).thenReturn(privateCol);
        when(publicCol.get()).thenReturn(ApiFutures.immediateFuture(publicQuery));
        when(privateCol.get()).thenReturn(ApiFutures.immediateFuture(privateQuery));
        when(publicQuery.getDocuments()).thenReturn(publicEvents);
        when(privateQuery.getDocuments()).thenReturn(privateEvents);

        stubRootCollection(db, CollectionPaths.EVENTS_METADATA, metadataDocs);
        stubRootCollection(db, CollectionPaths.ORDERS, orderDocs);
        stubRootCollection(db, CollectionPaths.TICKETS, ticketDocs);

        return db;
    }

    private static void stubRootCollection(
            Firestore db,
            String collectionPath,
            Map<String, DocumentSnapshot> docs) {
        CollectionReference collection = mock(CollectionReference.class);
        when(db.collection(collectionPath)).thenReturn(collection);
        for (Map.Entry<String, DocumentSnapshot> entry : docs.entrySet()) {
            DocumentReference docRef = mock(DocumentReference.class);
            when(collection.document(entry.getKey())).thenReturn(docRef);
            when(docRef.get()).thenReturn(ApiFutures.immediateFuture(entry.getValue()));
        }
    }

    private record SentEmail(String templateId, String email, Map<String, String> variables) {
    }

    private static final class CapturingLogHandler extends Handler {
        private final List<LogRecord> records = new ArrayList<>();

        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }

        void clear() {
            records.clear();
        }

        boolean hasMessage(Level level, String substring) {
            return records.stream().anyMatch(record -> record.getLevel().equals(level)
                    && record.getMessage() != null
                    && record.getMessage().contains(substring));
        }

        boolean hasLevel(Level level) {
            return records.stream().anyMatch(record -> record.getLevel().equals(level));
        }
    }
}
