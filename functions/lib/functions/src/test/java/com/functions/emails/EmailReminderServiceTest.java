package com.functions.emails;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import com.fasterxml.jackson.databind.JsonNode;
import com.functions.firebase.services.FirebaseService;
import com.functions.utils.JavaUtils;
import com.google.api.core.ApiFutures;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.QueryDocumentSnapshot;
import com.google.cloud.firestore.QuerySnapshot;

public class EmailReminderServiceTest {
    private static final LocalDate TOMORROW = LocalDate.of(2026, 1, 15);
    private static final String START = "2026-01-15T08:00:00Z";
    private static final String END = "2026-01-15T10:30:00Z";

    private final Map<String, Map<String, Map<String, Object>>> collections = new HashMap<>();
    private final List<String> sentBodies = new ArrayList<>();
    private final List<HttpResponseResult> responses = new ArrayList<>();
    private final List<Long> sleeps = new ArrayList<>();
    private final List<LogRecord> logs = new ArrayList<>();
    private final Logger serviceLogger = Logger.getLogger(EmailReminderService.class.getName());
    private MockedStatic<FirebaseService> firebaseService;
    private MockedStatic<EmailClient> emailClient;
    private MockedStatic<EmailReminderService> reminderService;
    private Handler logHandler;

    @Before
    public void setUp() {
        for (String name : List.of("Events/Active/Public", "Events/Active/Private", "EventsMetadata", "Orders",
                "Tickets")) {
            collections.put(name, new TreeMap<>());
        }
        Firestore db = mock(Firestore.class);
        when(db.collection(anyString())).thenAnswer(call -> collection(call.getArgument(0)));
        firebaseService = mockStatic(FirebaseService.class);
        firebaseService.when(FirebaseService::getFirestore).thenReturn(db);

        emailClient = mockStatic(EmailClient.class);
        emailClient.when(() -> EmailClient.sendLoopsRequestOnce(anyString())).thenAnswer(call -> {
            sentBodies.add(call.getArgument(0));
            return responses.isEmpty() ? new HttpResponseResult(200, "{}") : responses.remove(0);
        });

        reminderService = mockStatic(EmailReminderService.class, CALLS_REAL_METHODS);
        reminderService.when(() -> EmailReminderService.sleep(anyLong())).thenAnswer(call -> {
            sleeps.add(call.getArgument(0));
            return null;
        });

        logHandler = new Handler() {
            @Override
            public void publish(LogRecord logRecord) {
                logs.add(logRecord);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        serviceLogger.addHandler(logHandler);
    }

    @After
    public void tearDown() {
        serviceLogger.removeHandler(logHandler);
        reminderService.close();
        emailClient.close();
        firebaseService.close();
    }

    @Test
    public void tomorrowFollowsTheSydneyCalendarAcrossDaylightSaving() {
        assertEquals(LocalDate.of(2026, 1, 16), EmailReminderService.getTomorrow(Instant.parse("2026-01-15T01:00:00Z")));
        assertEquals(LocalDate.of(2026, 1, 17), EmailReminderService.getTomorrow(Instant.parse("2026-01-15T13:00:00Z")));
        assertEquals(LocalDate.of(2026, 4, 5), EmailReminderService.getTomorrow(Instant.parse("2026-04-04T01:00:00Z")));
        assertEquals(LocalDate.of(2026, 10, 4), EmailReminderService.getTomorrow(Instant.parse("2026-10-03T02:00:00Z")));
    }

    @Test
    public void sendsPublicThenPrivateEventsWithTheLoopsTemplateVariables() throws Exception {
        addEvent("Private", "event-b", START, END);
        addEvent("Public", "event-a", START, END);
        addOrder("event-a", "order-1", "a@example.com", "李 Ana");
        addOrder("event-b", "order-2", "b@example.com", "Bo");

        EmailReminderService.sendEmailReminders(TOMORROW);

        assertEquals(List.of("event-a", "event-b"), sentVariables("eventId"));
        assertEquals(JavaUtils.objectMapper.readTree("{\"transactionalId\":\"cm5dwlbsj034sasyzg1w6sg39\","
                + "\"email\":\"a@example.com\",\"dataVariables\":{\"name\":\"李 Ana\",\"eventName\":\"Social\","
                + "\"eventId\":\"event-a\",\"startDate\":\"01/15/2026, 19:00\",\"endDate\":\"01/15/2026, 21:30\","
                + "\"location\":\"Gym\"}}"), JavaUtils.objectMapper.readTree(sentBodies.get(0)));
        assertEquals(List.of(300L, 300L), sleeps);
    }

    @Test
    public void selectsEventsByTheirSydneyStartDate() throws Exception {
        addEvent("Public", "before-midnight", "2026-01-14T12:59:59Z", END);
        addEvent("Public", "first-minute", "2026-01-14T13:00:00Z", END);
        addEvent("Public", "last-minute", "2026-01-15T12:59:59Z", END);
        addEvent("Public", "next-midnight", "2026-01-15T13:00:00Z", END);
        for (String eventId : List.of("before-midnight", "first-minute", "last-minute", "next-midnight")) {
            addOrder(eventId, "order-" + eventId, "a@example.com", "Ana");
        }

        EmailReminderService.sendEmailReminders(TOMORROW);

        assertEquals(List.of("first-minute", "last-minute"), sentVariables("eventId"));
    }

    @Test
    public void skipsEventsWithMissingOrInvalidDates() throws Exception {
        addEvent("Public", "valid", START, END);
        for (String field : List.of("startDate", "endDate")) {
            addEvent("Public", "no-" + field, START, END).remove(field);
            addEvent("Public", "text-" + field, START, END).put(field, "2026-01-15");
            addOrder("no-" + field, "order-no-" + field, "a@example.com", "Ana");
            addOrder("text-" + field, "order-text-" + field, "a@example.com", "Ana");
        }
        addOrder("valid", "order-valid", "a@example.com", "Ana");

        EmailReminderService.sendEmailReminders(TOMORROW);

        assertEquals(List.of("valid"), sentVariables("eventId"));
    }

    @Test
    public void sendsMissingEventFieldsAsEmptyTextAndNullFieldsAsNull() throws Exception {
        Map<String, Object> event = addEvent("Public", "event-a", START, END);
        event.remove("name");
        event.put("location", null);
        addOrder("event-a", "order-1", "a@example.com", "Ana");

        EmailReminderService.sendEmailReminders(TOMORROW);

        JsonNode variables = JavaUtils.objectMapper.readTree(sentBodies.get(0)).get("dataVariables");
        assertEquals("", variables.get("eventName").textValue());
        assertTrue(variables.get("location").isNull());
    }

    @Test
    public void sendsOneEmailForEachAddressWithSortedUniqueNames() throws Exception {
        addEvent("Public", "event-a", START, END);
        addOrder("event-a", "order-1", "z@example.com", "Zoe");
        addOrder("event-a", "order-2", "a@example.com", "Bo");
        addOrder("event-a", "order-3", "a@example.com", " Ana ");
        addOrder("event-a", "order-4", "a@example.com", "Ana");
        addOrder("event-a", "order-5", "c@example.com", "  ");

        EmailReminderService.sendEmailReminders(TOMORROW);

        assertEquals(List.of("Ana and Bo", "c@example.com", "Zoe"), sentVariables("name"));
    }

    @Test
    public void excludesOrdersWithoutAnApprovedTicketForTheEvent() throws Exception {
        addEvent("Public", "event-a", START, END);
        addOrder("event-a", "pending", "pending@example.com", "P").put("status", "PENDING");
        addOrder("event-a", "no-status", "no-status@example.com", "N").remove("status");
        addOrder("event-a", "no-email", "", "E");
        addOrder("event-a", "no-tickets", "no-tickets@example.com", "T").put("tickets", null);
        addOrder("event-a", "missing-ticket", "missing-ticket@example.com", "M").put("tickets", List.of("absent"));
        addOrder("event-a", "rejected-ticket", "rejected@example.com", "R");
        collections.get("Tickets").get("ticket-rejected-ticket").put("status", "REJECTED");
        addOrder("event-a", "other-event", "other@example.com", "O");
        collections.get("Tickets").get("ticket-other-event").put("eventId", "event-b");
        addOrder("event-a", "missing-order", "missing@example.com", "G");
        collections.get("Orders").remove("missing-order");
        addOrder("event-a", "valid", "valid@example.com", "Valid");

        EmailReminderService.sendEmailReminders(TOMORROW);

        assertEquals(List.of("Valid"), sentVariables("name"));
    }

    @Test
    public void purchaserReadFailureSkipsOnlyThatEvent() throws Exception {
        addEvent("Public", "event-a", START, END);
        addEvent("Public", "event-b", START, END);
        addEvent("Public", "no-metadata", START, END);
        addOrder("event-a", "order-1", "a@example.com", "Ana");
        addOrder("event-a", "order-2", "b@example.com", "Bo").put("fullName", 5L);
        addOrder("event-b", "order-3", "c@example.com", "Cat");

        EmailReminderService.sendEmailReminders(TOMORROW);

        assertEquals(List.of("event-b"), sentVariables("eventId"));
    }

    @Test
    public void retriesOnceAfterARateLimit() throws Exception {
        addSingleReminder();
        responses.add(new HttpResponseResult(429, "slow down"));

        EmailReminderService.sendEmailReminders(TOMORROW);

        assertEquals(2, sentBodies.size());
        assertEquals(sentBodies.get(0), sentBodies.get(1));
        assertEquals(List.of(1000L, 300L), sleeps);
        assertTrue(hasLog(Level.INFO, "Successfully sent event reminder for eventId=event-a"));
    }

    @Test
    public void doesNotRetryASecondRateLimit() throws Exception {
        addSingleReminder();
        responses.add(new HttpResponseResult(429, ""));
        responses.add(new HttpResponseResult(429, ""));

        EmailReminderService.sendEmailReminders(TOMORROW);

        assertEquals(2, sentBodies.size());
        assertTrue(hasLog(Level.SEVERE, "Failed to send event reminder for eventId=event-a"));
    }

    @Test
    public void logsOnlyAnInvalidAddressAsAWarningAndContinues() throws Exception {
        assertFailureLevel(Level.WARNING, 400, "{\"error\":{\"path\":\"email\"}}");
        assertFailureLevel(Level.SEVERE, 400, "{\"error\":{\"path\":\"name\"}}");
        assertFailureLevel(Level.SEVERE, 400, "{\"error\":\"email\"}");
        assertFailureLevel(Level.SEVERE, 400, "not json");
        assertFailureLevel(Level.SEVERE, 500, "{\"error\":{\"path\":\"email\"}}");
        assertFailureLevel(Level.SEVERE, 201, "{}");
    }

    @Test
    public void requestFailureStopsTheRun() throws Exception {
        addSingleReminder();
        addOrder("event-a", "order-2", "b@example.com", "Bo");
        emailClient.when(() -> EmailClient.sendLoopsRequestOnce(any())).thenAnswer(call -> {
            sentBodies.add(call.getArgument(0));
            throw new IOException("connection reset");
        });

        try {
            EmailReminderService.sendEmailReminders(TOMORROW);
            fail("Expected the request failure to propagate");
        } catch (IOException expected) {
            assertEquals(1, sentBodies.size());
        }
    }

    private void assertFailureLevel(Level level, int status, String body) throws Exception {
        collections.values().forEach(Map::clear);
        logs.clear();
        sentBodies.clear();
        addSingleReminder();
        addOrder("event-a", "order-2", "b@example.com", "Bo");
        responses.add(new HttpResponseResult(status, body));

        EmailReminderService.sendEmailReminders(TOMORROW);

        assertEquals(List.of("Ana", "Bo"), sentVariables("name"));
        assertTrue(body, hasLog(level, "Failed to send event reminder for eventId=event-a, body=" + body));
    }

    private void addSingleReminder() {
        addEvent("Public", "event-a", START, END);
        addOrder("event-a", "order-1", "a@example.com", "Ana");
    }

    private Map<String, Object> addEvent(String visibility, String eventId, String start, String end) {
        Map<String, Object> event = new HashMap<>(Map.of(
                "name", "Social",
                "location", "Gym",
                "startDate", Timestamp.parseTimestamp(start),
                "endDate", Timestamp.parseTimestamp(end)));
        collections.get("Events/Active/" + visibility).put(eventId, event);
        return event;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> addOrder(String eventId, String orderId, String email, String name) {
        Map<String, Object> metadata = collections.get("EventsMetadata")
                .computeIfAbsent(eventId, key -> new HashMap<>(Map.of("orderIds", new ArrayList<String>())));
        ((List<String>) metadata.get("orderIds")).add(orderId);
        collections.get("Tickets").put("ticket-" + orderId,
                new HashMap<>(Map.of("eventId", eventId, "status", "APPROVED")));
        Map<String, Object> order = new HashMap<>(Map.of(
                "email", email,
                "fullName", name,
                "status", "APPROVED",
                "tickets", List.of("ticket-" + orderId)));
        collections.get("Orders").put(orderId, order);
        return order;
    }

    private List<String> sentVariables(String field) throws IOException {
        List<String> values = new ArrayList<>();
        for (String body : sentBodies) {
            values.add(JavaUtils.objectMapper.readTree(body).get("dataVariables").get(field).textValue());
        }
        return values;
    }

    private boolean hasLog(Level level, String message) {
        SimpleFormatter formatter = new SimpleFormatter();
        return logs.stream().anyMatch(
                entry -> entry.getLevel().equals(level) && formatter.formatMessage(entry).contains(message));
    }

    private CollectionReference collection(String name) {
        Map<String, Map<String, Object>> documents = collections.get(name);
        List<QueryDocumentSnapshot> snapshots = new ArrayList<>();
        documents.forEach((id, data) -> {
            QueryDocumentSnapshot snapshot = mock(QueryDocumentSnapshot.class);
            when(snapshot.getId()).thenReturn(id);
            when(snapshot.getData()).thenReturn(data);
            snapshots.add(snapshot);
        });
        QuerySnapshot query = mock(QuerySnapshot.class);
        when(query.getDocuments()).thenReturn(snapshots);
        CollectionReference collection = mock(CollectionReference.class);
        when(collection.get()).thenReturn(ApiFutures.immediateFuture(query));
        when(collection.document(anyString())).thenAnswer(call -> document(documents.get(call.getArgument(0))));
        return collection;
    }

    private DocumentReference document(Map<String, Object> data) {
        DocumentSnapshot snapshot = mock(DocumentSnapshot.class);
        when(snapshot.exists()).thenReturn(data != null);
        if (data != null) {
            when(snapshot.get(anyString())).thenAnswer(call -> data.get(call.<String>getArgument(0)));
            when(snapshot.getString(anyString())).thenAnswer(call -> (String) data.get(call.<String>getArgument(0)));
        }
        DocumentReference reference = mock(DocumentReference.class);
        when(reference.get()).thenReturn(ApiFutures.immediateFuture(snapshot));
        return reference;
    }
}
