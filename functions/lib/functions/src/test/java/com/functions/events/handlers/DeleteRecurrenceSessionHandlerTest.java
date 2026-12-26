package com.functions.events.handlers;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import com.functions.events.models.requests.GetEventByIdRequest;
import com.functions.events.models.responses.DeleteRecurrenceSessionResponse;
import com.functions.global.exceptions.AuthenticationException;
import com.functions.global.handlers.HandlerRegistry;
import com.functions.global.models.AuthContext;
import com.functions.global.models.EndpointType;
import com.functions.global.models.Handler;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.utils.JavaUtils;

public class DeleteRecurrenceSessionHandlerTest {
    private final Handler<GetEventByIdRequest, DeleteRecurrenceSessionResponse> handler = HandlerRegistry.getHandler(EndpointType.DELETE_RECURRENCE_SESSION);

    @Test
    public void parsesEventId() throws Exception {
        assertEquals(new GetEventByIdRequest("event-1"), parse("{\"eventId\":\"event-1\"}"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsNonTextEventId() throws Exception {
        parse("{\"eventId\":123}");
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsEventPath() throws Exception {
        handler.handle(parse("{\"eventId\":\"other/event-1\"}"), AuthContext.authenticated("organiser-1"));
    }

    @Test(expected = AuthenticationException.class)
    public void requiresAuthenticatedUser() throws Exception {
        handler.handle(parse("{\"eventId\":\"event-1\"}"), AuthContext.anonymous());
    }

    private GetEventByIdRequest parse(String json) throws Exception {
        return handler.parse(new UnifiedRequest(EndpointType.DELETE_RECURRENCE_SESSION,
                JavaUtils.objectMapper.readTree(json)));
    }
}
