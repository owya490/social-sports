package com.functions.events.services;

import static com.functions.events.services.RecurringEventsIntegrationTest.clearEmulator;
import static com.functions.events.services.RecurringEventsIntegrationTest.setStaticDb;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import com.functions.emails.EmailService;
import com.functions.firebase.services.FirebaseService;
import com.functions.stripe.services.StripeService;
import com.functions.stripe.services.WebhookService;
import com.functions.tickets.services.BookingApprovalService;
import com.functions.tickets.services.BookingApprovalService.ExpirePendingOrdersResult;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreOptions;
import com.stripe.model.LineItem;
import com.stripe.model.Price;
import com.stripe.model.checkout.Session;

public class DeletedEventPaymentIntegrationTest {
    private static final String PROJECT_ID = "deleted-event-payment-test";
    private static final String LIVE = "Events/Active/Public/event-1";
    private static final String ARCHIVE = "DeletedEvents/event-1";
    private static final String METADATA = "EventsMetadata/event-1";
    private static final Map<String, Object> EVENT = Map.of("name", "Social", "organiserId", "organiser-1",
            "userEmail", "organiser@example.com", "deletedAt", "2026-12-24T01:02:03.123Z",
            "eventTicketTypes", Map.of("ticket-1", Map.of("id", "ticket-1", "name", "General Admission",
                    "price", 2000, "capacity", 10, "vacancy", 8)));

    private static Firestore db;
    private Object previousDb;
    private MockedStatic<StripeService> stripe;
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
        previousDb = setStaticDb(FirebaseService.class, db);
        stripe = mockStatic(StripeService.class);
        emails = mockStatic(EmailService.class);
        db.document(METADATA).set(Map.of("organiserId", "organiser-1", "completeTicketCount", 0)).get();
    }

    @After
    public void tearDown() throws Exception {
        if (emails != null) {
            emails.close();
            stripe.close();
            setStaticDb(FirebaseService.class, previousDb);
        }
    }

    @Test
    public void purchaseReturnsPaymentOnlyWhenNoLiveCopyExists() throws Exception {
        db.document(ARCHIVE).set(EVENT).get();

        // The event moved to Private after checkout started, so the Public path is empty but the event is live.
        db.document("Events/Active/Private/event-1").set(EVENT).get();
        assertFalse(completePurchase());
        stripe.verifyNoInteractions();

        db.document("Events/Active/Private/event-1").delete().get();
        assertTrue(completePurchase());
        stripe.verify(() -> StripeService.returnPayment("pi_1", "acct_1"));
        emails.verify(() -> EmailService.sendDeletedEventEmail(eq("ada@example.com"), any(), eq(2000L), eq(2L)));
        assertTrue(db.collection("Orders").get().get().isEmpty());
        assertTrue(db.collection("Tickets").get().get().isEmpty());
    }

    @Test
    public void redeliveredPurchaseKeepsOrderWhenEventIsDeletedLater() throws Exception {
        db.document(LIVE).set(EVENT).get();
        assertTrue(completePurchase());
        assertEquals(1, db.collection("Orders").get().get().size());

        db.document(ARCHIVE).set(EVENT).get();
        db.document(LIVE).delete().get();
        assertTrue(completePurchase());

        stripe.verifyNoInteractions();
        assertEquals(1, db.collection("Orders").get().get().size());
    }

    @Test
    public void pendingBookingOfDeletedEventExpiresAndIsRejected() throws Exception {
        db.document(ARCHIVE).set(EVENT).get();
        db.document(METADATA).update("completeTicketCount", 1).get();
        db.document("Users/Active/Public/organiser-1").set(Map.of("firstName", "Org")).get();
        db.document("Users/Active/Private/organiser-1").set(Map.of("stripeAccount", "acct_1")).get();
        db.document("Orders/order-1").set(Map.of("status", "PENDING", "email", "ada@example.com", "fullName", "Ada",
                "tickets", List.of("ticket-doc-1"), "stripePaymentIntentId", "pi_1", "datePurchased",
                Timestamp.of(java.util.Date.from(Instant.now().minus(3, ChronoUnit.DAYS))))).get();
        db.document("Tickets/ticket-doc-1").set(Map.of("eventId", "event-1", "orderId", "order-1",
                "status", "PENDING", "eventTicketTypeId", "ticket-1")).get();

        assertEquals(new ExpirePendingOrdersResult(1, 1, 0), BookingApprovalService.expirePendingOrders());
        stripe.verify(() -> StripeService.cancelPaymentIntent("pi_1", "acct_1"));

        assertTrue(WebhookService.fulfilmentWorkflowOnPaymentIntentCanceled("pi_1"));
        assertTrue(WebhookService.fulfilmentWorkflowOnPaymentIntentCanceled("pi_1"));

        assertEquals("REJECTED", snapshot("Orders/order-1").getString("status"));
        assertEquals("REJECTED", snapshot("Tickets/ticket-doc-1").getString("status"));
        assertEquals(0L, (long) snapshot(METADATA).getLong("completeTicketCount"));
        assertEquals(8L, (long) snapshot(ARCHIVE).getLong("eventTicketTypes.ticket-1.vacancy"));
        assertFalse(snapshot(LIVE).exists());
        emails.verify(() -> EmailService.sendRejectBookingEmail(eq("ada@example.com"), eq("Ada"), eq("Social"),
                eq("organiser-1"), eq("order-1"), eq(1), any(), any(), any()));
    }

    private static DocumentSnapshot snapshot(String path) throws Exception {
        return db.document(path).get().get();
    }

    private static boolean completePurchase() {
        Price price = new Price();
        price.setUnitAmount(2000L);
        LineItem item = new LineItem();
        item.setPrice(price);
        item.setQuantity(2L);
        Session checkout = new Session();
        checkout.setId("cs_1");
        return WebhookService.fulfilmentWorkflowOnTicketPurchase("cs_1", "event-1", false, List.of(item),
                "ada@example.com", checkout, "Ada", "0400000000", null, "end-1", "pi_1", "automatic", "ticket-1",
                "acct_1");
    }
}
