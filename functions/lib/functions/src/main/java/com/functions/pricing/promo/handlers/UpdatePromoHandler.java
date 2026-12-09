package com.functions.pricing.promo.handlers;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.functions.global.models.AuthContext;
import com.functions.global.models.Handler;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.pricing.promo.models.PromoRecord;
import com.functions.pricing.promo.models.requests.UpdatePromoRequest;
import com.functions.pricing.promo.services.PromoService;
import com.functions.utils.JavaUtils;

public class UpdatePromoHandler implements Handler<UpdatePromoRequest, PromoRecord> {

    @Override
    public UpdatePromoRequest parse(UnifiedRequest data) {
        try {
            return JavaUtils.objectMapper.treeToValue(data.data(), UpdatePromoRequest.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to parse update promo request", e);
        }
    }

    @Override
    public PromoRecord handle(UpdatePromoRequest request, AuthContext authContext) throws Exception {
        return PromoService.updatePromo(authContext.requireUid(), request);
    }
}
