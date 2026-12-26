package com.functions.events.handlers;

import java.time.Clock;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.functions.events.models.CustomEventLink;
import com.functions.events.services.CustomEventLinksService;
import com.functions.global.models.AuthContext;
import com.functions.global.models.Handler;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.utils.JavaUtils;

public class SaveRecurrenceCustomLinkHandler implements Handler<CustomEventLink, CustomEventLink> {

    protected Clock clock() {
        return Clock.systemUTC();
    }

    @Override
    public CustomEventLink parse(UnifiedRequest data) {
        try {
            return JavaUtils.objectMapper.treeToValue(data.data(), CustomEventLink.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to parse recurring custom link", e);
        }
    }

    @Override
    public CustomEventLink handle(CustomEventLink request, AuthContext authContext) throws Exception {
        String uid = authContext.requireUid();
        if (request == null || !CustomEventLink.Type.RECURRING_EVENT.getType().equals(request.getType())) {
            throw new IllegalArgumentException("Link type must be recurring");
        }
        String seriesId = request.getReferenceId();
        if (seriesId == null || seriesId.isBlank() || seriesId.contains("/")) {
            throw new IllegalArgumentException("A valid referenceId is required");
        }
        String slug = request.getCustomEventLink();
        if (slug == null || slug.length() < 3 || slug.length() > 30 || !slug.matches("[a-z0-9]+(?:-[a-z0-9]+)*")) {
            throw new IllegalArgumentException("A valid custom link slug is required");
        }
        String id = request.getId();
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("A link ID is required");
        }

        return CustomEventLinksService.saveRecurrenceCustomLink(request, uid, clock());
    }
}
