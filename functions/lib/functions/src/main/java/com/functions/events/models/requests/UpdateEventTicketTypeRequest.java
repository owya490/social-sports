package com.functions.events.models.requests;

public record UpdateEventTicketTypeRequest(
        String eventId,
        String ticketTypeId,
        Action action,
        String name,
        Integer price,
        Integer capacity) {
    public UpdateEventTicketTypeRequest {
        if (eventId == null || eventId.isBlank() || eventId.contains("/") || action == null) {
            throw new IllegalArgumentException("A valid event ID and action are required");
        }
        if (name != null && name.isBlank()) throw new IllegalArgumentException("Ticket name is required");
        if (price != null && price < 0) throw new IllegalArgumentException("Price cannot be negative");
        if (capacity != null && capacity < 0) throw new IllegalArgumentException("Capacity cannot be negative");
    }

    public enum Action { ADD, UPDATE, DELETE }
}
