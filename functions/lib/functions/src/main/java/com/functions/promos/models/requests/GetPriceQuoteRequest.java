package com.functions.promos.models.requests;

public record GetPriceQuoteRequest(
        String eventId,
        String eventTicketTypeId,
        Integer quantity) {
}
