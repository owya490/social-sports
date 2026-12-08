package com.functions.pricing.promo.models;

import java.time.Instant;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class GroupDealPromo implements Promo {
    private String promoId;
    private String organiserId;
    private String name;
    private PromoType type = PromoType.GROUP_DEAL;
    private PromoAmountType amountType;
    private Integer amount;
    private Integer groupSize;

    public GroupDealPromo(
            String organiserId,
            String name,
            PromoAmountType amountType,
            Integer amount,
            Integer groupSize) {
        this.organiserId = organiserId;
        this.name = name;
        this.amountType = amountType;
        this.amount = amount;
        this.groupSize = groupSize;
    }

    @Override
    public void validate() {
        Promo.super.validate();
        if (groupSize == null || groupSize < 2) {
            throw new IllegalArgumentException("Group size must be at least 2");
        }
    }

    @Override
    public long calculateDiscount(long runningTotal, int quantity, Instant now) {
        if (amountType == null || amount == null || amount <= 0
                || groupSize == null || groupSize < 2 || quantity < groupSize) {
            return 0L;
        }
        int groups = quantity / groupSize;
        if (amountType == PromoAmountType.FLAT) {
            return Math.multiplyExact(amount.longValue(), (long) groups);
        }
        int groupedTickets = groups * groupSize;
        double groupedPortion = runningTotal * ((double) groupedTickets / quantity);
        return Math.round(groupedPortion * (amount / 100.0));
    }
}
