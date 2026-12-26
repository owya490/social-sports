package com.functions.fulfilment.models.fulfilmentSession;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StripeMetadata {
    private String paymentIntentId;
    private String captureMethod;
    private String phoneNumber;
    private long shippingCents;
    private long discountCents;

    public boolean requiresApproval() {
        return "manual".equals(captureMethod);
    }
}
