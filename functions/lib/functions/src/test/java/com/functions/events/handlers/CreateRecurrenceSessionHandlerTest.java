package com.functions.events.handlers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.requests.CreateRecurrenceSessionRequest;
import com.functions.events.models.responses.UpdateRecurrenceSeriesResponse;
import com.functions.events.models.responses.UpdateRecurrenceSeriesResponse.Warning;
import com.functions.global.exceptions.AuthenticationException;
import com.functions.global.models.AuthContext;
import com.functions.global.models.EndpointType;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.utils.JavaUtils;

public class CreateRecurrenceSessionHandlerTest {
    private final CreateRecurrenceSessionHandler handler = new CreateRecurrenceSessionHandler();

    @Test
    public void parsesTheRequest() throws Exception {
        assertEquals(new CreateRecurrenceSessionRequest("series-1", "2027-01-04", 3L),
                parse("{\"recurrenceTemplateId\":\"series-1\",\"date\":\"2027-01-04\",\"version\":3}"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsAMissingVersion() throws Exception {
        parse("{\"recurrenceTemplateId\":\"series-1\"}");
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsAFractionalVersion() throws Exception {
        parse("{\"version\":1.5}");
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsASeriesPath() throws Exception {
        handler.handle(new CreateRecurrenceSessionRequest("other/series", "2027-01-04", 1L),
                AuthContext.authenticated("organiser-1"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsABadDate() throws Exception {
        handler.handle(new CreateRecurrenceSessionRequest("series-1", "4/1/2027", 1L),
                AuthContext.authenticated("organiser-1"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsADateThatIsNotInTheCalendar() throws Exception {
        handler.handle(new CreateRecurrenceSessionRequest("series-1", "2027-02-30", 1L),
                AuthContext.authenticated("organiser-1"));
    }

    @Test(expected = AuthenticationException.class)
    public void requiresAuthenticatedUser() throws Exception {
        handler.handle(new CreateRecurrenceSessionRequest("series-1", "2027-01-04", 1L), AuthContext.anonymous());
    }

    @Test
    public void reportsSuccessWhenTheSeriesCannotBeReadAgain() throws Exception {
        CreateRecurrenceSessionHandler unreadable = new CreateRecurrenceSessionHandler() {
            @Override
            protected String create(CreateRecurrenceSessionRequest request, String uid) {
                return "event-1";
            }

            @Override
            protected RecurrenceSchedule readSchedule(String recurrenceTemplateId, String uid) throws Exception {
                throw new Exception("offline");
            }
        };

        UpdateRecurrenceSeriesResponse response = unreadable.handle(
                new CreateRecurrenceSessionRequest("series-1", "2027-01-04", 1L),
                AuthContext.authenticated("organiser-1"));

        assertEquals(Warning.REFRESH_REQUIRED, response.warning());
        assertNull(response.version());
        assertNull(response.schedule());
    }

    private CreateRecurrenceSessionRequest parse(String json) throws Exception {
        return handler.parse(new UnifiedRequest(EndpointType.CREATE_RECURRENCE_SESSION,
                JavaUtils.objectMapper.readTree(json)));
    }
}
