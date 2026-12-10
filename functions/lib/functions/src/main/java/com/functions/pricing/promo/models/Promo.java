package com.functions.pricing.promo.models;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * Stored at Promotions/{Active|InActive}/Public/{promoId}.
 * Active state is stored on the Firestore path, not on this document.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY, property = "type", visible = true)
@JsonSubTypes({
        @JsonSubTypes.Type(value = GroupDealPromo.class, name = "GROUP_DEAL"),
        @JsonSubTypes.Type(value = EarlyBirdPromo.class, name = "EARLY_BIRD")
})
public interface Promo {
    String getPromoId();
    void setPromoId(String promoId);
    String getOrganiserId();
    String getName();
    PromoType getType();
    PromoAmountType getAmountType();
    /** Cents for FLAT, whole percent (1-100) for PERCENT. */
    Integer getAmount();

    default void validate() {
        if (getName() == null || getName().isBlank()) {
            throw new IllegalArgumentException("Promo name is required");
        }
        if (getAmountType() == null) {
            throw new IllegalArgumentException("Promo amountType is required");
        }
        if (getAmount() == null || getAmount() <= 0) {
            throw new IllegalArgumentException("Promo amount must be greater than 0");
        }
        if (getAmountType() == PromoAmountType.PERCENT && getAmount() > 100) {
            throw new IllegalArgumentException("Percent discount cannot exceed 100");
        }
    }

    default boolean isAvailableAt(Instant now) {
        return true;
    }

    long calculateDiscount(long runningTotal, int quantity, Instant now);
}
