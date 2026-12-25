package com.functions.events.handlers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;

import java.util.HashMap;
import java.util.Map;

import org.junit.Test;

import com.functions.events.models.EventData;
import com.functions.events.models.EventTicketType;
import com.functions.events.models.requests.UpdateEventTicketTypeRequest;
import com.functions.events.models.requests.UpdateEventTicketTypeRequest.Action;
import com.functions.events.services.EventTicketTypeService;
import com.functions.firebase.services.FirebaseService;
import com.functions.global.exceptions.AuthorizationException;
import com.functions.global.models.AuthContext;
import com.google.api.core.ApiFutures;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Transaction;

public class UpdateEventTicketTypeHandlerTest {
    private final UpdateEventTicketTypeRequest request =
            new UpdateEventTicketTypeRequest("event", "general", Action.UPDATE, null, null, 12, null);

    private EventData eventWithVacancy(int vacancy) {
        EventTicketType ticket = new EventTicketType();
        ticket.setId("general");
        ticket.setCapacity(10);
        ticket.setVacancy(vacancy);
        EventData event = new EventData();
        event.setEventTicketTypes(new HashMap<>(Map.of("general", ticket)));
        return event;
    }

    @Test
    public void retryReadsTheLatestBookingCountAndChecksOwnership() throws Exception {
        Firestore db = mock(Firestore.class);
        DocumentReference ref = mock(DocumentReference.class);
        DocumentSnapshot snapshot = mock(DocumentSnapshot.class);
        Transaction transaction = mock(Transaction.class);
        when(db.document(anyString())).thenReturn(ref);
        when(transaction.get(ref)).thenReturn(ApiFutures.immediateFuture(snapshot));
        when(snapshot.exists()).thenReturn(true);
        when(snapshot.getReference()).thenReturn(ref);
        when(snapshot.getString("organiserId")).thenReturn("owner");
        when(snapshot.toObject(EventData.class)).thenReturn(eventWithVacancy(8), eventWithVacancy(5));

        try (var firebase = mockStatic(FirebaseService.class)) {
            firebase.when(FirebaseService::getFirestore).thenReturn(db);
            firebase.when(() -> FirebaseService.createFirestoreTransaction(any())).thenAnswer(call -> {
                Transaction.Function<?> callback = call.getArgument(0);
                callback.updateCallback(transaction);
                return callback.updateCallback(transaction);
            });

            var handler = new UpdateEventTicketTypeHandler();
            try {
                handler.handle(request, AuthContext.authenticated("other"));
                fail("Only the organiser can edit capacity");
            } catch (AuthorizationException expected) {
                verify(transaction, never()).update(eq(ref), anyMap());
            }

            var saved = handler.handle(request, AuthContext.authenticated("owner"));
            assertEquals(Integer.valueOf(12), saved.get("general").getCapacity());
            assertEquals(Integer.valueOf(7), saved.get("general").getVacancy());
            verify(transaction).update(ref, Map.of("eventTicketTypes.general", saved.get("general")));
        }
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsCapacityBelowBookings() {
        var edit = new UpdateEventTicketTypeRequest("event", "general", Action.UPDATE, null, null, 4, null);
        EventTicketTypeService.editTicketType(eventWithVacancy(5), edit);
    }

    @Test
    public void priceChangePreservesBookingsAndForm() {
        EventData event = eventWithVacancy(3);
        EventTicketType ticket = event.getEventTicketTypes().get("general");
        ticket.setFormId("form");
        var edit = new UpdateEventTicketTypeRequest("event", "general", Action.UPDATE, null, 500, null, null);
        EventTicketTypeService.editTicketType(event, edit);

        assertEquals(Integer.valueOf(500), ticket.getPrice());
        assertEquals(Integer.valueOf(3), ticket.getVacancy());
        assertEquals("form", ticket.getFormId());
    }

    @Test(expected = IllegalArgumentException.class)
    public void cannotDeleteAfterABooking() {
        EventData event = eventWithVacancy(5);
        var add = new UpdateEventTicketTypeRequest("event", "vip", Action.ADD, "VIP", 500, 4, null);
        EventTicketTypeService.editTicketType(event, add);
        assertEquals(Integer.valueOf(4), event.getEventTicketTypes().get("vip").getVacancy());

        var delete = new UpdateEventTicketTypeRequest("event", "general", Action.DELETE, null, null, null, null);
        EventTicketTypeService.editTicketType(event, delete);
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsCapacityWithoutTicketTypeId() {
        new UpdateEventTicketTypeRequest("event", null, Action.UPDATE, null, null, 12, null);
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsFormForDeletedTicketType() {
        var edit = new UpdateEventTicketTypeRequest("event", "vip", Action.SET_FORM, null, null, null, "form");
        EventTicketTypeService.editTicketType(eventWithVacancy(5), edit);
    }

    @Test
    public void updatesOnlyFormFields() {
        EventData event = eventWithVacancy(5);
        var ticket = event.getEventTicketTypes().get("general");
        ticket.setName("VIP");
        var attach = new UpdateEventTicketTypeRequest("event", "general", Action.SET_FORM, null, null, null, "form");
        assertEquals(Map.of("eventTicketTypes.general.formId", "form"),
                EventTicketTypeService.editTicketType(event, attach));
        assertEquals("form", ticket.getFormId());

        ticket.setName("General Admission");
        var detach = new UpdateEventTicketTypeRequest("event", "general", Action.SET_FORM, null, null, null, null);
        var updates = EventTicketTypeService.editTicketType(event, detach);
        Map<String, Object> expected = new HashMap<>();
        expected.put("eventTicketTypes.general.formId", null);
        expected.put("formId", null);
        assertEquals(expected, updates);
        assertEquals(Integer.valueOf(5), ticket.getVacancy());
    }
}
