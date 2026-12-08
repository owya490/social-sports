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
import com.functions.fulfilment.models.fulfilmentSession.CheckoutFulfilmentSession;
import com.functions.fulfilment.models.fulfilmentSession.FulfilmentSession;
import com.functions.fulfilment.models.fulfilmentSession.PyngCheckoutFulfilmentSession;
import com.functions.tickets.models.Order;
import com.functions.tickets.models.Ticket;
import com.google.api.core.ApiFutures;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Transaction;

public class EventTicketPurchaseServiceTest {
    private MockedStatic<FirebaseService> firebase;
    private MockedStatic<FulfilmentSession> fulfilmentSessions;
    private Transaction transaction;
    private DocumentReference sessionRef;
    private DocumentSnapshot sessionSnapshot;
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
        CollectionReference sessionsCol = mock(CollectionReference.class);
        sessionRef = mock(DocumentReference.class);
        CollectionReference ordersCol = mock(CollectionReference.class);
        orderRef = mock(DocumentReference.class);
        CollectionReference ticketsCol = mock(CollectionReference.class);
        ticketRef = mock(DocumentReference.class);

        transaction = mock(Transaction.class);
        DocumentSnapshot eventSnapshot = mock(DocumentSnapshot.class);
        DocumentSnapshot metadataSnapshot = mock(DocumentSnapshot.class);
        sessionSnapshot = mock(DocumentSnapshot.class);

        EventTicketType ticketType = new EventTicketType();
        ticketType.setId("ticket-1");
        ticketType.setName("General Admission");
        ticketType.setPrice(2000);
        ticketType.setCapacity(10);
        ticketType.setVacancy(8);
        EventData event = new EventData();
        event.setEventId("event-1");
        event.setOrganiserId("organiser-1");
        event.setEventTicketTypes(Map.of("ticket-1", ticketType));

        firebase = mockStatic(FirebaseService.class, CALLS_REAL_METHODS);
        fulfilmentSessions = mockStatic(FulfilmentSession.class);
        firebase.when(FirebaseService::getFirestore).thenReturn(db);

        when(db.collection("Events")).thenReturn(eventsCol);
        when(eventsCol.document("Active")).thenReturn(activeDoc);
        when(activeDoc.collection("Public")).thenReturn(publicEventsCol);
        when(publicEventsCol.document("event-1")).thenReturn(eventRef);
        when(db.collection("EventsMetadata")).thenReturn(metadataCol);
        when(metadataCol.document("event-1")).thenReturn(metadataRef);
        when(db.collection("FulfilmentSessions")).thenReturn(sessionsCol);
        when(sessionsCol.document("session-1")).thenReturn(sessionRef);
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
        when(transaction.get(sessionRef)).thenReturn(ApiFutures.immediateFuture(sessionSnapshot));
    }

    @After
    public void tearDown() {
        fulfilmentSessions.close();
        firebase.close();
    }

    @Test
    public void stripePurchaseRecordsSessionOriginalPriceAndCombinedDiscounts() throws Exception {
        CheckoutFulfilmentSession session = CheckoutFulfilmentSession.builder()
                .price(2000)
                .discount(500)
                .fulfilmentEntityIds(List.of())
                .fulfilmentEntityMap(Map.of())
                .build();
        when(sessionSnapshot.exists()).thenReturn(true);
        fulfilmentSessions.when(() -> FulfilmentSession.fromFirestore(sessionSnapshot)).thenReturn(session);

        // Stripe line item already has discounted unit price (1750c) plus a 100c Stripe coupon.
        EventTicketPurchaseService.MintedPurchase minted = EventTicketPurchaseService
                .fulfillCompletedEventTicketPurchase(
                        transaction, "event-1", false, 2, 1750L, "ticket-1",
                        "ada@example.com", "Ada", "session-1", "0400000000",
                        120L, 100L, "pi_1", "automatic", PaymentProvider.STRIPE);

        assertNotNull(minted);
        ArgumentCaptor<Order> orderCaptor = ArgumentCaptor.forClass(Order.class);
        verify(transaction).set(any(DocumentReference.class), orderCaptor.capture());
        assertEquals(600L, orderCaptor.getValue().getDiscounts());

        ArgumentCaptor<Ticket> ticketCaptor = ArgumentCaptor.forClass(Ticket.class);
        verify(transaction, org.mockito.Mockito.times(2)).create(any(DocumentReference.class), ticketCaptor.capture());
        for (Ticket ticket : ticketCaptor.getAllValues()) {
            assertEquals(2000L, ticket.getPrice());
        }
    }

    @Test
    public void pyngPurchaseDoesNotDoubleCountSessionPromoDiscount() throws Exception {
        PyngCheckoutFulfilmentSession session = PyngCheckoutFulfilmentSession.builder()
                .price(2000)
                .discount(500)
                .fulfilmentEntityIds(List.of())
                .fulfilmentEntityMap(Map.of())
                .build();
        when(sessionSnapshot.exists()).thenReturn(true);
        fulfilmentSessions.when(() -> FulfilmentSession.fromFirestore(sessionSnapshot)).thenReturn(session);

        // FulfilmentSessionTicketWriter passes session discount in the discounts argument.
        EventTicketPurchaseService.fulfillCompletedEventTicketPurchase(
                transaction, "event-1", false, 2, 2000L, "ticket-1",
                "ada@example.com", "Ada", "session-1", null,
                null, 500L, null, null, PaymentProvider.PYNG);

        ArgumentCaptor<Order> orderCaptor = ArgumentCaptor.forClass(Order.class);
        verify(transaction).set(any(DocumentReference.class), orderCaptor.capture());
        assertEquals(500L, orderCaptor.getValue().getDiscounts());
    }

    @Test
    public void missingFulfilmentSessionFallsBackToProvidedUnitPriceAndDiscounts() throws Exception {
        when(sessionSnapshot.exists()).thenReturn(false);

        EventTicketPurchaseService.fulfillCompletedEventTicketPurchase(
                transaction, "event-1", false, 1, 1500L, "ticket-1",
                "ada@example.com", "Ada", "session-1", null,
                0L, 100L, "pi_1", "automatic", PaymentProvider.STRIPE);

        ArgumentCaptor<Order> orderCaptor = ArgumentCaptor.forClass(Order.class);
        verify(transaction).set(any(DocumentReference.class), orderCaptor.capture());
        assertEquals(100L, orderCaptor.getValue().getDiscounts());

        ArgumentCaptor<Ticket> ticketCaptor = ArgumentCaptor.forClass(Ticket.class);
        verify(transaction).create(any(DocumentReference.class), ticketCaptor.capture());
        assertEquals(1500L, ticketCaptor.getValue().getPrice());
    }
}
