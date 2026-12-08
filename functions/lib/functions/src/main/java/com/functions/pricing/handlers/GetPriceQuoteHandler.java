package com.functions.pricing.handlers;

import java.time.Instant;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.functions.events.models.EventData;
import com.functions.events.models.ResolvedEventTicketType;
import com.functions.events.repositories.EventsRepository;
import com.functions.events.services.EventTicketTypeService;
import com.functions.global.exceptions.NotFoundException;
import com.functions.global.models.AuthContext;
import com.functions.global.models.Handler;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.pricing.models.PriceQuote;
import com.functions.pricing.models.requests.GetPriceQuoteRequest;
import com.functions.pricing.services.PricingService;
import com.functions.utils.JavaUtils;

public class GetPriceQuoteHandler implements Handler<GetPriceQuoteRequest, PriceQuote> {

    @Override
    public GetPriceQuoteRequest parse(UnifiedRequest data) {
        try {
            return JavaUtils.objectMapper.treeToValue(data.data(), GetPriceQuoteRequest.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to parse price quote request", e);
        }
    }

    @Override
    public PriceQuote handle(GetPriceQuoteRequest request, AuthContext authContext) {
        if (request == null || request.eventId() == null || request.eventId().isBlank()) {
            throw new IllegalArgumentException("eventId is required");
        }
        if (request.quantity() == null || request.quantity() < 1) {
            throw new IllegalArgumentException("quantity must be at least 1");
        }
        EventData eventData = EventsRepository.getActiveEventById(request.eventId())
                .orElseThrow(() -> new NotFoundException("Event not found: " + request.eventId()));
        ResolvedEventTicketType ticketType = EventTicketTypeService.resolveById(
                eventData, request.eventTicketTypeId());
        return PricingService.quote(eventData, ticketType, request.quantity(), Instant.now(), null);
    }
}
