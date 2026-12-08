package com.functions.promos.models.requests;

import com.functions.promos.models.PromoAmountType;
import com.functions.promos.models.PromoType;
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
