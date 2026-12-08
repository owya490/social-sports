package com.functions.pricing.promo.models.responses;

import java.util.List;

import com.functions.pricing.promo.models.PromoRecord;

public record GetPromosResponse(List<PromoRecord> promos) {
}
