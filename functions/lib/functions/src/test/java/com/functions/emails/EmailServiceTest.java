package com.functions.emails;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.functions.firebase.services.FirebaseService;
import com.functions.global.handlers.Global;
import com.functions.utils.JavaUtils;
import com.google.api.core.ApiFuture;
import com.google.api.core.ApiFutures;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import org.apache.http.HttpHost;
import org.apache.http.HttpVersion;
import org.apache.http.client.methods.CloseableHttpResponse;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.conn.routing.HttpRoute;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClientBuilder;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.message.BasicStatusLine;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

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
            client.when(() -> EmailClient.sendDeleteEmailWithLoops(anyString(), anyString(), any(), any(), any()))
                    .thenReturn(true);

            assertTrue(EmailService.sendRecurrenceSessionDeleteEmails(EVENT_ID, OWNER, NOW));

            String expectedList = "Event Attendees List\n" + "=".repeat(50) + "\n\n"
                    + "Attendee #1\nName: Zoë\nEmail: buyer@example.com\nTickets: 1\n" + "-".repeat(30) + "\n\n"
                    + "Attendee #2\nName: buyer@example.com\nEmail: buyer@example.com\nTickets: 2\n"
                    + "-".repeat(30) + "\n\n"
                    + "Attendee #3\nName: Attendee\nEmail: None\nTickets: 1\n" + "-".repeat(30) + "\n\n"
                    + "Total Attendees: 3\nGenerated on: 2027-01-03 01:02:03\n";
            client.verify(() -> EmailClient.sendDeleteEmailWithLoops(eq(ORGANISER_TEMPLATE), eq(CONTACT),
                    eq(Map.of("organiser_name", "Alex", "event_name", "Weekly social", "event_date", "2027-01-04 08")),
                    eq(List.of(Map.of("filename", "attendees_list.txt", "contentType", "text/plain",
                            "data", Base64.getEncoder().encodeToString(expectedList.getBytes(StandardCharsets.UTF_8))))),
                    any()));
            client.verify(() -> EmailClient.sendDeleteEmailWithLoops(eq(ATTENDEE_TEMPLATE), eq(buyer),
                    eq(Map.of("event_name", "Weekly social", "event_price", new BigDecimal("12.34"),
                            "ticket_count", 3, "organiser_email", CONTACT)), eq(List.of()), any()));
            client.verifyNoMoreInteractions();
        }
        verify(db, times(2)).getAll(any(DocumentReference[].class));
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
    public void deleteEmailPostsOnceOnHttp400AndContinuesToTheNextRecipient() throws Exception {
        Firestore db = seedDeleteEmailRecipients(FALLBACK);
        var requests = new CopyOnWriteArrayList<JsonNode>();
        HttpServer server = startLoopsServer(exchange -> {
            var request = JavaUtils.objectMapper.readTree(exchange.getRequestBody());
            String recipient = request.get("email").textValue();
            requests.add(request);
            exchange.sendResponseHeaders(recipient.equals("first@example.com") ? 400 : 204, -1);
            exchange.close();
        });
        try (var firebase = mockStatic(FirebaseService.class); var clients = mockStatic(HttpClients.class);
                var env = mockStatic(Global.class)) {
            firebase.when(FirebaseService::getFirestore).thenReturn(db);
            env.when(() -> Global.getEnv("LOOPS_API_KEY")).thenReturn("test-key");
            clients.when(HttpClients::custom).thenAnswer(call -> loopbackClient(server));

            assertFalse(EmailService.sendRecurrenceSessionDeleteEmails(EVENT_ID, OWNER, NOW));

            assertEquals(List.of(FALLBACK, "first@example.com", "second@example.com"),
                    requests.stream().map(request -> request.get("email").textValue()).toList());
            for (JsonNode attendee : requests.subList(1, requests.size())) {
                assertEquals(FALLBACK, attendee.get("dataVariables").get("organiser_email").textValue());
            }
        } finally {
            server.stop(0);
        }
    }

    @Test(timeout = 15_000)
    public void deleteEmailPostsOnceWhenTheServerDoesNotRespond() throws Exception {
        AtomicInteger posts = new AtomicInteger();
        HttpServer server = startLoopsServer(exchange -> {
            exchange.getRequestBody().readAllBytes();
            if (posts.incrementAndGet() > 1) {
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            }
        });
        try (var clients = mockStatic(HttpClients.class); var env = mockStatic(Global.class)) {
            clients.when(HttpClients::custom).thenAnswer(call -> loopbackClient(server));
            env.when(() -> Global.getEnv("LOOPS_API_KEY")).thenReturn("test-key");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);

            assertFalse(EmailClient.sendDeleteEmailWithLoops(ATTENDEE_TEMPLATE, CONTACT, Map.of(), List.of(),
                    () -> deadline - System.nanoTime()));

            assertEquals(1, posts.get());
        } finally {
            server.stop(0);
        }
    }

    @Test(timeout = 8_000)
    public void deleteEmailTimesOutAndCancelsABlockedSend() throws Exception {
        CloseableHttpClient client = mock(CloseableHttpClient.class);
        HttpClientBuilder builder = mock(HttpClientBuilder.class, RETURNS_SELF);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        when(builder.build()).thenReturn(client);
        when(client.execute(any(HttpPost.class))).thenAnswer(call -> {
            try {
                release.await();
            } catch (InterruptedException e) {
                interrupted.countDown();
                throw e;
            }
            throw new IOException("Test released the blocked send");
        });
        try (var clients = mockStatic(HttpClients.class); var env = mockStatic(Global.class)) {
            clients.when(HttpClients::custom).thenReturn(builder);
            env.when(() -> Global.getEnv("LOOPS_API_KEY")).thenReturn("test-key");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);

            assertFalse(EmailClient.sendDeleteEmailWithLoops(ATTENDEE_TEMPLATE, CONTACT, Map.of(), List.of(),
                    () -> deadline - System.nanoTime()));

            assertTrue("Cancellation must interrupt the blocked send", interrupted.await(2, TimeUnit.SECONDS));
            verify(client).execute(any(HttpPost.class));
            verify(client).close();
        } finally {
            release.countDown();
        }
    }

    @Test
    public void deleteEmailsShareOneTimeBudgetAcrossRecipients() {
        Firestore db = seedDeleteEmailRecipients(CONTACT);
        AtomicLong nanoTime = new AtomicLong();
        AtomicReference<LongSupplier> sendBudget = new AtomicReference<>();
        long deadline = EmailService.DELETE_EMAIL_BUDGET_NANOS;
        try (var firebase = mockStatic(FirebaseService.class); var client = mockStatic(EmailClient.class)) {
            firebase.when(FirebaseService::getFirestore).thenReturn(db);
            client.when(() -> EmailClient.sendDeleteEmailWithLoops(eq(ORGANISER_TEMPLATE), eq(CONTACT),
                    any(), any(), any())).thenAnswer(call -> {
                        LongSupplier remainingNanos = call.getArgument(4);
                        assertEquals(deadline, remainingNanos.getAsLong());
                        sendBudget.set(remainingNanos);
                        nanoTime.set(deadline - 1);
                        return true;
                    });
            client.when(() -> EmailClient.sendDeleteEmailWithLoops(eq(ATTENDEE_TEMPLATE), eq("first@example.com"),
                    any(), any(), any())).thenAnswer(call -> {
                        LongSupplier remainingNanos = call.getArgument(4);
                        assertSame(sendBudget.get(), remainingNanos);
                        assertEquals(1, remainingNanos.getAsLong());
                        nanoTime.set(deadline);
                        return true;
                    });

            assertFalse(EmailService.sendRecurrenceSessionDeleteEmails(EVENT_ID, OWNER, NOW, nanoTime::get));

            client.verify(() -> EmailClient.sendDeleteEmailWithLoops(eq(ORGANISER_TEMPLATE), eq(CONTACT),
                    any(), any(), any()));
            client.verify(() -> EmailClient.sendDeleteEmailWithLoops(eq(ATTENDEE_TEMPLATE), eq("first@example.com"),
                    any(), any(), any()));
            client.verifyNoMoreInteractions();
        }
    }

    @Test
    public void deleteEmailReadTimeoutPreventsSending() throws Exception {
        Firestore db = mock(Firestore.class, RETURNS_DEEP_STUBS);
        @SuppressWarnings("unchecked")
        ApiFuture<DocumentSnapshot> event = mock(ApiFuture.class);
        when(db.collection("DeletedEvents").document(EVENT_ID).get()).thenReturn(event);
        when(event.get(EmailService.DELETE_EMAIL_BUDGET_NANOS, TimeUnit.NANOSECONDS)).thenThrow(new TimeoutException());
        try (var firebase = mockStatic(FirebaseService.class); var client = mockStatic(EmailClient.class)) {
            firebase.when(FirebaseService::getFirestore).thenReturn(db);

            assertFalse(EmailService.sendRecurrenceSessionDeleteEmails(EVENT_ID, OWNER, NOW, () -> 0L));

            verify(event).get(EmailService.DELETE_EMAIL_BUDGET_NANOS, TimeUnit.NANOSECONDS);
            client.verifyNoInteractions();
        }
    }

    @Test
    public void loopsRequestSerializesOptionalAttachmentsAndUtf8Variables() throws Exception {
        CloseableHttpClient client = mock(CloseableHttpClient.class);
        HttpClientBuilder builder = mock(HttpClientBuilder.class, RETURNS_SELF);
        CloseableHttpResponse response = mock(CloseableHttpResponse.class);
        when(builder.build()).thenReturn(client);
        when(client.execute(any(HttpPost.class))).thenReturn(response);
        when(response.getStatusLine()).thenReturn(new BasicStatusLine(HttpVersion.HTTP_1_1, 201, "Created"));
        var attachments = List.of(Map.of("filename", "attendees_list.txt", "contentType", "text/plain", "data", "SGk="));
        try (var clients = mockStatic(HttpClients.class); var env = mockStatic(Global.class)) {
            clients.when(HttpClients::createDefault).thenReturn(client);
            clients.when(HttpClients::custom).thenReturn(builder);
            env.when(() -> Global.getEnv("LOOPS_API_KEY")).thenReturn("test-key");

            assertTrue(EmailClient.sendEmailWithLoopsWithRetries("existing", CONTACT, Map.of("event_name", "Zoë")));
            assertTrue(EmailClient.sendDeleteEmailWithLoops(ATTENDEE_TEMPLATE, CONTACT,
                    Map.of("event_name", "Zoë 李", "event_price", new BigDecimal("12.34"), "ticket_count", 2),
                    attachments, () -> TimeUnit.SECONDS.toNanos(2)));
        }

        var posts = ArgumentCaptor.forClass(HttpPost.class);
        verify(client, times(2)).execute(posts.capture());
        HttpPost existing = posts.getAllValues().get(0);
        String existingJson = """
                {"transactionalId":"existing","email":"contact@example.com","dataVariables":{"event_name":"Zoë"}}""";
        assertEquals("application/json", existing.getFirstHeader("Content-Type").getValue());
        assertArrayEquals(existingJson.getBytes(StandardCharsets.ISO_8859_1),
                existing.getEntity().getContent().readAllBytes());

        var mapper = JavaUtils.objectMapper;
        var json = mapper.readTree(posts.getValue().getEntity().getContent());
        assertEquals(ATTENDEE_TEMPLATE, json.get("transactionalId").textValue());
        assertEquals(CONTACT, json.get("email").textValue());
        assertEquals(mapper.valueToTree(attachments), json.get("attachments"));
        var variables = json.get("dataVariables");
        assertEquals("Zoë 李", variables.get("event_name").textValue());
        assertEquals(new BigDecimal("12.34"), variables.get("event_price").decimalValue());
        assertEquals(2, variables.get("ticket_count").intValue());
    }

    private static HttpServer startLoopsServer(HttpHandler handler) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/transactional", handler);
        server.start();
        return server;
    }

    private static HttpClientBuilder loopbackClient(HttpServer server) {
        HttpHost host = new HttpHost("127.0.0.1", server.getAddress().getPort());
        return HttpClientBuilder.create().setRoutePlanner((target, request, context) -> new HttpRoute(host));
    }

    private static Firestore seedDeleteEmailRecipients(String organiserEmail) {
        Firestore db = mock(Firestore.class, RETURNS_DEEP_STUBS);
        seedDeletedEvent(db, true, organiserEmail);
        seedDeleteMetadata(db, List.of("first", "second"));
        seedOrder(db, "first", "APPROVED", "First", "first@example.com", List.of("first-ticket"));
        seedOrder(db, "second", "APPROVED", "Second", "second@example.com", List.of("second-ticket"));
        seedTicket(db, "first-ticket", EVENT_ID, "APPROVED");
        seedTicket(db, "second-ticket", EVENT_ID, "APPROVED");
        return db;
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
        when(db.getAll(any(DocumentReference[].class))).thenAnswer(call -> {
            List<DocumentSnapshot> snapshots = new ArrayList<>();
            for (DocumentReference ref : (DocumentReference[]) call.getRawArguments()[0]) {
                snapshots.add(0, ref.get().get());
            }
            return ApiFutures.immediateFuture(snapshots);
        });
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
        when(document.getId()).thenReturn(id);
        when(db.collection(collection).document(id).get()).thenReturn(ApiFutures.immediateFuture(document));
        return document;
    }
}
