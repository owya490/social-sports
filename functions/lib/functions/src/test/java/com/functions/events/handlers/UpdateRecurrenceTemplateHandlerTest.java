package com.functions.events.handlers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import com.functions.events.exceptions.RecurrenceTemplateConflictException;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.requests.UpdateRecurrenceTemplateRequest;
import com.functions.events.models.responses.UpdateRecurrenceTemplateResponse;
import com.functions.events.models.responses.UpdateRecurrenceTemplateResponse.Warning;
import com.functions.events.services.RecurrenceScheduleConversion.HoldReason;
import com.functions.events.services.RecurrenceScheduleCronService.SeriesResult;
import com.functions.global.exceptions.AuthenticationException;
import com.functions.global.models.AuthContext;
import com.functions.global.models.EndpointType;
import com.functions.global.models.requests.UnifiedRequest;
import com.functions.utils.JavaUtils;

public class UpdateRecurrenceTemplateHandlerTest {
    private static final AuthContext OWNER = AuthContext.authenticated("organiser-1");

    @Test
    public void parsesAPartialSeriesEditAndKeepsExplicitNullFields() throws Exception {
        UpdateRecurrenceTemplateRequest request = parse("""
                {
                  "recurrenceTemplateId": "series-1",
                  "version": 1,
                  "scheduledDates": ["2027-02-01"],
                  "startTime": "18:30",
                  "pattern": {"frequency": "WEEKLY"},
                  "createDaysBefore": 7,
                  "recurrenceEnabled": false,
                  "reservedSlots": [{"email": "player@example.com", "name": "Player", "slots": 2}],
                  "eventData": {"paused": true, "formId": null}
                }
                """);

        assertEquals("series-1", request.recurrenceTemplateId());
        assertEquals(Long.valueOf(1L), request.version());
        assertEquals(List.of("2027-02-01"), request.scheduledDates());
        assertNull(request.cancelDates());
        assertNull(request.restoreDates());
        assertEquals("18:30", request.startTime());
        assertEquals(RecurrenceData.Frequency.WEEKLY, request.pattern().getFrequency());
        assertEquals(Integer.valueOf(7), request.createDaysBefore());
        assertEquals(false, request.recurrenceEnabled());
        assertEquals(Integer.valueOf(2), request.reservedSlots().get(0).getSlots());
        assertEquals(true, request.eventData().get("paused"));
        assertTrue(request.eventData().containsKey("formId"));
        assertNull(request.eventData().get("formId"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsInvalidDateListShape() throws Exception {
        parse("""
                {"recurrenceTemplateId": "series-1", "version": 1, "scheduledDates": "2027-02-01"}
                """);
    }

    @Test
    public void rejectsNonBooleanSeriesAndEventSettings() throws Exception {
        for (String value : List.of("2", "-1", "\"true\"", "null")) {
            for (String field : List.of("\"recurrenceEnabled\": " + value,
                    "\"eventData\": {\"isPrivate\": " + value + "}")) {
                try {
                    parse("{" + field + "}");
                    fail("Parsed non-boolean input: " + field);
                } catch (IllegalArgumentException expected) {
                }
            }
        }
    }

    @Test
    public void rejectsFractionalRequestIntegers() throws Exception {
        for (String fields : List.of(
                "\"version\": 1.5",
                "\"version\": 1, \"createDaysBefore\": 2.5",
                "\"version\": 1, \"reservedSlots\": [{\"email\": \"player@example.com\", \"name\": \"Player\", \"slots\": 1.5}]")) {
            try {
                parse("{\"recurrenceTemplateId\": \"series-1\", " + fields + "}");
                fail("Parsed fractional input: " + fields);
            } catch (IllegalArgumentException expected) {
                // Parsing fails before the handler can save the edit.
            }
        }
    }

    @Test(expected = IllegalArgumentException.class)
    public void requiresTheSeriesId() throws Exception {
        new UpdateRecurrenceTemplateHandler().handle(parse("{\"version\": 1}"), OWNER);
    }

    @Test(expected = RecurrenceTemplateConflictException.class)
    public void missingVersionReportsAConflict() throws Exception {
        new UpdateRecurrenceTemplateHandler().handle(parse("{\"recurrenceTemplateId\": \"series-1\"}"), OWNER);
    }

    @Test(expected = AuthenticationException.class)
    public void requiresAnAuthenticatedUser() throws Exception {
        new UpdateRecurrenceTemplateHandler().handle(parse("""
                {"recurrenceTemplateId": "series-1", "version": 1}
                """), AuthContext.anonymous());
    }

    @Test
    public void publishesAfterTheEditAndReturnsTheReadEvenWhenPublishingFails() throws Exception {
        List<String> calls = new ArrayList<>();
        UpdateRecurrenceTemplateRequest request = parse("""
                {"recurrenceTemplateId": "series-1", "version": 1, "eventData": {"paused": true}}
                """);
        RecurrenceSchedule current = RecurrenceSchedule.builder().version(3L).dates(Map.of()).build();
        UpdateRecurrenceTemplateHandler handler = new UpdateRecurrenceTemplateHandler() {
            @Override
            protected void edit(UpdateRecurrenceTemplateRequest edit, String uid, Clock clock) {
                assertSame(request, edit);
                assertEquals("organiser-1", uid);
                assertEquals(ZoneOffset.UTC, clock.getZone());
                calls.add("edit");
            }

            @Override
            protected SeriesResult publish(String recurrenceTemplateId) throws Exception {
                assertEquals("series-1", recurrenceTemplateId);
                calls.add("publish");
                throw new Exception("cron failed");
            }

            @Override
            protected RecurrenceSchedule readSchedule(String recurrenceTemplateId, String uid) {
                assertEquals("series-1", recurrenceTemplateId);
                assertEquals("organiser-1", uid);
                calls.add("read");
                return current;
            }
        };

        UpdateRecurrenceTemplateResponse response = handler.handle(request, OWNER);

        assertEquals(List.of("edit", "publish", "read"), calls);
        assertEquals("series-1", response.recurrenceTemplateId());
        assertEquals(Long.valueOf(3L), response.version());
        assertSame(current, response.schedule());
        assertEquals("PUBLICATION_INCOMPLETE", JavaUtils.objectMapper.valueToTree(response).path("warning").asText());
    }

    @Test
    public void returnsTheSavedVersionWithAWarningWhenTheCronHoldsTheSeries() throws Exception {
        var request = parse("{\"recurrenceTemplateId\":\"series-1\",\"version\":1}");
        var handler = mock(UpdateRecurrenceTemplateHandler.class);
        when(handler.handle(request, OWNER)).thenCallRealMethod();
        when(handler.publish("series-1")).thenReturn(
                new SeriesResult("series-1", List.of(), HoldReason.OLD_FIELDS_CHANGED, false));
        when(handler.readSchedule("series-1", "organiser-1")).thenReturn(RecurrenceSchedule.builder().version(2L).build());

        var response = handler.handle(request, OWNER);

        assertEquals(Warning.SERIES_HELD, response.warning());
        assertEquals(Long.valueOf(2), response.version());
    }

    @Test
    public void requiresRefreshInsteadOfReturningAStaleVersionWhenTheFinalReadFails() throws Exception {
        var request = parse("{\"recurrenceTemplateId\":\"series-1\",\"version\":1}");
        var handler = mock(UpdateRecurrenceTemplateHandler.class);
        when(handler.handle(request, OWNER)).thenCallRealMethod();
        when(handler.publish("series-1")).thenReturn(new SeriesResult("series-1", List.of("event-1"), null, false));
        when(handler.readSchedule("series-1", "organiser-1")).thenThrow(new Exception("read failed"));

        var response = handler.handle(request, OWNER);

        assertEquals(Warning.REFRESH_REQUIRED, response.warning());
        assertNull(response.version());
        assertNull(response.schedule());
    }

    private static UpdateRecurrenceTemplateRequest parse(String json) throws Exception {
        UnifiedRequest request = new UnifiedRequest(EndpointType.UPDATE_RECURRENCE_TEMPLATE,
                JavaUtils.objectMapper.readTree(json));
        return new UpdateRecurrenceTemplateHandler().parse(request);
    }
}
