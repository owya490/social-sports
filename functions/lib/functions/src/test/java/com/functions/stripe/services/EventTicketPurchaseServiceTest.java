package com.functions.stripe.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import com.functions.events.models.EventData;
import com.functions.events.models.EventTicketType;
import com.functions.firebase.services.FirebaseService;
import com.functions.fulfilment.models.PaymentProvider;
import com.functions.fulfilment.models.fulfilmentSession.BookingApprovalFulfilmentSession;
import com.functions.fulfilment.models.fulfilmentSession.CheckoutFulfilmentSession;
import com.functions.fulfilment.models.fulfilmentSession.PyngCheckoutFulfilmentSession;
import com.functions.fulfilment.models.fulfilmentSession.StripeMetadata;
import com.functions.tickets.models.Order;
import com.functions.tickets.models.OrderAndTicketStatus;
import com.functions.tickets.models.Ticket;
import com.google.api.core.ApiFutures;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Transaction;

public class EventTicketPurchaseServiceTest {
    private MockedStatic<FirebaseService> firebase;
    private EventData event;
    private Transaction transaction;
    private DocumentReference orderRef;
    private DocumentReference ticketRef;

    @Before
    public void setUp() {
        Firestore db = mock(Firestore.class);
        CollectionReference eventsCol = mock(CollectionReference.class);
        DocumentReference activeDoc = mock(DocumentReference.class);
        CollectionReference publicEventsCol = mock(CollectionReference.class);
        DocumentReference eventRef = mock(DocumentReference.class);
        CollectionReference metadataCol = mock(CollectionReference.class);
        DocumentReference metadataRef = mock(DocumentReference.class);
        CollectionReference ordersCol = mock(CollectionReference.class);
        orderRef = mock(DocumentReference.class);
        CollectionReference ticketsCol = mock(CollectionReference.class);
        ticketRef = mock(DocumentReference.class);

        transaction = mock(Transaction.class);
        DocumentSnapshot eventSnapshot = mock(DocumentSnapshot.class);
        DocumentSnapshot metadataSnapshot = mock(DocumentSnapshot.class);

        EventTicketType ticketType = new EventTicketType();
        ticketType.setId("ticket-1");
        ticketType.setName("General Admission");
        ticketType.setPrice(2000);
        ticketType.setCapacity(10);
        ticketType.setVacancy(8);
        event = new EventData();
        event.setEventId("event-1");
        event.setOrganiserId("organiser-1");
        event.setEventTicketTypes(Map.of("ticket-1", ticketType));

        firebase = mockStatic(FirebaseService.class, CALLS_REAL_METHODS);
        firebase.when(FirebaseService::getFirestore).thenReturn(db);

        when(db.collection("Events")).thenReturn(eventsCol);
        when(eventsCol.document("Active")).thenReturn(activeDoc);
        when(activeDoc.collection("Public")).thenReturn(publicEventsCol);
        when(publicEventsCol.document("event-1")).thenReturn(eventRef);
        when(db.collection("EventsMetadata")).thenReturn(metadataCol);
        when(metadataCol.document("event-1")).thenReturn(metadataRef);
        when(db.collection("Orders")).thenReturn(ordersCol);
        when(ordersCol.document()).thenReturn(orderRef);
        when(orderRef.getId()).thenReturn("order-1");
        when(db.collection("Tickets")).thenReturn(ticketsCol);
        when(ticketsCol.document()).thenReturn(ticketRef);
        when(ticketRef.getId()).thenReturn("ticket-doc-1");

        when(transaction.get(eventRef)).thenReturn(ApiFutures.immediateFuture(eventSnapshot));
        when(eventSnapshot.exists()).thenReturn(true);
        when(eventSnapshot.toObject(EventData.class)).thenReturn(event);
        when(transaction.get(metadataRef)).thenReturn(ApiFutures.immediateFuture(metadataSnapshot));
        when(metadataSnapshot.exists()).thenReturn(false);
    }

    @After
    public void tearDown() {
        firebase.close();
    }

    @Test
    public void stripePurchaseRecordsSessionOriginalPriceAndCombinedDiscounts() throws Exception {
        CheckoutFulfilmentSession session = CheckoutFulfilmentSession.builder()
                .eventData(event)
                .price(2000)
                .discount(500)
                .fulfilmentEntityIds(List.of())
                .fulfilmentEntityMap(Map.of())
                .build();

        session.setStripeMetadata(StripeMetadata.builder().discountCents(100).shippingCents(120)
                .paymentIntentId("pi_1").captureMethod("automatic").phoneNumber("0400000000").build());
        EventTicketPurchaseService.MintedPurchase minted = EventTicketPurchaseService
                .fulfillCompletedEventTicketPurchase(transaction, session, 2, "ticket-1", PaymentProvider.STRIPE);

        assertNotNull(minted);
        ArgumentCaptor<Order> orderCaptor = ArgumentCaptor.forClass(Order.class);
        verify(transaction).set(any(DocumentReference.class), orderCaptor.capture());
        Order order = orderCaptor.getValue();
        assertEquals(600L, order.getDiscounts());
        assertEquals(120L, order.getApplicationFees());
        assertEquals("pi_1", order.getStripePaymentIntentId());
        assertEquals("0400000000", order.getPhone());
        assertEquals(OrderAndTicketStatus.APPROVED, order.getStatus());

        ArgumentCaptor<Ticket> ticketCaptor = ArgumentCaptor.forClass(Ticket.class);
        verify(transaction, org.mockito.Mockito.times(2)).create(any(DocumentReference.class), ticketCaptor.capture());
        for (Ticket ticket : ticketCaptor.getAllValues()) {
            assertEquals(2000L, ticket.getPrice());
        }
    }

    @Test
    public void pyngPurchaseDoesNotDoubleCountSessionPromoDiscount() throws Exception {
        PyngCheckoutFulfilmentSession session = PyngCheckoutFulfilmentSession.builder()
                .eventData(event)
                .price(2000)
                .discount(500)
                .fulfilmentEntityIds(List.of())
                .fulfilmentEntityMap(Map.of())
                .build();

        EventTicketPurchaseService.fulfillCompletedEventTicketPurchase(
                transaction, session, 2, "ticket-1", PaymentProvider.PYNG);

        ArgumentCaptor<Order> orderCaptor = ArgumentCaptor.forClass(Order.class);
        verify(transaction).set(any(DocumentReference.class), orderCaptor.capture());
        assertEquals(500L, orderCaptor.getValue().getDiscounts());
    }

    @Test
    public void manualCaptureLeavesOrderAndTicketsPending() throws Exception {
        var session = BookingApprovalFulfilmentSession.builder().eventData(event).price(2000)
                .stripeMetadata(StripeMetadata.builder().captureMethod("manual").paymentIntentId("pi").build())
                .build();
        EventTicketPurchaseService.fulfillCompletedEventTicketPurchase(
                transaction, session, 1, "ticket-1", PaymentProvider.STRIPE);
        ArgumentCaptor<Order> order = ArgumentCaptor.forClass(Order.class);
        verify(transaction).set(any(DocumentReference.class), order.capture());
        ArgumentCaptor<Ticket> ticket = ArgumentCaptor.forClass(Ticket.class);
        verify(transaction).create(any(DocumentReference.class), ticket.capture());
        assertEquals(OrderAndTicketStatus.PENDING, order.getValue().getStatus());
        assertEquals(OrderAndTicketStatus.PENDING, ticket.getValue().getStatus());
    }

    @Test
    public void stripePromoOnly() throws Exception {
        assertDiscount(500, 0, 500);
    }

    @Test
    public void stripeCouponOnly() throws Exception {
        assertDiscount(0, 300, 300);
    }

    @Test
    public void noDiscount() throws Exception {
        assertDiscount(0, 0, 0);
    }

    @Test
    public void freeAfterPromo() throws Exception {
        assertDiscount(2000, 0, 2000);
    }

    private void assertDiscount(int promo, long coupon, long expected) throws Exception {
        CheckoutFulfilmentSession session = CheckoutFulfilmentSession.builder()
                .eventData(event).price(2000).discount(promo)
                .stripeMetadata(StripeMetadata.builder().discountCents(coupon).build())
                .build();
        EventTicketPurchaseService.fulfillCompletedEventTicketPurchase(
                transaction, session, 1, "ticket-1", PaymentProvider.STRIPE);
        ArgumentCaptor<Order> order = ArgumentCaptor.forClass(Order.class);
        verify(transaction).set(any(DocumentReference.class), order.capture());
        assertEquals(expected, order.getValue().getDiscounts());
    }
}
