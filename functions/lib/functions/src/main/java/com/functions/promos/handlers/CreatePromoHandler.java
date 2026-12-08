package com.functions.promos.handlers;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.functions.global.models.AuthContext;
import com.functions.global.models.Handler;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.promos.models.PromoRecord;
import com.functions.promos.models.requests.CreatePromoRequest;
import com.functions.promos.services.PromoService;
import com.functions.utils.JavaUtils;

public class CreatePromoHandler implements Handler<CreatePromoRequest, PromoRecord> {

    @Override
    public CreatePromoRequest parse(UnifiedRequest data) {
        try {
            return JavaUtils.objectMapper.treeToValue(data.data(), CreatePromoRequest.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to parse create promo request", e);
        }
    }

    @Override
    public PromoRecord handle(CreatePromoRequest request, AuthContext authContext) throws Exception {
        return PromoService.createPromo(authContext.requireUid(), request);
    }
}
