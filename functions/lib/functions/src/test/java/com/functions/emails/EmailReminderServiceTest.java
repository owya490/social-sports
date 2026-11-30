package com.functions.emails;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import com.functions.events.models.EventMetadata;
import com.functions.events.repositories.EventsRepository;
import com.functions.tickets.models.Order;
import com.functions.tickets.models.OrderAndTicketStatus;
import com.functions.tickets.models.Ticket;
import com.functions.tickets.repositories.OrdersRepository;
import com.functions.tickets.repositories.TicketsRepository;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.QueryDocumentSnapshot;

public class EmailReminderServiceTest {
    private static final LocalDate DATE = LocalDate.of(2026, 1, 15);

    private final List<String> emails = new ArrayList<>();
    private final List<Map<String, String>> variables = new ArrayList<>();
    private final List<HttpResponseResult> responses = new ArrayList<>();
    private final List<Level> problems = new ArrayList<>();
    private final Logger serviceLogger = Logger.getLogger(EmailReminderService.class.getName());
    private final Handler logHandler = new Handler() {
        @Override
        public void publish(LogRecord logRecord) {
            if (logRecord.getLevel().intValue() >= Level.WARNING.intValue()) {
                problems.add(logRecord.getLevel());
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };
    private MockedStatic<EventsRepository> events;
    private MockedStatic<OrdersRepository> orders;
    private MockedStatic<TicketsRepository> tickets;
    private MockedStatic<EmailClient> emailClient;

    @Before
    public void setUp() {
        events = mockStatic(EventsRepository.class);
        orders = mockStatic(OrdersRepository.class);
        tickets = mockStatic(TicketsRepository.class);
        emailClient = mockStatic(EmailClient.class);
        emailClient.when(() -> EmailClient.sendEmailWithLoops(any(), any(), any())).thenAnswer(call -> {
            assertEquals("cm5dwlbsj034sasyzg1w6sg39", call.getArgument(0));
            emails.add(call.getArgument(1));
            variables.add(call.getArgument(2));
            return responses.isEmpty() ? new HttpResponseResult(200, "OK") : responses.remove(0);
        });
        serviceLogger.addHandler(logHandler);
    }

    @After
    public void tearDown() {
        serviceLogger.removeHandler(logHandler);
        emailClient.close();
        tickets.close();
        orders.close();
        events.close();
    }

    @Test
    public void selectsTheSydneyDayAcrossDaylightSaving() throws Exception {
        EmailReminderService.sendEmailReminders(LocalDate.of(2026, 10, 4));
        EmailReminderService.sendEmailReminders(LocalDate.of(2026, 4, 5));

        for (String visibility : List.of("Public", "Private")) {
            events.verify(() -> EventsRepository.getActiveEventsStartingBetween(visibility,
                    Timestamp.parseTimestamp("2026-10-03T14:00:00Z"),
                    Timestamp.parseTimestamp("2026-10-04T13:00:00Z")));
            events.verify(() -> EventsRepository.getActiveEventsStartingBetween(visibility,
                    Timestamp.parseTimestamp("2026-04-04T13:00:00Z"),
                    Timestamp.parseTimestamp("2026-04-05T14:00:00Z")));
        }
    }

    @Test
    public void sendsPublicAndPrivateEventsWithTheTemplateVariables() throws Exception {
        addEvents("Public", event("event-a", "Social"));
        addEvents("Private", event("event-b", null));
        addOrders("event-a", order("a@example.com", "Ana"));
        addOrders("event-b", order("b@example.com", "Bo"));

        EmailReminderService.sendEmailReminders(DATE);

        assertEquals(Map.of("name", "Ana", "eventName", "Social", "eventId", "event-a", "location", "Gym",
                "startDate", "01/15/2026, 19:00", "endDate", "01/15/2026, 21:30"), variables.get(0));
        assertEquals("", variables.get(1).get("eventName"));
        assertEquals(List.of("a@example.com", "b@example.com"), emails);
    }

    @Test
    public void sendsOneEmailForEachAddressWithSortedUniqueNames() throws Exception {
        addEvents("Public", event("event-a", "Social"));
        addOrders("event-a", order("z@example.com", null), order("a@example.com", "Bo"),
                order("a@example.com", " Ana "), order("a@example.com", "Ana"));

        EmailReminderService.sendEmailReminders(DATE);

        assertEquals(List.of("a@example.com", "z@example.com"), emails);
        assertEquals("Ana and Bo", variables.get(0).get("name"));
        assertEquals("z@example.com", variables.get(1).get("name"));
    }

    @Test
    public void excludesOrdersWithoutAnEmailOrAnApprovedTicketForTheEvent() throws Exception {
        Order pending = order("pending@example.com", "P");
        pending.setStatus(OrderAndTicketStatus.PENDING);
        Order rejectedTicket = order("rejected@example.com", "R");
        Order otherEvent = order("other@example.com", "O");
        addEvents("Public", event("event-a", "Social"));
        addOrders("event-a", pending, rejectedTicket, otherEvent, order("", "E"), order(null, "N"));
        addTicket(rejectedTicket, "event-a", OrderAndTicketStatus.REJECTED);
        addTicket(otherEvent, "event-b", OrderAndTicketStatus.APPROVED);

        EmailReminderService.sendEmailReminders(DATE);

        assertEquals(List.of(), emails);
    }

    @Test
    public void aMalformedEventDoesNotStopTheOtherEvents() throws Exception {
        QueryDocumentSnapshot malformed = event("event-a", "Social");
        when(malformed.getTimestamp("endDate")).thenReturn(null);
        addEvents("Public", malformed, event("event-b", "Social"));
        addOrders("event-a", order("a@example.com", "Ana"));
        addOrders("event-b", order("b@example.com", "Bo"));

        EmailReminderService.sendEmailReminders(DATE);

        assertEquals(List.of("b@example.com"), emails);
        assertEquals(List.of(Level.SEVERE), problems);
    }

    @Test
    public void retriesARateLimitOnce() throws Exception {
        addTwoReminders();
        responses.add(new HttpResponseResult(429, ""));
        responses.add(new HttpResponseResult(429, ""));

        EmailReminderService.sendEmailReminders(DATE);

        assertEquals(List.of("a@example.com", "a@example.com", "b@example.com"), emails);
        assertEquals(List.of(Level.SEVERE), problems);
    }

    @Test
    public void logsOnlyAnInvalidAddressAsAWarningAndContinues() throws Exception {
        addTwoReminders();
        responses.add(new HttpResponseResult(400, "{\"error\":{\"path\":\"email\"}}"));
        responses.add(new HttpResponseResult(400, "not json"));

        EmailReminderService.sendEmailReminders(DATE);

        assertEquals(List.of("a@example.com", "b@example.com"), emails);
        assertEquals(List.of(Level.WARNING, Level.SEVERE), problems);
    }

    @Test
    public void aFailedRequestStopsTheRun() throws Exception {
        addTwoReminders();
        emailClient.when(() -> EmailClient.sendEmailWithLoops(any(), any(), any()))
                .thenThrow(new IOException("connection reset"));

        try {
            EmailReminderService.sendEmailReminders(DATE);
            fail("Expected the request failure to propagate");
        } catch (IOException expected) {
            emailClient.verify(() -> EmailClient.sendEmailWithLoops(any(), any(), any()));
        }
    }

    private void addTwoReminders() {
        addEvents("Public", event("event-a", "Social"));
        addOrders("event-a", order("a@example.com", "Ana"), order("b@example.com", "Bo"));
    }

    private void addEvents(String visibility, QueryDocumentSnapshot... snapshots) {
        events.when(() -> EventsRepository.getActiveEventsStartingBetween(
                eq(visibility), any(), any())).thenReturn(List.of(snapshots));
    }

    private QueryDocumentSnapshot event(String eventId, String name) {
        QueryDocumentSnapshot event = mock(QueryDocumentSnapshot.class);
        when(event.getId()).thenReturn(eventId);
        when(event.get("name")).thenReturn(name);
        when(event.get("location")).thenReturn("Gym");
        when(event.getTimestamp("startDate")).thenReturn(Timestamp.parseTimestamp("2026-01-15T08:00:00Z"));
        when(event.getTimestamp("endDate")).thenReturn(Timestamp.parseTimestamp("2026-01-15T10:30:00Z"));
        return event;
    }

    private void addOrders(String eventId, Order... eventOrders) {
        EventMetadata metadata = new EventMetadata();
        metadata.setOrderIds(List.of("orders-" + eventId));
        events.when(() -> EventsRepository.getEventMetadataById(eventId)).thenReturn(Optional.of(metadata));
        orders.when(() -> OrdersRepository.getOrdersByIds(List.of("orders-" + eventId)))
                .thenReturn(List.of(eventOrders));
        for (Order order : eventOrders) {
            addTicket(order, eventId, OrderAndTicketStatus.APPROVED);
        }
    }

    private void addTicket(Order order, String eventId, OrderAndTicketStatus status) {
        Ticket ticket = new Ticket();
        ticket.setEventId(eventId);
        ticket.setStatus(status);
        tickets.when(() -> TicketsRepository.getTicketsByIds(order.getTickets())).thenReturn(List.of(ticket));
    }

    private Order order(String email, String name) {
        Order order = new Order();
        order.setEmail(email);
        order.setFullName(name);
        order.setTickets(List.of("ticket-" + email + "-" + name));
        return order;
    }
}
