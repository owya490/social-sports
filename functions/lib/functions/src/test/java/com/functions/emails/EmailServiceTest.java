package com.functions.emails;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.functions.firebase.services.FirebaseService;
import com.functions.global.handlers.Global;
import com.google.api.core.ApiFutures;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.Test;

public class EmailServiceTest {
    private static final String EVENT_ID = "event-1";
    private static final String OWNER = "organiser-1";
    private static final String CONTACT = "contact@example.com";
    private static final String FALLBACK = "login@example.com";
    private static final String ORGANISER_TEMPLATE = EmailTemplateType.DELETE_EVENT_ORGANISER.templateId;
    private static final String ATTENDEE_TEMPLATE = EmailTemplateType.DELETE_EVENT_ATTENDEE.templateId;
    private static final Instant NOW = Instant.parse("2027-01-03T01:02:03Z");

    @Test
    public void walletVariablesUseLoopsLinkNamesOnlyWhenConfigured() {
        String orderId = "order12345678";
        String orderLink = "https://example.org/order/" + orderId;
        try (var env = mockStatic(Global.class)) {
            env.when(() -> Global.getEnv("PROJECT_NAME")).thenReturn("socialsports-44162");
            assertTrue(EmailService.buildWalletVariables(orderId, orderLink).isEmpty());

            env.when(() -> Global.getEnv("WALLET_LINK_SIGNING_SECRET")).thenReturn(UUID.randomUUID().toString());
            var variables = EmailService.buildWalletVariables(orderId, orderLink);
            assertEquals(Set.of("orderLink", "appleWalletLink", "googleWalletLink"), variables.keySet());
            assertTrue(variables.get("orderLink").startsWith(orderLink + "#wallet="));
            assertTrue(variables.get("appleWalletLink").endsWith("&platform=apple"));
            assertTrue(variables.get("googleWalletLink").endsWith("&platform=google"));
        }
    }

    @Test
    public void deleteEmailsUseApprovedOrdersAndTicketsAndAggregateAttendeeNoticesByEmail() {
        Firestore db = mock(Firestore.class, RETURNS_DEEP_STUBS);
        seedDeletedEvent(db, true, CONTACT);
        seedDeleteMetadata(db, List.of("first", "second", "pending", "anonymous", "missing"));

        String buyer = "buyer@example.com";
        seedOrder(db, "first", "APPROVED", "Zoë", buyer, List.of("first-ticket", "wrong-event", "unapproved", "missing"));
        seedOrder(db, "second", "APPROVED", "", buyer, List.of("second-ticket", "third-ticket"));
        seedOrder(db, "pending", "PENDING", "Other", "other@example.com", List.of("unpaid"));
        seedOrder(db, "anonymous", "APPROVED", null, null, List.of("no-email-ticket"));
        stubRead(db, "Orders", "missing", false);
        stubRead(db, "Tickets", "missing", false);
        for (String id : List.of("first-ticket", "second-ticket", "third-ticket", "no-email-ticket")) {
            seedTicket(db, id, EVENT_ID, "APPROVED");
        }
        seedTicket(db, "wrong-event", "other-event", "APPROVED");
        seedTicket(db, "unapproved", EVENT_ID, "PENDING");

        try (var firebase = mockStatic(FirebaseService.class); var client = mockStatic(EmailClient.class)) {
            firebase.when(FirebaseService::getFirestore).thenReturn(db);
            client.when(() -> EmailClient.sendEmailWithLoopsWithRetries(anyString(), anyString(), any(), any()))
                    .thenReturn(true);

            assertTrue(EmailService.sendRecurrenceSessionDeleteEmails(EVENT_ID, OWNER, NOW));

            String expectedList = "Event Attendees List\n" + "=".repeat(50) + "\n\n"
                    + "Attendee #1\nName: Zoë\nEmail: buyer@example.com\nTickets: 1\n" + "-".repeat(30) + "\n\n"
                    + "Attendee #2\nName: buyer@example.com\nEmail: buyer@example.com\nTickets: 2\n"
                    + "-".repeat(30) + "\n\n"
                    + "Attendee #3\nName: Attendee\nEmail: None\nTickets: 1\n" + "-".repeat(30) + "\n\n"
                    + "Total Attendees: 3\nGenerated on: 2027-01-03 01:02:03\n";
            client.verify(() -> EmailClient.sendEmailWithLoopsWithRetries(ORGANISER_TEMPLATE, CONTACT,
                    Map.of("organiser_name", "Alex", "event_name", "Weekly social", "event_date", "2027-01-04 08"),
                    List.of(Map.of("filename", "attendees_list.txt", "contentType", "text/plain",
                            "data", Base64.getEncoder().encodeToString(expectedList.getBytes(StandardCharsets.UTF_8))))));
            client.verify(() -> EmailClient.sendEmailWithLoopsWithRetries(ATTENDEE_TEMPLATE, buyer,
                    Map.of("event_name", "Weekly social", "event_price", new BigDecimal("12.34"),
                            "ticket_count", 3, "organiser_email", CONTACT), List.of()));
            client.verifyNoMoreInteractions();
        }
    }

    @Test
    public void inactiveDeletedSessionSendsNothing() {
        Firestore db = mock(Firestore.class, RETURNS_DEEP_STUBS);
        seedDeletedEvent(db, false, CONTACT);
        try (var firebase = mockStatic(FirebaseService.class); var client = mockStatic(EmailClient.class)) {
            firebase.when(FirebaseService::getFirestore).thenReturn(db);

            assertTrue(EmailService.sendRecurrenceSessionDeleteEmails(EVENT_ID, OWNER, NOW));

            client.verifyNoInteractions();
        }
    }

    @Test
    public void deleteEmailUsesArchivedAdminFallbackAndContinuesAfterAFailedRecipient() {
        Firestore db = mock(Firestore.class, RETURNS_DEEP_STUBS);
        seedDeletedEvent(db, true, FALLBACK);
        seedDeleteMetadata(db, List.of("first", "second"));
        seedOrder(db, "first", "APPROVED", "First", "first@example.com", List.of("first-ticket"));
        seedOrder(db, "second", "APPROVED", "Second", "second@example.com", List.of("second-ticket"));
        seedTicket(db, "first-ticket", EVENT_ID, "APPROVED");
        seedTicket(db, "second-ticket", EVENT_ID, "APPROVED");
        try (var firebase = mockStatic(FirebaseService.class); var client = mockStatic(EmailClient.class)) {
            firebase.when(FirebaseService::getFirestore).thenReturn(db);
            client.when(() -> EmailClient.sendEmailWithLoopsWithRetries(anyString(), anyString(), any(), any()))
                    .thenReturn(true);
            client.when(() -> EmailClient.sendEmailWithLoopsWithRetries(eq(ATTENDEE_TEMPLATE),
                    eq("first@example.com"), any(), any())).thenReturn(false);

            assertFalse(EmailService.sendRecurrenceSessionDeleteEmails(EVENT_ID, OWNER, NOW));

            client.verify(() -> EmailClient.sendEmailWithLoopsWithRetries(eq(ORGANISER_TEMPLATE), eq(FALLBACK), any(), any()));
            var variables = Map.of("event_name", "Weekly social", "event_price", new BigDecimal("12.34"),
                    "ticket_count", 1, "organiser_email", FALLBACK);
            for (String email : List.of("first@example.com", "second@example.com")) {
                client.verify(() -> EmailClient.sendEmailWithLoopsWithRetries(ATTENDEE_TEMPLATE, email, variables, List.of()));
            }
        }
    }

    private static void seedDeletedEvent(Firestore db, boolean active, String email) {
        DocumentSnapshot event = stubRead(db, "DeletedEvents", EVENT_ID, true);
        when(event.getString("organiserId")).thenReturn(OWNER);
        when(event.getBoolean("isActive")).thenReturn(active);
        when(event.getString("name")).thenReturn("Weekly social");
        when(event.getString("userEmail")).thenReturn(email);
        when(event.getTimestamp("startDate")).thenReturn(Timestamp.parseTimestamp("2027-01-04T08:00:00Z"));
        when(event.get("price")).thenReturn(1234L);
    }

    private static void seedDeleteMetadata(Firestore db, List<String> orderIds) {
        DocumentSnapshot metadata = stubRead(db, "EventsMetadata", EVENT_ID, true);
        when(metadata.getString("organiserId")).thenReturn(OWNER);
        when(metadata.get("orderIds")).thenReturn(orderIds);
        DocumentSnapshot user = mock(DocumentSnapshot.class);
        when(db.collection("Users").document("Active").collection("Public").document(OWNER).get())
                .thenReturn(ApiFutures.immediateFuture(user));
        when(user.getString("firstName")).thenReturn("Alex");
    }

    private static void seedOrder(Firestore db, String id, String status, String name, String email, List<String> tickets) {
        DocumentSnapshot order = stubRead(db, "Orders", id, true);
        when(order.getString("status")).thenReturn(status);
        when(order.getString("fullName")).thenReturn(name);
        when(order.getString("email")).thenReturn(email);
        when(order.get("tickets")).thenReturn(tickets);
    }

    private static void seedTicket(Firestore db, String id, String eventId, String status) {
        DocumentSnapshot ticket = stubRead(db, "Tickets", id, true);
        when(ticket.getString("eventId")).thenReturn(eventId);
        when(ticket.getString("status")).thenReturn(status);
    }

    private static DocumentSnapshot stubRead(Firestore db, String collection, String id, boolean exists) {
        DocumentSnapshot document = mock(DocumentSnapshot.class);
        when(document.exists()).thenReturn(exists);
        when(db.collection(collection).document(id).get()).thenReturn(ApiFutures.immediateFuture(document));
        return document;
    }
}
