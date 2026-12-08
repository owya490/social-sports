package com.functions.pricing.promo.handlers;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.functions.global.models.AuthContext;
import com.functions.global.models.Handler;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.pricing.promo.models.requests.DeletePromoRequest;
import com.functions.pricing.promo.models.responses.DeletePromoResponse;
import com.functions.pricing.promo.services.PromoService;
import com.functions.utils.JavaUtils;

public class DeletePromoHandler implements Handler<DeletePromoRequest, DeletePromoResponse> {

    @Override
    public DeletePromoRequest parse(UnifiedRequest data) {
        try {
            return JavaUtils.objectMapper.treeToValue(data.data(), DeletePromoRequest.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to parse delete promo request", e);
        }
    }

    @Override
    public DeletePromoResponse handle(DeletePromoRequest request, AuthContext authContext) throws Exception {
        if (request == null || request.promoId() == null || request.promoId().isBlank()) {
            throw new IllegalArgumentException("promoId is required");
        }
        return new DeletePromoResponse(PromoService.deletePromo(authContext.requireUid(), request.promoId()));
    }
}
