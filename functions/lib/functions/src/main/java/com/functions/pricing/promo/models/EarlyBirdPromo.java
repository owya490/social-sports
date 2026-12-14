package com.functions.pricing.promo.models;

import java.time.Instant;

import com.google.cloud.Timestamp;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class EarlyBirdPromo implements Promo {
    private String promoId;
    private String organiserId;
    private String name;
    private PromoType type = PromoType.EARLY_BIRD;
    private PromoAmountType amountType;
    private Integer amount;
    private Timestamp endsAt;

    public EarlyBirdPromo(
            String organiserId,
            String name,
            PromoAmountType amountType,
            Integer amount,
            Timestamp endsAt) {
        this.organiserId = organiserId;
        this.name = name;
        this.amountType = amountType;
        this.amount = amount;
        this.endsAt = endsAt;
    }

    @Override
    public void validate() {
        Promo.super.validate();
        if (endsAt == null) {
            throw new IllegalArgumentException("Early bird end date is required");
        }
    }

    @Override
    public boolean isAvailableAt(Instant now) {
        return endsAt != null && now.isBefore(Instant.ofEpochSecond(endsAt.getSeconds(), endsAt.getNanos()));
    }

    @Override
    public long calculateDiscount(long runningTotal, int quantity, Instant now) {
        if (amountType == null || amount == null || amount <= 0 || !isAvailableAt(now)) {
            return 0L;
        }
        if (amountType == PromoAmountType.FLAT) {
            return Math.multiplyExact(amount.longValue(), (long) quantity);
        }
        return Math.round(runningTotal * (amount / 100.0));
    }
}
