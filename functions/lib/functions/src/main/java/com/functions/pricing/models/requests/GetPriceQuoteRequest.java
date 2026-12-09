package com.functions.pricing.models.requests;

public record GetPriceQuoteRequest(
        String eventId,
        String eventTicketTypeId,
        Integer quantity) {
}
