package com.functions.wrapped.services;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.stream.IntStream;

import org.junit.Test;

import com.functions.events.models.EventData;
import com.functions.events.models.EventMetadata;
import com.functions.tickets.models.Order;
import com.functions.tickets.models.OrderAndTicketStatus;
import com.functions.tickets.models.Ticket;
import com.functions.wrapped.repositories.WrappedBatchRepository;
import com.google.api.core.ApiFutures;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;

public class WrappedBatchTest {
    private final Firestore db = mock(Firestore.class);
    private final WrappedBatchRepository repository = new WrappedBatchRepository(db);

    public WrappedBatchTest() {
        CollectionReference collection = mock(CollectionReference.class);
        DocumentReference ref = mock(DocumentReference.class);
        when(db.collection(anyString())).thenReturn(collection);
        when(collection.document(anyString())).thenReturn(ref);
    }

    @Test
    public void readsUniqueIdsInBatches() throws Exception {
        List<Integer> sizes = new ArrayList<>();
        when(db.getAll(any(DocumentReference[].class))).thenAnswer(call -> {
            sizes.add(call.getArguments().length);
            return ApiFutures.immediateFuture(List.of());
        });
        List<String> ids = new ArrayList<>(IntStream.range(0, 401).mapToObj(String::valueOf).toList());
        ids.add("0");
        repository.getTickets(ids);
        assertEquals(List.of(200, 200, 1), sizes);
    }

    @Test(expected = ExecutionException.class)
    public void propagatesFailedReads() throws Exception {
        when(db.getAll(any(DocumentReference[].class)))
                .thenReturn(ApiFutures.immediateFailedFuture(new IllegalStateException("Read failed")));
        repository.getEvents(List.of("event"));
    }

    private <T> DocumentSnapshot document(String id, Class<T> type, T value) {
        DocumentSnapshot snapshot = mock(DocumentSnapshot.class);
        when(snapshot.exists()).thenReturn(true);
        when(snapshot.getId()).thenReturn(id);
        when(snapshot.toObject(type)).thenReturn(value);
        return snapshot;
    }

    @Test
    public void matchesBookingsByIdAcrossEventsAndSkipsRejectedOrders() throws Exception {
        EventMetadata first = new EventMetadata();
        first.setOrderIds(List.of("a", "rejected"));
        EventMetadata second = new EventMetadata();
        second.setOrderIds(List.of("b"));
        Order a = new Order();
        a.setTickets(List.of("one"));
        Order b = new Order();
        b.setTickets(List.of("two"));
        Order rejected = new Order();
        rejected.setStatus(OrderAndTicketStatus.REJECTED);
        rejected.setTickets(List.of("three"));

        var active = document("first", EventData.class, new EventData());
        var privateEvent = document("second", EventData.class, new EventData());
        var metadata = List.of(document("second", EventMetadata.class, second), document("first", EventMetadata.class, first));
        var orders = List.of(document("b", Order.class, b), document("a", Order.class, a),
                document("rejected", Order.class, rejected));
        var tickets = List.of(document("two", Ticket.class, new Ticket()), document("one", Ticket.class, new Ticket()));
        when(db.getAll(any(DocumentReference[].class)))
                .thenReturn(ApiFutures.immediateFuture(List.of(active)))
                .thenReturn(ApiFutures.immediateFuture(List.of(privateEvent)))
                .thenReturn(ApiFutures.immediateFuture(metadata))
                .thenReturn(ApiFutures.immediateFuture(orders))
                .thenAnswer(call -> {
                    assertEquals(2, call.getArguments().length);
                    return ApiFutures.immediateFuture(tickets);
                });

        var events = repository.getEvents(List.of("first", "second"));
        var bookings = WrappedService.buildEventOrderTicketMap(events, repository);
        assertEquals(1, bookings.get("first").size());
        assertEquals("one", bookings.get("first").get(a).get(0).getTicketId());
        assertEquals("two", bookings.get("second").get(b).get(0).getTicketId());
    }
}
