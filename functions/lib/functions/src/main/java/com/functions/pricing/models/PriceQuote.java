package com.functions.pricing.models;

import java.util.List;

public record PriceQuote(
        long unitPriceCents,
        int quantity,
        long subtotalCents,
        long discountCents,
        long totalCents,
        List<String> appliedPromoNames) {
}
