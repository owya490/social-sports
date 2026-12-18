package com.functions.wallet;

import static com.functions.tickets.models.OrderAndTicketStatus.APPROVED;

import com.functions.events.models.EventData;
import com.functions.events.repositories.EventsRepository;
import com.functions.tickets.models.Order;
import com.functions.tickets.models.Ticket;
import com.functions.tickets.repositories.OrdersRepository;
import com.functions.tickets.repositories.TicketsRepository;
import com.google.cloud.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

record WalletOrder(Order order, EventData event, List<Ticket> tickets) {
    private static final ZoneId SYDNEY = ZoneId.of("Australia/Sydney");

    static Optional<WalletOrder> load(String id) {
        Order order = OrdersRepository.getOrderById(id).orElse(null);
        if (order == null || order.getStatus() != APPROVED) return Optional.empty();
        List<String> ids = order.getTickets();
        if (ids == null || ids.isEmpty() || ids.size() > 25 || ids.stream().distinct().count() != ids.size()) {
            return Optional.empty();
        }
        List<Ticket> tickets = TicketsRepository.getTicketsByIds(ids);
        if (tickets.size() != ids.size() || tickets.stream().anyMatch(t -> !id.equals(t.getOrderId())
                || t.getEventId() == null || !ids.contains(t.getTicketId()))
                || tickets.stream().map(Ticket::getEventId).distinct().count() != 1) return Optional.empty();
        List<Ticket> approved = tickets.stream().filter(t -> t.getStatus() == APPROVED).toList();
        if (approved.isEmpty()) return Optional.empty();
        return EventsRepository.getActiveEventById(approved.get(0).getEventId())
                .filter(e -> Boolean.TRUE.equals(e.getIsActive()) && e.getStartDate() != null)
                .map(e -> new WalletOrder(order, e, approved))
                .filter(data -> data.expires().isAfter(Instant.now()));
    }

    static Instant expiry(Timestamp date) {
        return date.toDate().toInstant().atZone(SYDNEY).toLocalDate()
                .plusDays(1).atStartOfDay(SYDNEY).minusSeconds(1).toInstant();
    }

    Instant expires() {
        return expiry(event.getEndDate() == null ? event.getStartDate() : event.getEndDate());
    }

    ZonedDateTime start() {
        return event.getStartDate().toDate().toInstant().atZone(SYDNEY);
    }

    ZonedDateTime end() {
        return event.getEndDate() == null ? null : event.getEndDate().toDate().toInstant().atZone(SYDNEY);
    }

    static String ticketType(Ticket ticket) {
        String name = ticket.getEventTicketTypeName();
        return name == null || name.isBlank() ? "General Admission" : name;
    }
}
