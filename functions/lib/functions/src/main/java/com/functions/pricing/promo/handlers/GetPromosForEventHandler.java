package com.functions.pricing.promo.handlers;

import java.time.Instant;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.functions.events.models.EventData;
import com.functions.events.repositories.EventsRepository;
import com.functions.global.exceptions.NotFoundException;
import com.functions.global.models.AuthContext;
import com.functions.global.models.Handler;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.pricing.promo.models.requests.GetPromosForEventRequest;
import com.functions.pricing.promo.models.responses.GetPromosForEventResponse;
import com.functions.pricing.promo.services.PromoService;
import com.functions.utils.JavaUtils;

public class GetPromosForEventHandler implements Handler<GetPromosForEventRequest, GetPromosForEventResponse> {

    @Override
    public GetPromosForEventRequest parse(UnifiedRequest data) {
        try {
            return JavaUtils.objectMapper.treeToValue(data.data(), GetPromosForEventRequest.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to parse get promos for event request", e);
        }
    }

    @Override
    public GetPromosForEventResponse handle(GetPromosForEventRequest request, AuthContext authContext) {
        if (request == null || request.eventId() == null || request.eventId().isBlank()) {
            throw new IllegalArgumentException("eventId is required");
        }
        EventData eventData = EventsRepository.getActiveEventById(request.eventId())
                .orElseThrow(() -> new NotFoundException("Event not found: " + request.eventId()));
        return new GetPromosForEventResponse(PromoService.getActivePromosForEvent(eventData, Instant.now()));
    }
}
