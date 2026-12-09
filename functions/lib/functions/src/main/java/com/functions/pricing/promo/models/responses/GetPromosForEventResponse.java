package com.functions.pricing.promo.models.responses;

import java.util.List;
import java.util.Map;

import com.functions.pricing.promo.models.Promo;

public record GetPromosForEventResponse(Map<String, List<Promo>> promosByTicketType) {
}
