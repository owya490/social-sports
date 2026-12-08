package com.functions.pricing.promo.models;

import javax.annotation.Nullable;

import com.google.cloud.Timestamp;

import lombok.Data;

/**
 * Stored at Promotions/{Active|InActive}/Public/{promoId}.
 * Active state lives on the Firestore path, not on this document.
 */
@Data
public class Promo {
    private String promoId;
    private String organiserId;
    private String name;
    private PromoType type;
    private PromoAmountType amountType;
    /** Cents for FLAT, whole percent (1-100) for PERCENT. */
    private Integer amount;
    @Nullable
    private Integer groupSize;
    @Nullable
    private Timestamp endsAt;
}
