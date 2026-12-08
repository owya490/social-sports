package com.functions.pricing.promo.models.requests;

import com.functions.pricing.promo.models.PromoAmountType;
import com.functions.pricing.promo.models.PromoType;
import com.google.cloud.Timestamp;

public record UpdatePromoRequest(
        String promoId,
        String name,
        PromoType type,
        PromoAmountType amountType,
        Integer amount,
        Integer groupSize,
        Timestamp endsAt,
        Boolean isActive,
        Boolean isPrivate) {
}
