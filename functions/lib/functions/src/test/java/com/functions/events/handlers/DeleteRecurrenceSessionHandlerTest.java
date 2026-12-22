package com.functions.events.handlers;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import com.functions.events.models.requests.DeleteRecurrenceSessionRequest;
import com.functions.global.exceptions.AuthenticationException;
import com.functions.global.models.AuthContext;
import com.functions.global.models.EndpointType;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.utils.JavaUtils;

public class DeleteRecurrenceSessionHandlerTest {
    private final DeleteRecurrenceSessionHandler handler = new DeleteRecurrenceSessionHandler();

    @Test
    public void parsesEventId() throws Exception {
        assertEquals(new DeleteRecurrenceSessionRequest("event-1"), parse("{\"eventId\":\"event-1\"}"));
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

    private DeleteRecurrenceSessionRequest parse(String json) throws Exception {
        return handler.parse(new UnifiedRequest(EndpointType.DELETE_RECURRENCE_TEMPLATE,
                JavaUtils.objectMapper.readTree(json)));
    }
}
