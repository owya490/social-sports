package com.functions.events.handlers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;

import org.junit.Test;

import com.functions.events.exceptions.RecurrenceTemplateConflictException;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.requests.CreateRecurrenceSeriesRequest;
import com.functions.events.models.responses.CreateRecurrenceSeriesResponse;
import com.functions.events.models.responses.UpdateRecurrenceTemplateResponse.Warning;
import com.functions.events.services.RecurrenceScheduleCronService.SeriesResult;
import com.functions.global.exceptions.AuthenticationException;
import com.functions.global.models.AuthContext;
import com.functions.global.models.EndpointType;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.utils.JavaUtils;

public class CreateRecurrenceSeriesHandlerTest {
    private static final AuthContext OWNER = AuthContext.authenticated("organiser-1");

    @Test
    public void parsesAPlainDateListAndSeriesSettings() throws Exception {
        CreateRecurrenceSeriesRequest request = parse("""
                {"recurrenceTemplateId": "series-1", "eventData": {"name": "Weekly social"},
                 "dates": ["2027-02-01", "2027-02-08"], "startTime": "18:30", "timeZone": "Australia/Sydney",
                 "createDaysBefore": 7, "recurrenceEnabled": false, "pattern": {"frequency": "WEEKLY"},
                 "reservedSlots": [{"email": "player@example.com", "name": "Player", "slots": 2}]}
                """);

        assertEquals("series-1", request.recurrenceTemplateId());
        assertEquals("Weekly social", request.eventData().get("name"));
        assertEquals(List.of("2027-02-01", "2027-02-08"), request.dates());
        assertEquals("18:30", request.startTime());
        assertEquals("Australia/Sydney", request.timeZone());
        assertEquals(Integer.valueOf(7), request.createDaysBefore());
        assertEquals(false, request.recurrenceEnabled());
        assertEquals(RecurrenceData.Frequency.WEEKLY, request.pattern().getFrequency());
        assertEquals(Integer.valueOf(2), request.reservedSlots().get(0).getSlots());
    }

    @Test
    public void rejectsClientStatusesAndFractionalSettings() throws Exception {
        for (String json : List.of(
                "{\"dates\": [{\"date\": \"2027-02-01\", \"status\": \"CREATED\", \"eventId\": \"event-1\"}]}",
                "{\"recurrenceTemplateId\": 123}",
                "{\"createDaysBefore\": 2.5}",
                "{\"reservedSlots\": [{\"email\": \"player@example.com\", \"name\": \"Player\", \"slots\": 1.5}]}")) {
            try {
                parse(json);
                fail("Parsed invalid input: " + json);
            } catch (IllegalArgumentException expected) {
            }
        }
    }

    @Test
    public void rejectsNonBooleanSeriesAndEventSettings() throws Exception {
        for (String value : List.of("2", "-1", "\"true\"", "null")) {
            for (String field : List.of("\"recurrenceEnabled\": " + value,
                    "\"eventData\": {\"paused\": " + value + "}")) {
                try {
                    parse("{" + field + "}");
                    fail("Parsed non-boolean input: " + field);
                } catch (IllegalArgumentException expected) {
                }
            }
        }
    }

    @Test
    public void rejectsUnsafeDocumentIds() throws Exception {
        for (String id : List.of("", "a/b", ".", "..", "__reserved__", "é", "league#2", "league?2",
                "league 2", "a".repeat(129))) {
            CreateRecurrenceSeriesRequest request = parse("{\"recurrenceTemplateId\": \"" + id + "\"}");
            try {
                new CreateRecurrenceSeriesHandler().handle(request, OWNER);
                fail("Accepted an invalid recurrenceTemplateId");
            } catch (IllegalArgumentException expected) {
                assertEquals("A valid recurrenceTemplateId is required", expected.getMessage());
            }
        }
    }

    @Test
    public void conflictsAndFailedLookupsPreventPublication() throws Exception {
        CreateRecurrenceSeriesRequest request = parse("{\"recurrenceTemplateId\": \"series-1\"}");
        for (Exception failure : List.of(new RecurrenceTemplateConflictException("series-1"),
                new ExecutionException(new IllegalStateException("read failed")),
                new InterruptedException("read interrupted"))) {
            CreateRecurrenceSeriesHandler handler = new CreateRecurrenceSeriesHandler() {
                @Override
                protected void create(CreateRecurrenceSeriesRequest create, String uid, Clock clock) throws Exception {
                    throw failure;
                }

                @Override
                protected SeriesResult publish(String id, Clock clock) {
                    throw new AssertionError("Published without a verified create");
                }
            };

            try {
                handler.handle(request, OWNER);
                fail("Accepted a failed retry lookup");
            } catch (Exception actual) {
                assertSame(failure, actual);
            }
        }
    }

    @Test(expected = AuthenticationException.class)
    public void requiresAnAuthenticatedUser() throws Exception {
        new CreateRecurrenceSeriesHandler().handle(parse("{\"recurrenceTemplateId\": \"series-1\"}"),
                AuthContext.anonymous());
    }

    @Test
    public void publishesAfterCreateAndReturnsTheReadEvenWhenPublishingFails() throws Exception {
        List<String> calls = new ArrayList<>();
        CreateRecurrenceSeriesRequest request = parse("{\"recurrenceTemplateId\": \"series-1\"}");
        RecurrenceSchedule current = RecurrenceSchedule.builder().version(2L).build();
        CreateRecurrenceSeriesHandler handler = new CreateRecurrenceSeriesHandler() {
            @Override
            protected void create(CreateRecurrenceSeriesRequest create, String uid, Clock clock) {
                assertSame(request, create);
                assertEquals("organiser-1", uid);
                assertEquals(ZoneOffset.UTC, clock.getZone());
                calls.add("create");
            }

            @Override
            protected SeriesResult publish(String id, Clock clock) throws Exception {
                assertEquals("series-1", id);
                calls.add("publish");
                throw new Exception("cron failed");
            }

            @Override
            protected RecurrenceSchedule readSchedule(String id, String uid) {
                assertEquals("series-1", id);
                assertEquals("organiser-1", uid);
                calls.add("read");
                return current;
            }
        };

        CreateRecurrenceSeriesResponse response = handler.handle(request, OWNER);

        assertEquals(List.of("create", "publish", "read"), calls);
        assertEquals("series-1", response.recurrenceTemplateId());
        assertEquals(Long.valueOf(2L), response.version());
        assertSame(current, response.schedule());
        assertEquals(Warning.PUBLICATION_INCOMPLETE, response.warning());
    }

    private static CreateRecurrenceSeriesRequest parse(String json) throws Exception {
        UnifiedRequest request = new UnifiedRequest(EndpointType.CREATE_RECURRENCE_TEMPLATE,
                JavaUtils.objectMapper.readTree(json));
        return new CreateRecurrenceSeriesHandler().parse(request);
    }
}
