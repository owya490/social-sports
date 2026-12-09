package com.functions.pricing.promo.handlers;

import com.functions.global.models.AuthContext;
import com.functions.global.models.Handler;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.pricing.promo.models.requests.GetPromosRequest;
import com.functions.pricing.promo.models.responses.GetPromosResponse;
import com.functions.pricing.promo.services.PromoService;

public class GetPromosHandler implements Handler<GetPromosRequest, GetPromosResponse> {

    @Override
    public GetPromosRequest parse(UnifiedRequest data) {
        return new GetPromosRequest();
    }

    @Override
    public GetPromosResponse handle(GetPromosRequest request, AuthContext authContext) {
        return new GetPromosResponse(PromoService.getPromosForOrganiser(authContext.requireUid()));
    }
}
