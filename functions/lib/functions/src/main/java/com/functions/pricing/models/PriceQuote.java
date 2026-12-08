package com.functions.pricing.models;

import java.util.List;

public record PriceQuote(
        int unitPriceCents,
        int quantity,
        int subtotalCents,
        int discountCents,
        int totalCents,
        List<String> appliedPromoNames) {
}
