package com.functions.pricing.promo.models;

import javax.annotation.Nullable;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.functions.utils.JavaUtils;
import com.google.cloud.Timestamp;

import lombok.Data;

/**
 * Stored at Promotions/{Active|InActive}/{Public|Private}/{promoId}.
 * Active and private state live on the Firestore path, not on this document.
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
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
    @JsonSerialize(using = JavaUtils.TimestampSerializer.class)
    @JsonDeserialize(using = JavaUtils.TimestampDeserializer.class)
    private Timestamp endsAt;
}
