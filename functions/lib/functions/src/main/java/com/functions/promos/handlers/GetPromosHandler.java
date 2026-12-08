package com.functions.promos.handlers;

import com.functions.global.models.AuthContext;
import com.functions.global.models.Handler;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.promos.models.requests.GetPromosRequest;
import com.functions.promos.models.responses.GetPromosResponse;
import com.functions.promos.services.PromoService;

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
