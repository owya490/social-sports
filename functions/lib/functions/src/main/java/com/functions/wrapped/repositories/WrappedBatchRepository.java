package com.functions.wrapped.repositories;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;

import com.functions.events.models.EventData;
import com.functions.events.models.EventMetadata;
import com.functions.firebase.services.FirebaseService.CollectionPaths;
import com.functions.tickets.models.Order;
import com.functions.tickets.models.Ticket;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;

public class WrappedBatchRepository {
    private static final int BATCH_SIZE = 200;
    private final Firestore db;

    public WrappedBatchRepository(Firestore db) {
        this.db = db;
    }

    public List<EventData> getEvents(List<String> ids) throws ExecutionException, InterruptedException {
        Map<String, EventData> events = new HashMap<>();
        // Search the same paths as EventsRepository, stopping at the first match for each ID.
        for (String path : CollectionPaths.EVENT_PATHS) {
            List<String> missing = ids.stream().filter(id -> !events.containsKey(id)).toList();
            if (missing.isEmpty()) {
                break;
            }
            events.putAll(read(path, missing, EventData.class));
        }
        events.forEach((id, event) -> event.setEventId(id));
        return ids.stream().map(events::get).filter(Objects::nonNull).toList();
    }

    public Map<String, EventMetadata> getMetadata(List<String> ids) throws ExecutionException, InterruptedException {
        return read(CollectionPaths.EVENTS_METADATA, ids, EventMetadata.class);
    }

    public Map<String, Order> getOrders(List<String> ids) throws ExecutionException, InterruptedException {
        Map<String, Order> orders = read(CollectionPaths.ORDERS, ids, Order.class);
        orders.forEach((id, order) -> order.setOrderId(id));
        return orders;
    }

    public Map<String, Ticket> getTickets(List<String> ids) throws ExecutionException, InterruptedException {
        Map<String, Ticket> tickets = read(CollectionPaths.TICKETS, ids, Ticket.class);
        tickets.forEach((id, ticket) -> ticket.setTicketId(id));
        return tickets;
    }

    private <T> Map<String, T> read(String path, List<String> ids, Class<T> type)
            throws ExecutionException, InterruptedException {
        List<String> unique = ids.stream().filter(id -> id != null && !id.isEmpty()).distinct().toList();
        Map<String, T> result = new HashMap<>();
        for (int start = 0; start < unique.size(); start += BATCH_SIZE) {
            int end = Math.min(start + BATCH_SIZE, unique.size());
            DocumentReference[] refs = unique.subList(start, end).stream()
                    .map(id -> db.collection(path).document(id))
                    .toArray(DocumentReference[]::new);
            // A failed batch must stop generation before the service saves incomplete totals.
            for (DocumentSnapshot snapshot : db.getAll(refs).get()) {
                if (snapshot.exists()) {
                    result.put(snapshot.getId(), snapshot.toObject(type));
                }
            }
        }
        return result;
    }
}
