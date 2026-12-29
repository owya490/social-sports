package com.functions.events.services;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.functions.events.models.AbstractEventData.AttendeesMetadata;
import com.functions.events.models.AbstractEventData.LocationLatLng;
import com.functions.events.models.EventPromo;
import com.functions.events.models.EventTicketType;
import com.functions.events.models.NewEventData;
import com.functions.events.models.NewRecurrenceData;
import com.functions.events.models.PaymentProvider;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.models.ReservedSlot;
import com.functions.events.repositories.EventCollectionsRepository;
import com.functions.events.repositories.RecurrenceTemplateRepository;
import com.functions.firebase.services.FirebaseService;
import com.functions.global.controllers.GlobalAppController;
import com.functions.global.models.AuthContext;
import com.functions.global.models.EndpointType;
import com.functions.global.services.AuthService;
import com.functions.stripe.config.StripeConfig;
import com.functions.utils.JavaUtils;
import com.functions.utils.TimeUtils;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreOptions;
import com.google.cloud.firestore.QueryDocumentSnapshot;

import sun.misc.Unsafe;

/**
 * Fixes how recurring series behave against a real Firestore, so a change to the series
 * storage must keep these results.
 */
public class RecurringEventsIntegrationTest {
    private static final String PROJECT_ID = "recurring-events-test";
    private static final String ORGANISER_ID = "organiser-1";
    private static final String TEMPLATE_ID = "template-1";
    // 19:00 in Sydney (AEST, UTC+10) on 25 August and 1 September 2026.
    private static final Timestamp FIRST = timestamp("2026-08-25T09:00:00Z");
    private static final Timestamp SECOND = timestamp("2026-09-01T09:00:00Z");
    private static final String FIRST_KEY = "2026-08-25 19:00:00 GMT+10";
    private static final LocalDate FIRST_CREATION_DAY = LocalDate.of(2026, 8, 23);

    private static final List<Class<?>> HANDLE_HOLDERS = List.of(FirebaseService.class,
            EventCollectionsRepository.class);
    private static Firestore db;
    private final Map<Class<?>, Object> previousHandles = new HashMap<>();

    @Before
    public void setUp() throws Exception {
        String emulator = System.getenv("FIRESTORE_EMULATOR_HOST");
        assumeTrue("Requires the local Firestore emulator", emulator != null);
        if (!emulator.matches("(localhost|127\\.0\\.0\\.1):[0-9]+")) {
            throw new IllegalStateException("Integration tests require a localhost emulator");
        }
        if (db == null) {
            db = FirestoreOptions.newBuilder().setProjectId(PROJECT_ID).build().getService();
        }
        clearEmulator(emulator, PROJECT_ID);
        // Firestore runs transaction callbacks on its own threads, where a thread-local
        // Mockito static mock is not active, so each static handle is set directly.
        for (Class<?> holder : HANDLE_HOLDERS) {
            previousHandles.put(holder, setStaticDb(holder, db));
            assertSame(db, staticDbField(holder).get(null));
        }
    }

    @After
    public void tearDown() throws Exception {
        for (Map.Entry<Class<?>, Object> previous : previousHandles.entrySet()) {
            setStaticDb(previous.getKey(), previous.getValue());
        }
    }

    @Test
    public void cronCreatesTheDueEventWithItsLinksCollectionsAndReservedSlots() throws Exception {
        seedOrganiser();
        NewEventData baseEvent = eventData(false);
        baseEvent.setLocation("Sydney Park, Alexandria NSW 2015, Australia");
        RecurrenceTemplate template = template(baseEvent, recurrenceData(Map.of(), List.of(
                new ReservedSlot(" Alice@Example.com ", " Alice ", 2),
                new ReservedSlot("", "No Email", 1),
                new ReservedSlot("bob@example.com", "Bob", 0))));
        RecurrenceTemplateRepository.createRecurrenceTemplate(TEMPLATE_ID, true, false, template);
        Map<String, Object> templateDocBefore = doc("RecurringEvents/Active/Public/" + TEMPLATE_ID);
        doc("CustomLinks/Events/" + ORGANISER_ID + "/link-1", Map.of("customEventLink", "/event/o/weekly",
                "customEventLinkName", "weekly", "id", "link-1", "eventReference", "old-event",
                "referenceId", TEMPLATE_ID, "referenceName", "Weekly Social", "type", "recurring"));
        doc("CustomLinks/Events/" + ORGANISER_ID + "/link-2", Map.of("customEventLink", "/event/o/other",
                "customEventLinkName", "other", "id", "link-2", "eventReference", "other-event",
                "referenceId", "other-template", "referenceName", "Other", "type", "recurring"));
        doc("EventCollections/Active/Public/public-collection", Map.of(
                "recurringEventTemplateIds", List.of(TEMPLATE_ID), "eventIds", List.of("existing-event")));
        doc("EventCollections/Active/Private/private-collection", Map.of(
                "recurringEventTemplateIds", List.of(TEMPLATE_ID), "eventIds", List.of()));
        doc("EventCollections/Active/Public/unrelated-collection", Map.of(
                "recurringEventTemplateIds", List.of("other-template"), "eventIds", List.of()));

        List<String> created = cron(FIRST_CREATION_DAY).runAll().createdEventIds();

        assertEquals(1, created.size());
        String eventId = created.get(0);
        assertTrue(eventId.startsWith("event_"));

        @SuppressWarnings("unchecked")
        Map<String, Object> expectedEvent = new HashMap<>((Map<String, Object>) templateDocBefore.get("eventData"));
        expectedEvent.put("startDate", FIRST);
        expectedEvent.put("endDate", timestamp("2026-08-25T11:00:00Z"));
        expectedEvent.put("registrationDeadline", timestamp("2026-08-25T08:00:00Z"));
        expectedEvent.put("nameTokens", List.of("weekly", "social"));
        expectedEvent.put("locationTokens", List.of("sydney", "park,", "alexandria", "nsw", "2015,", "australia"));
        expectedEvent.put("eventTicketTypes", Map.of(
                "ga", ticketTypeMap("ga", "General Admission", 1500, 20, 8),
                "vip", ticketTypeMap("vip", "VIP", 5000, 5, 5)));
        assertEquals(expectedEvent, doc("Events/Active/Public/" + eventId));
        assertTrue(collectionIds("Events/Active/Private").isEmpty());

        Map<String, Object> metadata = doc("EventsMetadata/" + eventId);
        assertEquals(ORGANISER_ID, metadata.get("organiserId"));
        assertEquals(2L, metadata.get("completeTicketCount"));
        assertEquals(Map.of(), metadata.get("purchaserMap"));
        assertEquals(List.of(), metadata.get("completedStripeCheckoutSessionIds"));
        assertEquals(List.of(), metadata.get("completedStripePaymentIntentIds"));

        List<QueryDocumentSnapshot> orders = db.collection("Orders").get().get().getDocuments();
        assertEquals(1, orders.size());
        Map<String, Object> order = orders.get(0).getData();
        assertEquals(List.of(orders.get(0).getId()), metadata.get("orderIds"));
        assertEquals("alice@example.com", order.get("email"));
        assertEquals("Alice", order.get("fullName"));
        assertEquals("", order.get("phone"));
        assertEquals("APPROVED", order.get("status"));
        assertEquals("MANUAL", order.get("type"));
        assertEquals(0L, order.get("applicationFees"));
        assertEquals(0L, order.get("discounts"));
        List<QueryDocumentSnapshot> tickets = db.collection("Tickets").get().get().getDocuments();
        assertEquals(2, tickets.size());
        assertEquals(tickets.stream().map(DocumentSnapshot::getId).sorted().toList(),
                ((List<?>) order.get("tickets")).stream().map(Object::toString).sorted().toList());
        for (QueryDocumentSnapshot ticket : tickets) {
            assertEquals(eventId, ticket.getString("eventId"));
            assertEquals(orders.get(0).getId(), ticket.getString("orderId"));
            assertEquals(0L, ticket.get("price"));
            assertEquals("ga", ticket.getString("eventTicketTypeId"));
            assertEquals("General Admission", ticket.getString("eventTicketTypeName"));
        }

        assertEquals(List.of(eventId), doc("Users/Active/Private/" + ORGANISER_ID).get("organiserEvents"));
        assertEquals(List.of(eventId),
                doc("Users/Active/Public/" + ORGANISER_ID).get("publicUpcomingOrganiserEvents"));

        Map<String, Object> link = doc("CustomLinks/Events/" + ORGANISER_ID + "/link-1");
        assertEquals(eventId, link.get("eventReference"));
        assertEquals(TEMPLATE_ID, link.get("referenceId"));
        assertEquals("Weekly Social", link.get("referenceName"));
        assertEquals("recurring", link.get("type"));
        assertEquals("/event/o/weekly", link.get("customEventLink"));
        assertEquals("other-event", doc("CustomLinks/Events/" + ORGANISER_ID + "/link-2").get("eventReference"));

        assertEquals(List.of("existing-event", eventId),
                doc("EventCollections/Active/Public/public-collection").get("eventIds"));
        assertEquals(List.of(eventId), doc("EventCollections/Active/Private/private-collection").get("eventIds"));
        assertEquals(List.of(), doc("EventCollections/Active/Public/unrelated-collection").get("eventIds"));

        assertEquals(List.of(TEMPLATE_ID), collectionIds("RecurringEvents/Active/Public"));
        RecurrenceTemplate after = RecurrenceTemplateRepository.getRecurrenceTemplate(TEMPLATE_ID).orElseThrow();
        assertEquals(Map.of(FIRST_KEY, eventId), after.getRecurrenceData().getPastRecurrences());
        assertEquals(template.getEventData(), after.getEventData());
        assertEquals(template.getRecurrenceData().toBuilder().pastRecurrences(Map.of(FIRST_KEY, eventId)).build(),
                after.getRecurrenceData());
    }

    @Test
    public void cronMarksTheDateAsCreatedInTheScheduleOfAConvertedSeries() throws Exception {
        seedOrganiser();
        RecurrenceTemplateRepository.createRecurrenceTemplate(TEMPLATE_ID, true, false,
                template(eventData(false), recurrenceData(Map.of(), List.of())));
        String path = "RecurringEvents/Active/Public/" + TEMPLATE_ID;
        Map<String, Object> scheduled = Map.of("status", "SCHEDULED");
        db.document(path).update("schedule", Map.of("version", 1L, "timeZone", "Australia/Sydney", "startTime", "19:00",
                "dates", Map.of("2026-08-25", scheduled, "2026-09-01", scheduled))).get();

        String eventId = RecurringEventsCronService.createEventsFromRecurrenceTemplates(FIRST_CREATION_DAY).get(0);

        assertEquals(Map.of("version", 2L, "timeZone", "Australia/Sydney", "startTime", "19:00",
                "dates", Map.of("2026-08-25", Map.of("status", "CREATED", "eventId", eventId), "2026-09-01", scheduled)),
                doc(path).get("schedule"));
    }

    @Test
    public void cronKeepsScheduleWhenItMovesAConvertedSeriesToInactive() throws Exception {
        seedOrganiser();
        NewEventData baseEvent = eventData(true);
        baseEvent.setLocation("Sydney Park, Alexandria NSW 2015, Australia");
        RecurrenceTemplateRepository.createRecurrenceTemplate(TEMPLATE_ID, true, true,
                template(baseEvent, recurrenceData(Map.of(), List.of())));
        String activePath = "RecurringEvents/Active/Private/" + TEMPLATE_ID;
        String inactivePath = "RecurringEvents/InActive/Private/" + TEMPLATE_ID;
        assertEquals(List.of(), cron(FIRST_CREATION_DAY.minusDays(1)).runAll().createdEventIds());
        Map<?, ?> schedule = (Map<?, ?>) doc(activePath).get("schedule");

        var result = cron(LocalDate.of(2026, 9, 3)).runAll();
        assertEquals(List.of(), result.createdEventIds());
        assertEquals(List.of(TEMPLATE_ID), result.movedToInactiveSeriesIds());

        Map<String, Object> moved = doc(inactivePath);
        assertEquals(schedule.get("dates"), ((Map<?, ?>) moved.get("schedule")).get("dates"));
        assertFalse(db.document(activePath).get().get().exists());

        assertUpdateReturnsRefreshConflict();

        assertEquals(moved, doc(inactivePath));
        assertFalse(db.document(activePath).get().get().exists());
    }

    private static RecurrenceScheduleCronService cron(LocalDate today) {
        Instant now = today.atStartOfDay(ZoneId.of("Australia/Sydney")).toInstant();
        return new RecurrenceScheduleCronService(Clock.fixed(now, ZoneOffset.UTC), FIRST_CREATION_DAY);
    }

    @Test
    public void createSeriesStoresTheTemplateAndPublishesTheFirstEventAtOnce() throws Exception {
        seedOrganiser();
        Timestamp start = startInDays(30);
        NewEventData eventData = eventData(false);
        moveEventTo(eventData, start);

        Map.Entry<String, String> result = RecurringEventsService.createRecurrenceTemplate(eventData,
                newRecurrenceData(true, 2)).orElseThrow();

        String templateId = result.getKey();
        String eventId = result.getValue();
        assertEquals(List.of(templateId), collectionIds("RecurringEvents/Active/Public"));
        RecurrenceTemplate stored = RecurrenceTemplateRepository.getRecurrenceTemplate(templateId).orElseThrow();
        assertEquals(List.of(start, plusDays(start, 7), plusDays(start, 14)),
                stored.getRecurrenceData().getAllRecurrences());
        assertEquals(Map.of(sydneyKey(start), eventId), stored.getRecurrenceData().getPastRecurrences());
        assertEquals(RecurrenceData.Frequency.WEEKLY, stored.getRecurrenceData().getFrequency());
        assertEquals(Integer.valueOf(2), stored.getRecurrenceData().getRecurrenceAmount());
        assertEquals(Integer.valueOf(2), stored.getRecurrenceData().getCreateDaysBefore());
        assertTrue(stored.getRecurrenceData().getRecurrenceEnabled());

        Map<String, Object> event = doc("Events/Active/Public/" + eventId);
        assertEquals(start, event.get("startDate"));
        assertEquals(List.of(eventId), doc("Users/Active/Private/" + ORGANISER_ID).get("organiserEvents"));
        assertEquals(List.of(templateId), doc("Users/Active/Private/" + ORGANISER_ID).get("recurrenceTemplates"));
        assertEquals(List.of(eventId),
                doc("Users/Active/Public/" + ORGANISER_ID).get("publicUpcomingOrganiserEvents"));
    }

    @Test
    public void createSeriesWithRecurrenceDisabledKeepsTheTemplateButReportsFailure() throws Exception {
        seedOrganiser();
        NewEventData eventData = eventData(true);
        moveEventTo(eventData, startInDays(30));

        assertTrue(RecurringEventsService.createRecurrenceTemplate(eventData, newRecurrenceData(false, 2)).isEmpty());

        List<String> templateIds = collectionIds("RecurringEvents/Active/Private");
        assertEquals(1, templateIds.size());
        assertEquals(templateIds, doc("Users/Active/Private/" + ORGANISER_ID).get("recurrenceTemplates"));
        assertTrue(collectionIds("Events/Active/Private").isEmpty());
    }

    @Test
    public void updateSeriesRecalculatesDatesAfterTheStartAndKeepsPastRecurrences() throws Exception {
        seedOrganiser();
        RecurrenceTemplate current = template(eventData(true), recurrenceData(Map.of(FIRST_KEY, "event-first"),
                List.of()));
        RecurrenceTemplateRepository.createRecurrenceTemplate(TEMPLATE_ID, true, true, current);
        NewEventData changed = eventData(true);
        changed.setName("Renamed Social");
        NewRecurrenceData changedRecurrence = newRecurrenceData(true, 3);

        assertEquals(TEMPLATE_ID, RecurringEventsService
                .updateRecurrenceTemplate(TEMPLATE_ID, current, changed, changedRecurrence).orElseThrow());

        RecurrenceTemplate stored = RecurrenceTemplateRepository.getRecurrenceTemplate(TEMPLATE_ID).orElseThrow();
        assertEquals("Renamed Social", stored.getEventData().getName());
        // An update leaves out the start date itself and counts recurrenceAmount dates after it.
        assertEquals(List.of(plusDays(FIRST, 7), plusDays(FIRST, 14), plusDays(FIRST, 21)),
                stored.getRecurrenceData().getAllRecurrences());
        assertEquals(Map.of(FIRST_KEY, "event-first"), stored.getRecurrenceData().getPastRecurrences());
        assertEquals(List.of(TEMPLATE_ID), collectionIds("RecurringEvents/Active/Private"));
        assertTrue(collectionIds("RecurringEvents/InActive/Private").isEmpty());
        assertTrue(collectionIds("Events/Active/Private").isEmpty());
    }

    @Test
    public void updateConvertedSeriesReturnsConflictWithoutWriting() throws Exception {
        RecurrenceTemplate current = template(eventData(true), recurrenceData(Map.of(), List.of()));
        RecurrenceTemplateRepository.createRecurrenceTemplate(TEMPLATE_ID, true, true, current);
        String path = "RecurringEvents/Active/Private/" + TEMPLATE_ID;
        db.document(path).update("schedule", Map.of("version", 1)).get();
        Map<String, Object> before = doc(path);

        assertUpdateReturnsRefreshConflict();

        assertEquals(before, doc(path));
    }

    @Test
    public void updateLegacySeriesWithConvertedCopyReturnsConflictWithoutWriting() throws Exception {
        RecurrenceTemplate legacy = template(eventData(true), recurrenceData(Map.of(), List.of()));
        RecurrenceTemplateRepository.createRecurrenceTemplate(TEMPLATE_ID, true, true, legacy);
        NewEventData inactive = eventData(false);
        inactive.setIsActive(false);
        RecurrenceTemplateRepository.createRecurrenceTemplate(TEMPLATE_ID, false, false,
                template(inactive, recurrenceData(Map.of(), List.of())));
        String legacyPath = "RecurringEvents/Active/Private/" + TEMPLATE_ID;
        String convertedPath = "RecurringEvents/InActive/Public/" + TEMPLATE_ID;
        db.document(convertedPath).update("schedule", (Object) null).get();
        Map<String, Object> legacyBefore = doc(legacyPath);
        Map<String, Object> convertedBefore = doc(convertedPath);

        assertUpdateReturnsRefreshConflict();

        assertEquals(legacyBefore, doc(legacyPath));
        assertEquals(convertedBefore, doc(convertedPath));
    }

    private static void assertUpdateReturnsRefreshConflict() throws Exception {
        assertRecurrenceRefreshConflict(EndpointType.UPDATE_RECURRENCE_TEMPLATE, """
                {"endpointType":"UPDATE_RECURRENCE_TEMPLATE","data":{"recurrenceTemplateId":"template-1","eventData":null,
                 "recurrenceData":{"frequency":"WEEKLY","recurrenceAmount":3,"recurrenceEnabled":true,"createDaysBefore":2}}}
                """);
    }

    @Test
    public void legacyListingAndSettingsSavesReturnConflictWithoutWriting() throws Exception {
        String path = "RecurringEvents/Active/Private/" + TEMPLATE_ID;
        NewEventData original = eventData(true);
        RecurrenceTemplateRepository.createRecurrenceTemplate(TEMPLATE_ID, true, true,
                template(original, recurrenceData(Map.of(), List.of())));
        Map<String, Object> before = doc(path);
        for (String change : List.of("\"name\":\"Renamed Social\"", "\"paused\":true")) {
            assertRecurrenceRefreshConflict(EndpointType.UPDATE_RECURRENCE_TEMPLATE, """
                    {"endpointType":"UPDATE_RECURRENCE_TEMPLATE","data":{"recurrenceTemplateId":"template-1",
                     "eventData":{"startDate":"2026-08-30T08:00:00.000Z","endDate":"2026-08-30T10:00:00.000Z",
                     "registrationDeadline":"2026-08-30T08:00:00.000Z",%s},"recurrenceData":null}}
                    """.formatted(change));
            assertEquals(before, doc(path));
        }
    }

    @Test
    public void deleteSeriesWithDuplicateCopiesReturnsConflictWithoutWriting() throws Exception {
        seedOrganiser();
        RecurrenceData data = recurrenceData(Map.of(), List.of());
        RecurrenceTemplateRepository.createRecurrenceTemplate(TEMPLATE_ID, true, true, template(eventData(true), data));
        RecurrenceTemplateRepository.createRecurrenceTemplate(TEMPLATE_ID, false, false,
                template(eventData(false), data));
        String convertedPath = "RecurringEvents/Active/Private/" + TEMPLATE_ID;
        String legacyPath = "RecurringEvents/InActive/Public/" + TEMPLATE_ID;
        db.document(convertedPath).update("schedule", Map.of("version", 1, "dates", Map.of())).get();
        db.document(legacyPath).update("schedule", Map.of("version", 1, "dates", Map.of())).get();
        Map<String, Object> convertedBefore = doc(convertedPath);
        Map<String, Object> legacyBefore = doc(legacyPath);

        assertEndpointError(EndpointType.DELETE_RECURRENCE_TEMPLATE, """
                {"endpointType":"DELETE_RECURRENCE_TEMPLATE","data":{"recurrenceTemplateId":"template-1"}}
                """, 409, "The series is held. Contact support");

        assertEquals(convertedBefore, doc(convertedPath));
        assertEquals(legacyBefore, doc(legacyPath));
    }

    @Test
    public void deleteConvertedSeriesRemovesTheSeriesAndItsListEntry() throws Exception {
        seedOrganiser();
        String organiserPath = "Users/Active/Private/" + ORGANISER_ID;
        String seriesPath = "RecurringEvents/Active/Private/" + TEMPLATE_ID;
        db.document(organiserPath).update("recurrenceTemplates", List.of(TEMPLATE_ID)).get();
        RecurrenceTemplateRepository.createRecurrenceTemplate(TEMPLATE_ID, true, true,
                template(eventData(true), recurrenceData(Map.of(), List.of())));
        db.document(seriesPath).update("schedule", Map.of("version", 1, "dates", Map.of())).get();
        String collectionPath = "EventCollections/Active/Public/collection";
        String linkPath = "CustomLinks/Events/" + ORGANISER_ID + "/link";
        doc(collectionPath, Map.of("recurringEventTemplateIds", List.of(TEMPLATE_ID, "other-template")));
        doc(linkPath, Map.of("eventReference", "event-first", "referenceId", TEMPLATE_ID, "type", "recurring"));

        RecurringEventsService.deleteRecurrenceTemplate(TEMPLATE_ID, ORGANISER_ID);

        assertFalse(db.document(seriesPath).get().get().exists());
        assertEquals(List.of(), doc(organiserPath).get("recurrenceTemplates"));
        assertEquals(List.of("other-template"), doc(collectionPath).get("recurringEventTemplateIds"));
        assertNull(doc(linkPath).get("referenceId"));
    }

    @Test
    public void deleteRejectsUnconvertedSeriesAndUnexpectedHistoricalSessions() throws Exception {
        seedOrganiser();
        String path = "RecurringEvents/Active/Private/" + TEMPLATE_ID;
        String organiserPath = "Users/Active/Private/" + ORGANISER_ID;
        db.document(organiserPath).update("recurrenceTemplates", List.of(TEMPLATE_ID)).get();
        RecurrenceTemplateRepository.createRecurrenceTemplate(TEMPLATE_ID, true, true,
                template(eventData(true), recurrenceData(Map.of(FIRST_KEY, "event-first"), List.of())));

        for (boolean converted : List.of(false, true)) {
            if (converted) {
                db.document(path).update("schedule", Map.of("version", 1, "dates", Map.of())).get();
            }
            Map<String, Object> before = doc(path);
            assertEndpointError(EndpointType.DELETE_RECURRENCE_TEMPLATE, """
                    {"endpointType":"DELETE_RECURRENCE_TEMPLATE","data":{"recurrenceTemplateId":"template-1"}}
                    """, 409, converted ? "The series is held. Contact support"
                    : "The series is not converted yet. Try again later, or contact support");
            assertEquals(before, doc(path));
            assertEquals(List.of(TEMPLATE_ID), doc(organiserPath).get("recurrenceTemplates"));
        }
    }

    @Test
    public void deleteRejectsAnOrganiserWhoDoesNotOwnTheSeries() throws Exception {
        String path = "RecurringEvents/Active/Private/" + TEMPLATE_ID;
        RecurrenceTemplateRepository.createRecurrenceTemplate(TEMPLATE_ID, true, true,
                template(eventData(true), recurrenceData(Map.of(), List.of())));
        db.document(path).update("schedule", Map.of("version", 1, "dates", Map.of())).get();
        Map<String, Object> before = doc(path);

        try {
            RecurringEventsService.deleteRecurrenceTemplate(TEMPLATE_ID, "another-organiser");
            org.junit.Assert.fail("Expected the delete to reject the other organiser");
        } catch (com.functions.global.exceptions.AuthorizationException expected) {
            assertEquals(before, doc(path));
        }
    }

    @Test
    public void deleteOfAMissingSeriesReturnsNotFound() throws Exception {
        seedOrganiser();

        assertEndpointError(EndpointType.DELETE_RECURRENCE_TEMPLATE, """
                {"endpointType":"DELETE_RECURRENCE_TEMPLATE","data":{"recurrenceTemplateId":"template-1"}}
                """, 404, "Recurrence template not found: template-1");
    }

    @Test
    public void createRequestWithoutASeriesIdIsRejectedWithoutWrites() throws Exception {
        seedOrganiser();

        assertEndpointError(EndpointType.CREATE_RECURRENCE_TEMPLATE, """
                {"endpointType":"CREATE_RECURRENCE_TEMPLATE","data":{"eventData":{"organiserId":"organiser-1"},
                 "recurrenceData":{"frequency":"WEEKLY","recurrenceAmount":1,"recurrenceEnabled":true,"createDaysBefore":2}}}
                """, 400, "A valid recurrenceTemplateId is required");

        for (String path : List.of("RecurringEvents/Active/Public", "RecurringEvents/Active/Private",
                "Events/Active/Public", "Events/Active/Private")) {
            assertTrue(collectionIds(path).isEmpty());
        }
    }

    private static void assertRecurrenceRefreshConflict(EndpointType endpoint, String requestBody) throws Exception {
        assertEndpointError(endpoint, requestBody, 409, "This page is out of date. Refresh the page and try again.");
    }

    private static void assertEndpointError(EndpointType endpoint, String requestBody, int status, String message)
            throws Exception {
        var request = mock(com.google.cloud.functions.HttpRequest.class);
        var response = mock(com.google.cloud.functions.HttpResponse.class);
        when(request.getMethod()).thenReturn("POST");
        when(request.getReader()).thenReturn(new BufferedReader(new StringReader(requestBody)));
        StringWriter body = new StringWriter();
        BufferedWriter writer = new BufferedWriter(body);
        when(response.getWriter()).thenReturn(writer);

        try (var stripe = mockStatic(StripeConfig.class);
                var auth = mockStatic(AuthService.class)) {
            auth.when(() -> AuthService.verify(request, endpoint.getAuthLevel()))
                    .thenReturn(AuthContext.authenticated(ORGANISER_ID));
            new GlobalAppController().service(request, response);
        }

        verify(response).setStatusCode(status);
        writer.flush();
        assertEquals(message, JavaUtils.objectMapper.readTree(body.toString()).get("errorMessage").asText());
    }

    @Test
    public void updateInactiveSeriesWithAFutureDateMovesItBackToActive() throws Exception {
        seedOrganiser();
        Timestamp start = startInDays(30);
        NewEventData inactive = eventData(true);
        moveEventTo(inactive, start);
        inactive.setIsActive(false);
        RecurrenceTemplate current = template(inactive, RecurrenceData.builder()
                .frequency(RecurrenceData.Frequency.WEEKLY).recurrenceAmount(1).createDaysBefore(2)
                .recurrenceEnabled(false).allRecurrences(List.of(FIRST, SECOND))
                .pastRecurrences(Map.of(FIRST_KEY, "event-first")).build());
        RecurrenceTemplateRepository.createRecurrenceTemplate(TEMPLATE_ID, false, true, current);

        RecurringEventsService.updateRecurrenceTemplate(TEMPLATE_ID, current, null, newRecurrenceData(true, 2))
                .orElseThrow();

        assertTrue(collectionIds("RecurringEvents/InActive/Private").isEmpty());
        assertEquals(List.of(TEMPLATE_ID), collectionIds("RecurringEvents/Active/Private"));
        RecurrenceTemplate stored = RecurrenceTemplateRepository.getRecurrenceTemplate(TEMPLATE_ID).orElseThrow();
        assertTrue(stored.getEventData().getIsActive());
        assertTrue(stored.getRecurrenceData().getRecurrenceEnabled());
        assertEquals(List.of(plusDays(start, 7), plusDays(start, 14)), stored.getRecurrenceData().getAllRecurrences());
        assertEquals(Map.of(FIRST_KEY, "event-first"), stored.getRecurrenceData().getPastRecurrences());
        assertTrue(collectionIds("Events/Active/Private").isEmpty());
    }

    private static RecurrenceTemplate template(NewEventData eventData, RecurrenceData recurrenceData) {
        return RecurrenceTemplate.builder().eventData(eventData).recurrenceData(recurrenceData).build();
    }

    private static RecurrenceData recurrenceData(Map<String, String> pastRecurrences,
            List<ReservedSlot> reservedSlots) {
        return RecurrenceData.builder()
                .frequency(RecurrenceData.Frequency.WEEKLY)
                .recurrenceAmount(1)
                .createDaysBefore(2)
                .recurrenceEnabled(true)
                .allRecurrences(List.of(FIRST, SECOND))
                .pastRecurrences(pastRecurrences)
                .reservedSlots(new ArrayList<>(reservedSlots))
                .build();
    }

    private static NewRecurrenceData newRecurrenceData(boolean enabled, int amount) {
        return new NewRecurrenceData(RecurrenceData.Frequency.WEEKLY, amount, 2, enabled, new ArrayList<>());
    }

    // Every field is set, so a field that the copy drops or changes makes the event comparison fail.
    static NewEventData eventData(boolean isPrivate) {
        NewEventData data = new NewEventData();
        data.setStartDate(FIRST);
        data.setEndDate(timestamp("2026-08-25T11:00:00Z"));
        data.setRegistrationDeadline(timestamp("2026-08-25T08:00:00Z"));
        data.setLocation("Sydney Park");
        LocationLatLng latLng = new LocationLatLng();
        latLng.setLat(-33.9);
        latLng.setLng(151.18);
        data.setLocationLatLng(latLng);
        data.setCapacity(20);
        data.setVacancy(10);
        data.setPrice(1500);
        data.setOrganiserId(ORGANISER_ID);
        data.setName("Weekly Social");
        data.setDescription("Social volleyball");
        data.setNameTokens(List.of("stale"));
        data.setLocationTokens(List.of("stale"));
        data.setImage("https://example.com/image.png");
        data.setThumbnail("https://example.com/thumb.png");
        data.setEventTags(List.of("volleyball"));
        data.setIsActive(true);
        data.setIsPrivate(isPrivate);
        data.setAttendees(Map.of("template@example.com", 1));
        AttendeesMetadata attendeesMetadata = new AttendeesMetadata();
        attendeesMetadata.setNames(List.of("Template Attendee"));
        attendeesMetadata.setPhones(List.of("0400000000"));
        data.setAttendeesMetadata(Map.of("template@example.com", attendeesMetadata));
        data.setAccessCount(7);
        data.setSport("volleyball");
        data.setPaymentsActive(true);
        data.setStripeFeeToCustomer(true);
        data.setPromotionalCodesEnabled(true);
        data.setPaused(false);
        data.setEventLink("https://example.com/link");
        data.setFormId("form-1");
        data.setHideVacancy(true);
        data.setWaitlistEnabled(false);
        data.setBookingApprovalEnabled(true);
        data.setShowAttendeesOnEventPage(true);
        data.setSupportedPaymentProviders(new ArrayList<>(List.of(PaymentProvider.STRIPE, PaymentProvider.PYNG)));
        data.setMaxTicketsPerTransaction(4);
        Map<String, EventTicketType> ticketTypes = new HashMap<>();
        ticketTypes.put("ga", ticketType("ga", "General Admission", 1500, 20, 10));
        ticketTypes.put("vip", ticketType("vip", "VIP", 5000, 5, 5));
        data.setEventTicketTypes(ticketTypes);
        data.setEventPromos(Map.of("ga", List.of(new EventPromo("promo-1"))));
        return data;
    }

    private static EventTicketType ticketType(String id, String name, int price, int capacity, int vacancy) {
        EventTicketType type = new EventTicketType();
        type.setId(id);
        type.setName(name);
        type.setPrice(price);
        type.setCapacity(capacity);
        type.setVacancy(vacancy);
        return type;
    }

    private static Map<String, Object> ticketTypeMap(String id, String name, long price, long capacity,
            long vacancy) {
        Map<String, Object> type = new HashMap<>();
        type.put("id", id);
        type.put("name", name);
        type.put("price", price);
        type.put("capacity", capacity);
        type.put("vacancy", vacancy);
        type.put("formId", null);
        return type;
    }

    private static void moveEventTo(NewEventData data, Timestamp start) {
        data.setStartDate(start);
        data.setEndDate(plusHours(start, 2));
        data.setRegistrationDeadline(plusHours(start, -1));
    }

    private static void seedOrganiser() throws Exception {
        doc("Users/Active/Private/" + ORGANISER_ID, Map.of("organiserEvents", List.of(),
                "recurrenceTemplates", List.of()));
        doc("Users/Active/Public/" + ORGANISER_ID, Map.of("publicUpcomingOrganiserEvents", List.of()));
    }

    private static void doc(String path, Map<String, Object> data) throws Exception {
        db.document(path).set(data).get();
    }

    private static Map<String, Object> doc(String path) throws Exception {
        DocumentSnapshot snapshot = db.document(path).get().get();
        assertTrue("Missing document " + path, snapshot.exists());
        return snapshot.getData();
    }

    private static List<String> collectionIds(String path) throws Exception {
        return db.collection(path).get().get().getDocuments().stream().map(DocumentSnapshot::getId).toList();
    }

    static Field staticDbField(Class<?> holder) throws Exception {
        Field field = holder.getDeclaredField("db");
        field.setAccessible(true);
        return field;
    }

    // Returns the previous handle. The repositories copy the handle into a static final field
    // when their class first loads, and another test in the same JVM may load them first.
    // Reflection cannot write a static final field, so this uses Unsafe.
    static Object setStaticDb(Class<?> holder, Object handle) throws Exception {
        Field field = staticDbField(holder);
        // Reading the field loads the class first, so its initializer cannot overwrite the write.
        Object previous = field.get(null);
        if (!Modifier.isFinal(field.getModifiers())) {
            field.set(null, handle);
            return previous;
        }
        Field unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        Unsafe unsafe = (Unsafe) unsafeField.get(null);
        unsafe.putObjectVolatile(unsafe.staticFieldBase(field), unsafe.staticFieldOffset(field), handle);
        return previous;
    }

    private static Timestamp timestamp(String instant) {
        return Timestamp.parseTimestamp(instant);
    }

    private static Timestamp startInDays(int days) {
        return Timestamp.ofTimeSecondsAndNanos(
                Instant.now().plus(days, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS).getEpochSecond(), 0);
    }

    private static Timestamp plusDays(Timestamp timestamp, int days) {
        return plusHours(timestamp, days * 24);
    }

    private static Timestamp plusHours(Timestamp timestamp, int hours) {
        return Timestamp.ofTimeSecondsAndNanos(timestamp.getSeconds() + hours * 3600L, 0);
    }

    private static String sydneyKey(Timestamp timestamp) {
        return TimeUtils.getTimestampStringFromTimezone(timestamp, ZoneId.of("Australia/Sydney"));
    }

    static void clearEmulator(String emulator, String projectId) throws Exception {
        HttpResponse<String> response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(
                "http://" + emulator + "/emulator/v1/projects/" + projectId + "/databases/(default)/documents"))
                .DELETE().build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
    }
}
