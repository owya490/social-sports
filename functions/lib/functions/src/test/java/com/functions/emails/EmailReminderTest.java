package com.functions.emails;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.Test;
import org.mockito.MockedStatic;

import com.functions.events.models.EventMetadata;
import com.functions.events.repositories.EventsRepository;
import com.functions.firebase.services.FirebaseService.CollectionPaths;
import com.functions.firebase.services.FirebaseService;
import com.functions.tickets.models.Order;
import com.functions.tickets.models.OrderAndTicketStatus;
import com.functions.tickets.models.Ticket;
import com.google.api.core.ApiFutures;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.QueryDocumentSnapshot;
import com.google.cloud.firestore.QuerySnapshot;

public class EmailReminderTest {

    @Test
    public void continuesWithPublicAndPrivateRemindersAfterOneSendFails() throws Exception {
        LocalDate tomorrow = LocalDate.of(2026, 12, 2);
        Timestamp tomorrowStart = timestampOf("2026-12-02T07:00:00Z"); // 18:00 AEDT
        Timestamp tomorrowEnd = timestampOf("2026-12-02T09:00:00Z"); // 20:00 AEDT

        QueryDocumentSnapshot pubTomorrow = mockEventDoc("pub-1", "Tuesday Volleyball", "Sydney Olympic Park",
                tomorrowStart, tomorrowEnd);
        QueryDocumentSnapshot privTomorrow = mockEventDoc("priv-1", "Private Futsal", "Alexandria",
                tomorrowStart, tomorrowEnd);

        Map<String, DocumentSnapshot> metadataDocs = Map.of(
                "pub-1", mockMetadataDoc(List.of("ord-1", "ord-2", "ord-3")),
                "priv-1", mockMetadataDoc(List.of("ord-4")));
        Map<String, DocumentSnapshot> orderDocs = Map.of(
                "ord-1", mockOrderDoc(OrderAndTicketStatus.APPROVED, "bob@example.com", "  Charlie  ", List.of("t-missing", "t-1", "t-extra")),
                "ord-2", mockOrderDoc(OrderAndTicketStatus.APPROVED, "bob@example.com", "Alice", List.of("t-2")),
                "ord-3", mockOrderDoc(OrderAndTicketStatus.APPROVED, "amy@example.com", "   ", List.of("t-3")),
                "ord-4", mockOrderDoc(OrderAndTicketStatus.APPROVED, "dan@example.com", "Dan", List.of("t-4")));
        Map<String, DocumentSnapshot> ticketDocs = Map.of(
                "t-missing", missingDoc(),
                "t-1", mockTicketDoc("pub-1", OrderAndTicketStatus.APPROVED),
                "t-2", mockTicketDoc("pub-1", OrderAndTicketStatus.APPROVED),
                "t-3", mockTicketDoc("pub-1", OrderAndTicketStatus.APPROVED),
                "t-4", mockTicketDoc("priv-1", OrderAndTicketStatus.APPROVED));

        Firestore db = mockFirestore(
                List.of(pubTomorrow),
                List.of(privTomorrow),
                metadataDocs,
                orderDocs,
                ticketDocs);

        DocumentReference extraTicket = mock(DocumentReference.class);
        when(db.collection(CollectionPaths.TICKETS).document("t-extra")).thenReturn(extraTicket);

        List<SentEmail> sentEmails = new ArrayList<>();
        try (MockedStatic<FirebaseService> firebase = mockStatic(FirebaseService.class);
                MockedStatic<EmailClient> emailClientMock = mockStatic(EmailClient.class)) {
            emailClientMock.when(() -> EmailClient.sendEmailWithLoopsWithRetries(
                    any(EmailTemplateType.class), anyString(), any()))
                    .thenAnswer(invocation -> {
                        sentEmails.add(new SentEmail(
                                invocation.getArgument(0),
                                invocation.getArgument(1),
                                invocation.getArgument(2)));
                        return sentEmails.size() > 1;
                    });

            firebase.when(FirebaseService::getFirestore).thenReturn(db);
            EmailReminderService.sendRemindersFor(tomorrow);
        }

        verify(extraTicket, never()).get();
        assertEquals(3, sentEmails.size());

        SentEmail first = sentEmails.get(0);
        assertEquals(EmailTemplateType.EVENT_REMINDER, first.templateType());
        assertEquals("cm5dwlbsj034sasyzg1w6sg39", first.templateType().templateId);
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

        SentEmail third = sentEmails.get(2);
        assertEquals("dan@example.com", third.email());
        assertEquals("Dan", third.variables().get("name"));
        assertEquals("priv-1", third.variables().get("eventId"));
    }

    @Test
    public void queriesBothCollectionsBetweenSydneyMidnightsOnDaylightSavingChanges() throws Exception {
        Firestore db = mockFirestore(List.of(), List.of(), Map.of(), Map.of(), Map.of());
        try (var firebase = mockStatic(FirebaseService.class)) {
            firebase.when(FirebaseService::getFirestore).thenReturn(db);
            ZoneId sydney = ZoneId.of("Australia/Sydney");
            EventsRepository.getActiveEventsStartingOn(LocalDate.of(2026, 4, 5), sydney);
            EventsRepository.getActiveEventsStartingOn(LocalDate.of(2026, 10, 4), sydney);
        }

        DocumentReference active = db.collection(CollectionPaths.EVENTS).document(CollectionPaths.ACTIVE);
        for (String visibility : List.of(CollectionPaths.PUBLIC, CollectionPaths.PRIVATE)) {
            CollectionReference events = active.collection(visibility);
            verify(events).whereGreaterThanOrEqualTo("startDate", timestampOf("2026-04-04T13:00:00Z"));
            verify(events).whereLessThan("startDate", timestampOf("2026-04-05T14:00:00Z"));
            verify(events).whereGreaterThanOrEqualTo("startDate", timestampOf("2026-10-03T14:00:00Z"));
            verify(events).whereLessThan("startDate", timestampOf("2026-10-04T13:00:00Z"));
        }
    }

    @Test
    public void skipsEventsWithMissingOrInvalidDatesAndDefaultsMissingFields() throws Exception {
        LocalDate tomorrow = LocalDate.of(2026, 12, 2);
        Timestamp tomorrowStart = timestampOf("2026-12-02T07:00:00Z");
        Timestamp tomorrowEnd = timestampOf("2026-12-02T08:00:00Z");

        QueryDocumentSnapshot missingStart = mockEventDoc("missing-start", "No Start", "Park", null, tomorrowEnd);
        QueryDocumentSnapshot invalidStart = mock(QueryDocumentSnapshot.class);
        when(invalidStart.getId()).thenReturn("invalid-start");
        when(invalidStart.get("startDate")).thenReturn("not a timestamp");
        QueryDocumentSnapshot missingEnd = mockEventDoc("missing-end", "No End", "Park", tomorrowStart, null);
        QueryDocumentSnapshot minimalValid = mockEventDoc("minimal-valid", null, null, tomorrowStart, tomorrowEnd);

        Firestore db = mockFirestore(
                List.of(missingStart, invalidStart, missingEnd, minimalValid),
                List.of(),
                Map.of("minimal-valid", missingDoc()),
                Map.of(),
                Map.of());

        try (var firebase = mockStatic(FirebaseService.class)) {
            firebase.when(FirebaseService::getFirestore).thenReturn(db);
            var events = EventsRepository.getActiveEventsStartingOn(tomorrow, ZoneId.of("Australia/Sydney"));
            assertEquals(List.of(new EventsRepository.ReminderEvent(
                    "minimal-valid", "", "", tomorrowStart, tomorrowEnd)), events);
        }
    }

    @Test
    public void filtersPurchasersByApprovedOrdersAndTicketsAndDeduplicatesNames() {
        Map<String, DocumentSnapshot> metadataDocs = Map.of(
                "ev-1", mockMetadataDoc(List.of(
                        "missing-order",
                        "pending-order",
                        "no-tickets-order",
                        "wrong-event-order",
                        "pending-ticket-order",
                        "missing-ticket-order",
                        "missing-email-order",
                        "dup-1",
                        "dup-2",
                        "null-name-order")));

        Map<String, DocumentSnapshot> orderDocs = new HashMap<>();
        orderDocs.put("missing-order", missingDoc());
        orderDocs.put("pending-order", mockOrderDoc(OrderAndTicketStatus.PENDING, "pending@example.com", "Pending", List.of("t-ok")));
        orderDocs.put("no-tickets-order", mockOrderDoc(OrderAndTicketStatus.APPROVED, "none@example.com", "None", List.of()));
        orderDocs.put("wrong-event-order", mockOrderDoc(OrderAndTicketStatus.APPROVED, "wrong@example.com", "Wrong", List.of("t-other")));
        orderDocs.put("pending-ticket-order", mockOrderDoc(OrderAndTicketStatus.APPROVED, "pt@example.com", "PT", List.of("t-pending")));
        orderDocs.put("missing-ticket-order", mockOrderDoc(OrderAndTicketStatus.APPROVED, "mt@example.com", "MT", List.of("t-missing")));
        orderDocs.put("missing-email-order", mockOrderDoc(OrderAndTicketStatus.APPROVED, "", "No Email", List.of("t-ok")));
        orderDocs.put("dup-1", mockOrderDoc(OrderAndTicketStatus.APPROVED, "same@example.com", "Sam", List.of("t-ok")));
        orderDocs.put("dup-2", mockOrderDoc(OrderAndTicketStatus.APPROVED, "same@example.com", "  Sam  ", List.of("t-ok")));
        orderDocs.put("null-name-order", mockOrderDoc(OrderAndTicketStatus.APPROVED, "noname@example.com", null, List.of("t-ok")));

        Map<String, DocumentSnapshot> ticketDocs = Map.of(
                "t-ok", mockTicketDoc("ev-1", OrderAndTicketStatus.APPROVED),
                "t-other", mockTicketDoc("ev-other", OrderAndTicketStatus.APPROVED),
                "t-pending", mockTicketDoc("ev-1", OrderAndTicketStatus.PENDING),
                "t-missing", missingDoc());

        Firestore db = mockFirestore(List.of(), List.of(), metadataDocs, orderDocs, ticketDocs);
        try (var firebase = mockStatic(FirebaseService.class)) {
            firebase.when(FirebaseService::getFirestore).thenReturn(db);
            assertEquals(Map.of(
                    "noname@example.com", Set.of("noname@example.com"),
                    "same@example.com", Set.of("Sam")), EmailReminderService.getPurchasers("ev-1"));
        }
    }

    @Test
    public void getPurchasersReturnsEmptyMapWhenMetadataReadFails() {
        Firestore db = mock(Firestore.class);
        DocumentReference docRef = mock(DocumentReference.class);
        when(db.document(CollectionPaths.EVENTS_METADATA + "/ev-err")).thenReturn(docRef);
        when(docRef.get()).thenReturn(ApiFutures.immediateFailedFuture(new RuntimeException("boom")));

        try (var firebase = mockStatic(FirebaseService.class)) {
            firebase.when(FirebaseService::getFirestore).thenReturn(db);
            assertTrue(EmailReminderService.getPurchasers("ev-err").isEmpty());
        }
    }

    private static Timestamp timestampOf(String isoInstant) {
        Instant instant = Instant.parse(isoInstant);
        return Timestamp.ofTimeSecondsAndNanos(instant.getEpochSecond(), instant.getNano());
    }

    private static QueryDocumentSnapshot mockEventDoc(
            String id, String name, String location, Timestamp startDate, Timestamp endDate) {
        QueryDocumentSnapshot doc = mock(QueryDocumentSnapshot.class);
        when(doc.getId()).thenReturn(id);
        when(doc.exists()).thenReturn(true);
        when(doc.get("name")).thenReturn(name);
        when(doc.get("location")).thenReturn(location);
        when(doc.get("startDate")).thenReturn(startDate);
        when(doc.get("endDate")).thenReturn(endDate);
        return doc;
    }

    private static DocumentSnapshot missingDoc() {
        DocumentSnapshot doc = mock(DocumentSnapshot.class);
        when(doc.exists()).thenReturn(false);
        return doc;
    }

    private static DocumentSnapshot mockMetadataDoc(List<String> orderIds) {
        EventMetadata metadata = new EventMetadata();
        metadata.setOrderIds(orderIds);
        DocumentSnapshot doc = mock(DocumentSnapshot.class);
        when(doc.exists()).thenReturn(true);
        when(doc.toObject(EventMetadata.class)).thenReturn(metadata);
        return doc;
    }

    private static DocumentSnapshot mockOrderDoc(
            OrderAndTicketStatus status, String email, String fullName, List<String> ticketIds) {
        Order order = new Order();
        order.setStatus(status);
        order.setEmail(email);
        order.setFullName(fullName);
        order.setTickets(ticketIds);
        DocumentSnapshot doc = mock(DocumentSnapshot.class);
        when(doc.exists()).thenReturn(true);
        when(doc.toObject(Order.class)).thenReturn(order);
        return doc;
    }

    private static DocumentSnapshot mockTicketDoc(String eventId, OrderAndTicketStatus status) {
        Ticket ticket = new Ticket();
        ticket.setEventId(eventId);
        ticket.setStatus(status);
        DocumentSnapshot doc = mock(DocumentSnapshot.class);
        when(doc.exists()).thenReturn(true);
        when(doc.toObject(Ticket.class)).thenReturn(ticket);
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
        for (CollectionReference events : List.of(publicCol, privateCol)) {
            when(events.whereGreaterThanOrEqualTo(eq("startDate"), any(Timestamp.class)))
                    .thenReturn(events);
            when(events.whereLessThan(eq("startDate"), any(Timestamp.class)))
                    .thenReturn(events);
            when(events.select("name", "location", "startDate", "endDate")).thenReturn(events);
        }
        when(publicCol.get()).thenReturn(ApiFutures.immediateFuture(publicQuery));
        when(privateCol.get()).thenReturn(ApiFutures.immediateFuture(privateQuery));
        when(publicQuery.getDocuments()).thenReturn(publicEvents);
        when(privateQuery.getDocuments()).thenReturn(privateEvents);

        metadataDocs.forEach((id, doc) -> {
            DocumentReference ref = mock(DocumentReference.class);
            when(db.document(CollectionPaths.EVENTS_METADATA + "/" + id)).thenReturn(ref);
            when(ref.get()).thenReturn(ApiFutures.immediateFuture(doc));
        });
        stubRootCollection(db, CollectionPaths.ORDERS, orderDocs);
        stubRootCollection(db, CollectionPaths.TICKETS, ticketDocs);

        return db;
    }

    private static void stubRootCollection(
            Firestore db, String collectionPath, Map<String, DocumentSnapshot> docs) {
        CollectionReference collection = mock(CollectionReference.class);
        when(db.collection(collectionPath)).thenReturn(collection);
        for (Map.Entry<String, DocumentSnapshot> entry : docs.entrySet()) {
            DocumentReference docRef = mock(DocumentReference.class);
            when(collection.document(entry.getKey())).thenReturn(docRef);
            when(docRef.get()).thenReturn(ApiFutures.immediateFuture(entry.getValue()));
        }
    }

    private record SentEmail(EmailTemplateType templateType, String email, Map<String, String> variables) {
    }
}
