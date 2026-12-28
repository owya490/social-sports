package com.functions.fulfilment.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.Test;

import com.functions.events.models.EventData;
import com.functions.events.models.EventMetadata;
import com.functions.events.models.ResolvedEventTicketType;
import com.functions.events.repositories.EventTicketTypeRepository;
import com.functions.events.repositories.EventsRepository;
import com.functions.events.services.EventTicketTypeService;
import com.functions.firebase.services.FirebaseService;
import com.functions.forms.models.FormResponse;
import com.functions.forms.repositories.FormsRepository;
import com.functions.forms.services.FormsUtils;
import com.functions.fulfilment.models.PaymentProvider;
import com.functions.fulfilment.models.fulfilmentSession.FulfilmentSession;
import com.functions.fulfilment.models.fulfilmentSession.FulfilmentSessionStatus;
import com.functions.fulfilment.repositories.FulfilmentSessionRepository;
import com.functions.stripe.services.EventTicketPurchaseService;
import com.google.api.core.ApiFutures;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Transaction;

public class FulfilmentSessionTicketWriterTest {

    @Test
    public void completionCopiesFormsAndArchivesOnce() throws Exception {
        FulfilmentSession session = session(true);
        Transaction tx = mock(Transaction.class);
        DocumentReference metadataRef = mock(DocumentReference.class);
        EventMetadata metadata = new EventMetadata();
        FormResponse response = mock(FormResponse.class);
        try (var firebase = mockStatic(FirebaseService.class);
                var events = mockStatic(EventsRepository.class);
                var sessions = mockStatic(FulfilmentSessionRepository.class);
                var forms = mockStatic(FormsRepository.class);
                var copies = mockStatic(FormsUtils.class);
                var purchases = mockStatic(EventTicketPurchaseService.class)) {
            firebase.when(() -> FirebaseService.createFirestoreTransaction(any()))
                    .thenAnswer(call -> ((Transaction.Function<?>) call.getArgument(0)).updateCallback(tx));
            events.when(() -> EventsRepository.getEventMetadataDocumentReference("event-1")).thenReturn(metadataRef);
            mockRedelivery(tx, metadataRef);
            forms.when(() -> FormsRepository.getTempFormResponseById("form-1", "event-1", "resp-1", Optional.of(tx)))
                    .thenReturn(response);
            purchases.when(() -> EventTicketPurchaseService.fulfillCompletedEventTicketPurchase(
                    tx, session, 1, "general", PaymentProvider.STRIPE))
                    .thenReturn(new EventTicketPurchaseService.MintedPurchase("order", metadata, metadataRef));

            assertEquals("order", FulfilmentSessionTicketWriter.createTicketsAndOrder(session));
            assertNull(FulfilmentSessionTicketWriter.createTicketsAndOrder(session));
            assertEquals(List.of("session-1"), metadata.getCompletedFulfilmentSessionIds());
            copies.verify(() -> FormsUtils.copyTempFormResponseToSubmittedWithData(response, Optional.of(tx)));
            sessions.verify(() -> FulfilmentSessionRepository.archiveFulfilmentSession(session, tx));
        }
    }

    @Test
    public void expiryRestoresAvailabilityAndArchivesOnce() throws Exception {
        assertExpiry(false);
    }

    @Test
    public void deletedEventArchivesWithoutRestocking() throws Exception {
        assertExpiry(true);
    }

    private void assertExpiry(boolean deleted) throws Exception {
        FulfilmentSession session = session(true);
        session.setStatus(FulfilmentSessionStatus.EXPIRED);
        Transaction tx = mock(Transaction.class);
        DocumentReference metadataRef = mock(DocumentReference.class);
        DocumentReference eventRef = mock(DocumentReference.class);
        EventData event = new EventData();
        ResolvedEventTicketType type = mock(ResolvedEventTicketType.class);
        try (var firebase = mockStatic(FirebaseService.class);
                var events = mockStatic(EventsRepository.class);
                var sessions = mockStatic(FulfilmentSessionRepository.class);
                var forms = mockStatic(FormsRepository.class);
                var types = mockStatic(EventTicketTypeService.class);
                var tickets = mockStatic(EventTicketTypeRepository.class)) {
            firebase.when(() -> FirebaseService.createFirestoreTransaction(any()))
                    .thenAnswer(call -> ((Transaction.Function<?>) call.getArgument(0)).updateCallback(tx));
            events.when(() -> EventsRepository.getEventMetadataDocumentReference("event-1")).thenReturn(metadataRef);
            mockRedelivery(tx, metadataRef);
            events.when(() -> EventsRepository.getEventById("event-1", Optional.of(tx)))
                    .thenReturn(deleted ? Optional.empty() : Optional.of(event));
            events.when(() -> EventsRepository.deletedEventExists("event-1", Optional.of(tx))).thenReturn(deleted);
            events.when(() -> EventsRepository.getEventDocumentReferenceInTransaction("event-1", tx)).thenReturn(eventRef);
            types.when(() -> EventTicketTypeService.resolveById(event, "general")).thenReturn(type);

            assertTrue(FulfilmentSessionTicketWriter.refundVacancy(session));
            if (deleted) {
                DocumentSnapshot missing = mock(DocumentSnapshot.class);
                when(tx.get(metadataRef)).thenReturn(ApiFutures.immediateFuture(missing));
                sessions.when(() -> FulfilmentSessionRepository.isArchived("session-1", tx)).thenReturn(true);
                assertFalse(FulfilmentSessionTicketWriter.refundVacancy(session));
                tickets.verifyNoInteractions();
            } else {
                assertFalse(FulfilmentSessionTicketWriter.refundVacancy(session));
                tickets.verify(() -> EventTicketTypeRepository.incrementVacancy(tx, eventRef, type, 1));
            }
            forms.verify(() -> FormsRepository.deleteTempFormResponse("form-1", "event-1", "resp-1", Optional.of(tx)));
            sessions.verify(() -> FulfilmentSessionRepository.archiveFulfilmentSession(session, tx));
        }
    }

    private void mockRedelivery(Transaction tx, DocumentReference metadataRef) throws Exception {
        DocumentSnapshot snapshot = mock(DocumentSnapshot.class);
        when(tx.get(metadataRef)).thenReturn(ApiFutures.immediateFuture(snapshot));
        when(snapshot.get("completedFulfilmentSessionIds")).thenReturn(List.of(), List.of("session-1"));
    }


    @Test
    public void sessionIdIsRecordedWithoutCheckoutSessionIds() {
        EventMetadata metadata = new EventMetadata();
        metadata.setCompletedStripeCheckoutSessionIds(new ArrayList<>(List.of("cs_existing")));

        FulfilmentSessionTicketWriter.prepareCompletedSessionMetadata(metadata, "session-1");
        FulfilmentSessionTicketWriter.prepareCompletedSessionMetadata(metadata, "session-1");

        assertEquals(List.of("session-1"), metadata.getCompletedFulfilmentSessionIds());
        assertEquals(List.of("cs_existing"), metadata.getCompletedStripeCheckoutSessionIds());
    }

    @Test
    public void endEntityIdFindsTheEndStep() throws Exception {
        assertEquals("end-1", FulfilmentSessionTicketWriter.endEntityId(session(true)));
        assertNull(FulfilmentSessionTicketWriter.endEntityId(session(false)));
    }

    @Test
    public void paymentProviderFollowsStripeAndPyngSessionTypes() throws Exception {
        assertEquals(PaymentProvider.STRIPE, FulfilmentSessionTicketWriter.paymentProvider(session("CHECKOUT")));
        assertEquals(PaymentProvider.STRIPE, FulfilmentSessionTicketWriter.paymentProvider(session("BOOKING_APPROVAL")));
        assertEquals(PaymentProvider.PYNG, FulfilmentSessionTicketWriter.paymentProvider(session("PYNG_CHECKOUT")));
        assertNull(FulfilmentSessionTicketWriter.paymentProvider(session("WAITLIST")));
    }

    private static FulfilmentSession session(boolean includeEnd) throws Exception {
        return session("CHECKOUT", includeEnd);
    }

    private static FulfilmentSession session(String type) throws Exception {
        return session(type, true);
    }

    private static FulfilmentSession session(String type, boolean includeEnd) throws Exception {
        String endEntity = includeEnd
                ? """
                        , "end-1": { "type": "END" }
                  """
                : "";
        String endId = includeEnd ? ", \"end-1\"" : "";
        String json = """
                {
                  "id": "session-1",
                  "type": "%s",
                  "status": "COMPLETED",
                  "purchaserEmail": "ada@example.com",
                  "numTickets": 1,
                  "price": 1000,
                  "eventTicketTypeId": "general",
                  "eventData": { "eventId": "event-1", "isPrivate": false },
                  "fulfilmentEntityIds": ["forms-1"%s],
                  "fulfilmentEntityMap": {
                    "forms-1": {
                      "type": "FORMS",
                      "formId": "form-1",
                      "eventId": "event-1",
                      "formResponseId": "resp-1"
                    }%s
                  }
                }
                """.formatted(type, endId, endEntity);
        return FulfilmentSession.fromJson(json);
    }
}
