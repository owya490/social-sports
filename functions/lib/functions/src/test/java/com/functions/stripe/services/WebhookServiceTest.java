package com.functions.stripe.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.Answers;
import org.mockito.MockedStatic;

import com.functions.emails.EmailService;
import com.functions.events.models.EventMetadata;
import com.functions.events.repositories.EventsRepository;
import com.functions.firebase.services.FirebaseService;
import com.functions.tickets.models.Order;
import com.functions.tickets.repositories.OrdersRepository;
import com.google.api.core.ApiFutures;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Transaction;
import com.stripe.exception.ApiConnectionException;
import com.stripe.model.LineItem;
import com.stripe.model.Price;
import com.stripe.model.checkout.Session;

public class WebhookServiceTest {
    private final Transaction transaction = mock(Transaction.class);
    private final DocumentSnapshot deletedEvent = mock(DocumentSnapshot.class);
    private final EventMetadata metadata = new EventMetadata();
    private MockedStatic<FirebaseService> firebase;
    private MockedStatic<EventsRepository> events;
    private MockedStatic<EventTicketPurchaseService> purchases;
    private MockedStatic<OrdersRepository> orders;
    private MockedStatic<StripeService> stripe;
    private MockedStatic<EmailService> emails;

    @Before
    public void setUp() {
        Firestore db = mock(Firestore.class, Answers.RETURNS_DEEP_STUBS);
        DocumentReference metadataRef = mock(DocumentReference.class);
        DocumentSnapshot metadataSnapshot = mock(DocumentSnapshot.class);
        when(db.collection("EventsMetadata").document("event-1")).thenReturn(metadataRef);
        when(transaction.get(metadataRef)).thenReturn(ApiFutures.immediateFuture(metadataSnapshot));
        when(metadataSnapshot.exists()).thenReturn(true);
        when(metadataSnapshot.toObject(EventMetadata.class)).thenReturn(metadata);

        firebase = mockStatic(FirebaseService.class);
        firebase.when(FirebaseService::getFirestore).thenReturn(db);
        firebase.when(() -> FirebaseService.createFirestoreTransaction(any()))
                .thenAnswer(call -> call.<Transaction.Function<?>>getArgument(0).updateCallback(transaction));
        events = mockStatic(EventsRepository.class);
        events.when(() -> EventsRepository.getDeletedEvent(anyString(), any())).thenReturn(Optional.of(deletedEvent));
        // The purchase service returns null when the event is not live.
        purchases = mockStatic(EventTicketPurchaseService.class);
        orders = mockStatic(OrdersRepository.class);
        orders.when(() -> OrdersRepository.getOrderByStripePaymentIntentId("pi_1")).thenReturn(Optional.empty());
        stripe = mockStatic(StripeService.class);
        emails = mockStatic(EmailService.class);
    }

    @After
    public void tearDown() {
        emails.close();
        stripe.close();
        orders.close();
        purchases.close();
        events.close();
        firebase.close();
    }

    @Test
    public void purchaseOfDeletedEventReturnsPaymentAndEmailsBuyer() {
        assertTrue(completePurchase("pi_1"));

        stripe.verify(() -> StripeService.returnPayment("pi_1", "acct_1"));
        emails.verify(() -> EmailService.sendDeletedEventEmail("ada@example.com", deletedEvent, 2000L, 2L));
    }

    @Test
    public void freePurchaseOfDeletedEventOnlyEmailsBuyer() {
        assertTrue(completePurchase(null));

        stripe.verifyNoInteractions();
        emails.verify(() -> EmailService.sendDeletedEventEmail("ada@example.com", deletedEvent, 2000L, 2L));
    }

    @Test
    public void purchaseOfDeletedEventIsRetriedWhenPaymentIsNotReturned() {
        stripe.when(() -> StripeService.returnPayment("pi_1", "acct_1"))
                .thenThrow(new ApiConnectionException("offline"));

        assertFalse(completePurchase("pi_1"));

        emails.verifyNoInteractions();
    }

    @Test
    public void purchaseKeepsPaymentWhenOrderExistsOrEventIsNotDeleted() {
        metadata.setCompletedStripeCheckoutSessionIds(List.of("cs_1"));
        assertTrue(completePurchase("pi_1"));

        metadata.setCompletedStripeCheckoutSessionIds(List.of());
        orders.when(() -> OrdersRepository.getOrderByStripePaymentIntentId("pi_1"))
                .thenReturn(Optional.of(new Order()));
        assertTrue(completePurchase("pi_1"));

        events.when(() -> EventsRepository.getDeletedEvent(anyString(), any())).thenReturn(Optional.empty());
        assertFalse(completePurchase("pi_1"));

        stripe.verifyNoInteractions();
        emails.verifyNoInteractions();
    }

    private static boolean completePurchase(String paymentIntentId) {
        Price price = new Price();
        price.setUnitAmount(2000L);
        LineItem item = new LineItem();
        item.setPrice(price);
        item.setQuantity(2L);
        return WebhookService.fulfilmentWorkflowOnTicketPurchase("cs_1", "event-1", false, List.of(item),
                "ada@example.com", new Session(), "Ada", "0400000000", "session-1", "end-1", paymentIntentId,
                "automatic", "ticket-1", "acct_1");
    }

    @Test
    public void shouldAcknowledgeExpiredCheckoutForDeletedEvent_whenActiveEventMissingAndDeletedExists() {
        assertTrue(WebhookService.shouldAcknowledgeExpiredCheckoutForDeletedEvent(false, true));
    }

    @Test
    public void shouldAcknowledgeExpiredCheckoutForDeletedEvent_whenActiveEventExists() {
        assertFalse(WebhookService.shouldAcknowledgeExpiredCheckoutForDeletedEvent(true, false));
        assertFalse(WebhookService.shouldAcknowledgeExpiredCheckoutForDeletedEvent(true, true));
    }

    @Test
    public void shouldAcknowledgeExpiredCheckoutForDeletedEvent_whenEventMissingEverywhere() {
        assertFalse(WebhookService.shouldAcknowledgeExpiredCheckoutForDeletedEvent(false, false));
    }

    @Test
    public void resolveApplicationFeesAndDiscountsTreatMissingTotalsAsZero() {
        assertEquals(0L, WebhookService.resolveApplicationFees(null));
        assertEquals(0L, WebhookService.resolveDiscounts(null));

        Session.TotalDetails details = new Session.TotalDetails();
        details.setAmountShipping(250L);
        details.setAmountDiscount(100L);
        assertEquals(250L, WebhookService.resolveApplicationFees(details));
        assertEquals(100L, WebhookService.resolveDiscounts(details));
    }
}
