package com.functions.events.services;

import static com.functions.events.services.RecurringEventsIntegrationTest.clearEmulator;
import static com.functions.events.services.RecurringEventsIntegrationTest.setStaticDb;
import static com.functions.events.services.RecurringEventsIntegrationTest.staticDbField;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.BufferedWriter;
import java.io.StringWriter;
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
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.functions.events.controllers.RecurringEventsCronEndpoint;
import com.functions.events.exceptions.RecurrenceTemplateConflictException;
import com.functions.events.handlers.CreateRecurrenceSessionHandler;
import com.functions.events.handlers.SaveRecurrenceCustomLinkHandler;
import com.functions.events.handlers.UpdateRecurrenceSeriesHandler;
import com.functions.events.models.CustomEventLink;
import com.functions.events.models.NewEventData;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.models.ReservedSlot;
import com.functions.events.models.requests.CreateRecurrenceSessionRequest;
import com.functions.events.models.requests.UpdateRecurrenceSeriesRequest;
import com.functions.events.models.responses.UpdateRecurrenceSeriesResponse;
import com.functions.events.repositories.EventCollectionsRepository;
import com.functions.events.repositories.RecurrenceSeriesRepository;
import com.functions.events.repositories.RecurrenceSeriesRepository.SeriesWrite;
import com.functions.events.repositories.RecurrenceTemplateRepository;
import com.functions.events.services.RecurrenceScheduleConversion.HoldReason;
import com.functions.events.services.RecurrenceScheduleCronService.RunResult;
import com.functions.firebase.services.FirebaseService;
import com.functions.global.exceptions.AuthorizationException;
import com.functions.global.handlers.Global;
import com.functions.global.models.AuthContext;
import com.functions.stripe.config.StripeConfig;
import com.functions.utils.JavaUtils;
import com.google.api.core.ApiFutures;
import com.google.api.gax.grpc.GrpcStatusCode;
import com.google.api.gax.rpc.AbortedException;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreOptions;
import com.google.cloud.firestore.Transaction;
import com.google.cloud.firestore.QueryDocumentSnapshot;
import com.google.cloud.functions.HttpRequest;
import com.google.cloud.functions.HttpResponse;

/**
 * Runs the date-map cron against the Firestore emulator: real transactions, retries and commits.
 */
public class RecurrenceScheduleCronServiceIntegrationTest {
    private static final String PROJECT_ID = "recurrence-schedule-cron-test";
    private static final ZoneId SYDNEY = ZoneId.of("Australia/Sydney");
    private static final String ORGANISER_ID = "organiser-1";
    private static final String SERIES_ID = "series-1";
    private static final String SERIES_LINK_PATH = "CustomLinks/Events/" + ORGANISER_ID + "/weekly";
    private static final String LOCATION = "Sydney Park, Alexandria NSW 2015, Australia";
    // 19:00 in Sydney (AEST, UTC+10) on 25 August and 1 September 2026.
    private static final Timestamp FIRST = timestamp("2026-08-25T09:00:00Z");
    private static final Timestamp SECOND = timestamp("2026-09-01T09:00:00Z");
    private static final String FIRST_KEY = "2026-08-25 19:00:00 GMT+10";
    private static final String FIRST_DATE = "2026-08-25";
    private static final String SECOND_DATE = "2026-09-01";

    private static final List<Class<?>> HANDLE_HOLDERS = List.of(FirebaseService.class,
            EventCollectionsRepository.class);
    // JUL keeps loggers by weak reference, so the handler is lost if its logger is collected
    // before the cron class first loads.
    private static final Logger CRON_LOGGER = Logger.getLogger(RecurrenceScheduleCronService.class.getName());
    private static Firestore db;
    private final Map<Class<?>, Object> previousHandles = new HashMap<>();
    private final List<LogRecord> logs = new ArrayList<>();
    private Consumer<LogRecord> onLog = record -> {};
    private final Handler logHandler = new Handler() {
        @Override
        public void publish(LogRecord record) {
            synchronized (logs) {
                logs.add(record);
            }
            onLog.accept(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    };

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
        CRON_LOGGER.addHandler(logHandler);
    }

    @After
    public void tearDown() throws Exception {
        CRON_LOGGER.removeHandler(logHandler);
        for (Map.Entry<Class<?>, Object> previous : previousHandles.entrySet()) {
            setStaticDb(previous.getKey(), previous.getValue());
        }
    }

    @Test
    public void createsTheSameSessionAsTheOldCronWithoutASeriesId() throws Exception {
        seedOrganiser();
        List<ReservedSlot> slots = List.of(new ReservedSlot(" Alice@Example.com ", " Alice ", 2),
                new ReservedSlot("", "No Email", 1));
        for (String seriesId : List.of("old-series", SERIES_ID)) {
            RecurrenceTemplateRepository.createRecurrenceTemplate(seriesId, true, false,
                    legacyTemplate(eventData(false), slots));
            doc("CustomLinks/Events/" + ORGANISER_ID + "/link-" + seriesId, Map.of("customEventLink", "/e/" + seriesId,
                    "customEventLinkName", seriesId, "id", "link-" + seriesId, "eventReference", "older-event",
                    "referenceId", seriesId, "referenceName", "Weekly Social", "type", "recurring"));
            doc("EventCollections/Active/Public/collection-" + seriesId, Map.of(
                    "recurringEventTemplateIds", List.of(seriesId), "eventIds", List.of("existing-event")));
        }
        Map<String, Object> seriesBefore = doc("RecurringEvents/Active/Public/" + SERIES_ID);

        String oldEventId = RecurringEventsCronService.createEventsFromRecurrenceTemplates(
                LocalDate.of(2026, 8, 23), "old-series", false).get(0);
        List<String> created = cron(LocalDate.of(2026, 8, 23)).runSeries(SERIES_ID).createdEventIds();

        assertEquals(1, created.size());
        String eventId = created.get(0);
        assertTrue(eventId.startsWith("event_"));
        Map<String, Object> newEvent = doc("Events/Active/Public/" + eventId);
        assertFalse(newEvent.containsKey("recurrenceTemplateId"));
        assertEquals(doc("Events/Active/Public/" + oldEventId), newEvent);

        Map<String, Object> oldMetadata = doc("EventsMetadata/" + oldEventId);
        Map<String, Object> newMetadata = doc("EventsMetadata/" + eventId);
        assertEquals(1, ((List<?>) newMetadata.remove("orderIds")).size());
        assertEquals(1, ((List<?>) oldMetadata.remove("orderIds")).size());
        assertEquals(oldMetadata, newMetadata);
        assertEquals(stripIds(ordersOf(oldEventId)), stripIds(ordersOf(eventId)));
        assertEquals(stripIds(ticketsOf(oldEventId)), stripIds(ticketsOf(eventId)));
        assertEquals(2, ticketsOf(eventId).size());

        assertEquals(List.of(oldEventId, eventId), doc("Users/Active/Private/" + ORGANISER_ID).get("organiserEvents"));
        assertEquals(eventId, doc("CustomLinks/Events/" + ORGANISER_ID + "/link-" + SERIES_ID).get("eventReference"));
        assertEquals(List.of("existing-event", eventId),
                doc("EventCollections/Active/Public/collection-" + SERIES_ID).get("eventIds"));

        // The series stays Active. It gains the date map, and its old fields follow it.
        Map<String, Object> seriesAfter = doc("RecurringEvents/Active/Public/" + SERIES_ID);
        RecurrenceSchedule schedule = schedule(SERIES_ID, true, false);
        assertEquals(Map.of(FIRST_DATE, created(eventId), SECOND_DATE, scheduled()), schedule.getDates());
        assertEquals(Long.valueOf(2), schedule.getVersion());
        RecurrenceData recurrenceData = template(SERIES_ID, true, false).getRecurrenceData();
        assertEquals(List.of(FIRST, SECOND), recurrenceData.getAllRecurrences());
        assertEquals(Map.of(FIRST_KEY, eventId), recurrenceData.getPastRecurrences());
        assertEquals(seriesBefore.get("eventData"), seriesAfter.get("eventData"));
    }

    @Test
    public void conversionStoresTheScheduleAndItsProjectedOldFieldsInOneWrite() throws Exception {
        seedOrganiser();
        RecurrenceTemplateRepository.createRecurrenceTemplate(SERIES_ID, true, true,
                legacyTemplate(eventData(true), List.of()));
        LocalDate today = LocalDate.of(2026, 8, 20);

        assertEquals(List.of(), cron(today).runAll().createdEventIds());

        RecurrenceSchedule schedule = schedule(SERIES_ID, true, true);
        assertEquals(Map.of(FIRST_DATE, scheduled(), SECOND_DATE, scheduled()), schedule.getDates());
        assertEquals(Long.valueOf(1), schedule.getVersion());
        RecurrenceData recurrenceData = template(SERIES_ID, true, true).getRecurrenceData();
        assertEquals(List.of(FIRST, SECOND), recurrenceData.getAllRecurrences());
        assertEquals(Map.of(), recurrenceData.getPastRecurrences());
        assertTrue(collectionIds("Events/Active/Private").isEmpty());
    }

    @Test
    public void editingInADueDateCreatesOneSessionAndReturnsTheStoredVersion() throws Exception {
        LocalDate today = LocalDate.now(SYDNEY);
        String dueDate = today.plusDays(1).toString();
        String laterDate = today.plusDays(7).toString();
        seedOrganiser();
        seedConvertedSeries(true, Map.of(), today);
        UpdateRecurrenceSeriesRequest request = new UpdateRecurrenceSeriesRequest(SERIES_ID, 1L,
                List.of(dueDate, laterDate), null, null, null, null, null, null, null, null);

        UpdateRecurrenceSeriesResponse response = new UpdateRecurrenceSeriesHandler().handle(request,
                AuthContext.authenticated(ORGANISER_ID));

        RecurrenceSchedule saved = schedule(SERIES_ID, true, false);
        RecurrenceDate published = saved.getDates().get(dueDate);
        List<QueryDocumentSnapshot> sessions = db.collection("Events/Active/Public").get().get().getDocuments();
        assertEquals(1, sessions.size());
        assertEquals(created(sessions.get(0).getId()), published);
        assertEquals(Long.valueOf(3L), saved.getVersion());
        assertEquals(saved.getVersion(), response.version());
        assertFalse(JavaUtils.objectMapper.valueToTree(response).has("warning"));
    }

    @Test
    public void conversionAfterCutoverKeepsADateTheOldCronStillOwnedAndCreatesIt() throws Exception {
        seedOrganiser();
        RecurrenceTemplateRepository.createRecurrenceTemplate(SERIES_ID, true, false,
                legacyTemplate(eventData(false), List.of()));

        // The first date's create date (23 August) is after cutover but before today.
        RunResult result = cron(LocalDate.of(2026, 8, 24), LocalDate.of(2026, 8, 22)).runAll();

        assertEquals(1, result.createdEventIds().size());
        assertEquals(RecurrenceDateStatus.CREATED, schedule(SERIES_ID, true, false).getDates().get(FIRST_DATE).getStatus());
    }

    @Test
    public void conversionBeforeTheCutoverDateKeepsADateDueOnTheRunDay() throws Exception {
        seedOrganiser();
        RecurrenceTemplateRepository.createRecurrenceTemplate(SERIES_ID, true, false,
                legacyTemplate(eventData(false), List.of()));

        RunResult result = cron(LocalDate.of(2026, 8, 23), LocalDate.of(2026, 8, 24)).runAll();

        assertEquals(1, result.createdEventIds().size());
        assertEquals(RecurrenceDateStatus.CREATED, schedule(SERIES_ID, true, false).getDates().get(FIRST_DATE).getStatus());
    }

    @Test
    public void conversionWithoutACutoverDateFailsTheSeriesWithoutWrites() throws Exception {
        seedOrganiser();
        RecurrenceTemplateRepository.createRecurrenceTemplate(SERIES_ID, true, false,
                legacyTemplate(eventData(false), List.of()));
        Map<String, Object> before = doc("RecurringEvents/Active/Public/" + SERIES_ID);

        RunResult result = new RecurrenceScheduleCronService(
                Clock.fixed(runInstant(LocalDate.of(2026, 8, 24)), ZoneOffset.UTC), null).runAll();

        assertEquals(List.of(SERIES_ID), result.failedSeriesIds());
        assertEquals(before, doc("RecurringEvents/Active/Public/" + SERIES_ID));
    }

    @Test
    public void cronEndpointReturns500ForFailuresAnd200ForHoldsWithCountsOnly() throws Exception {
        RecurrenceTemplate template = legacyTemplate(eventData(false), List.of());
        RecurrenceTemplateRepository.createRecurrenceTemplate(SERIES_ID, true, false, template);

        assertEquals(summary(0, 1), runEndpoint(500));

        RecurrenceTemplateRepository.createRecurrenceTemplate(SERIES_ID, false, false, template);
        assertEquals(summary(1, 0), runEndpoint(200));
    }

    private static JsonNode runEndpoint(int status) throws Exception {
        var request = mock(HttpRequest.class);
        var response = mock(HttpResponse.class);
        var body = new StringWriter();
        var writer = new BufferedWriter(body);
        when(request.getMethod()).thenReturn("GET");
        when(response.getWriter()).thenReturn(writer);
        try (var stripe = mockStatic(StripeConfig.class); var env = mockStatic(Global.class)) {
            new RecurringEventsCronEndpoint().service(request, response);
        }
        verify(response).setStatusCode(status);
        writer.flush();
        return JavaUtils.objectMapper.readTree(body.toString());
    }

    private static JsonNode summary(int held, int failed) throws Exception {
        return JavaUtils.objectMapper.readTree("""
                {"created": 0, "held": %d, "failed": %d, "movedToInactive": 0}
                """.formatted(held, failed));
    }

    @Test
    public void aSeriesWithoutARegistrationDeadlineIsHeldWithoutWrites() throws Exception {
        seedOrganiser();
        NewEventData eventData = eventData(false);
        eventData.setRegistrationDeadline(null);
        RecurrenceTemplateRepository.createRecurrenceTemplate(SERIES_ID, true, false,
                legacyTemplate(eventData, List.of()));
        Map<String, Object> before = doc("RecurringEvents/Active/Public/" + SERIES_ID);

        RunResult result = cron(LocalDate.of(2026, 8, 24)).runAll();

        assertEquals(List.of(SERIES_ID), result.heldSeriesIds());
        assertEquals(before, doc("RecurringEvents/Active/Public/" + SERIES_ID));
    }

    @Test
    public void convertsASeriesWhoseBaseEventEndsWhenItStartsAndCreatesAZeroLengthSession() throws Exception {
        seedOrganiser();
        NewEventData eventData = eventData(false);
        eventData.setEndDate(eventData.getStartDate());
        eventData.setRegistrationDeadline(eventData.getStartDate());
        RecurrenceTemplateRepository.createRecurrenceTemplate(SERIES_ID, true, false,
                legacyTemplate(eventData, List.of()));

        RunResult result = cron(LocalDate.of(2026, 8, 23)).runAll();

        assertEquals(List.of(), result.heldSeriesIds());
        assertEquals(1, result.createdEventIds().size());
        Map<String, Object> event = doc("Events/Active/Public/" + result.createdEventIds().get(0));
        assertEquals(event.get("startDate"), event.get("endDate"));
        assertEquals(Map.of(FIRST_DATE, created(result.createdEventIds().get(0)), SECOND_DATE, scheduled()),
                schedule(SERIES_ID, true, false).getDates());
    }

    @Test
    public void aSecondRunCreatesNothingAndWritesNothing() throws Exception {
        seedOrganiser();
        RecurrenceTemplateRepository.createRecurrenceTemplate(SERIES_ID, true, false,
                legacyTemplate(eventData(false), List.of(new ReservedSlot("a@example.com", "A", 1))));

        assertEquals(1, cron(LocalDate.of(2026, 8, 23)).runAll().createdEventIds().size());
        Map<String, Object> seriesAfterFirstRun = doc("RecurringEvents/Active/Public/" + SERIES_ID);

        assertEquals(List.of(), cron(LocalDate.of(2026, 8, 23)).runAll().createdEventIds());
        assertEquals(List.of(), cron(LocalDate.of(2026, 8, 24)).runAll().createdEventIds());

        assertEquals(1, collectionIds("Events/Active/Public").size());
        assertEquals(1, db.collection("Tickets").get().get().size());
        assertEquals(seriesAfterFirstRun, doc("RecurringEvents/Active/Public/" + SERIES_ID));
    }

    @Test
    public void retriesASeriesWhenContentionAbortsARead() throws Exception {
        seedOrganiser();
        seedConvertedSeries(true, Map.of(FIRST_DATE, scheduled()), LocalDate.of(2026, 8, 23));
        AtomicInteger attempts = new AtomicInteger();
        Firestore contended = mock(Firestore.class, delegatesTo(db));
        doAnswer(call -> {
            Transaction.Function<?> callback = call.getArgument(0);
            return db.runTransaction(transaction -> {
                if (attempts.getAndIncrement() > 0) {
                    return callback.updateCallback(transaction);
                }
                Transaction aborting = mock(Transaction.class, delegatesTo(transaction));
                doReturn(ApiFutures.immediateFailedFuture(new AbortedException(
                        new RuntimeException("Transaction lock timeout"),
                        GrpcStatusCode.of(io.grpc.Status.Code.ABORTED), false)))
                        .when(aborting).getAll(any(DocumentReference[].class));
                return callback.updateCallback(aborting);
            });
        }).when(contended).runTransaction(any(Transaction.Function.class));
        setStaticDb(FirebaseService.class, contended);

        assertEquals(1, cron(LocalDate.of(2026, 8, 23)).runSeries(SERIES_ID).createdEventIds().size());
    }

    @Test
    public void concurrentRunsCreateEachDateOnce() throws Exception {
        seedOrganiser();
        RecurrenceTemplateRepository.createRecurrenceTemplate(SERIES_ID, true, false,
                legacyTemplate(eventData(false), List.of(new ReservedSlot("a@example.com", "A", 2))));
        doc("EventCollections/Active/Public/collection-1", Map.of(
                "recurringEventTemplateIds", List.of(SERIES_ID), "eventIds", List.of()));
        int runs = 4;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(runs);
        List<Future<RunResult>> results = new ArrayList<>();
        Callable<RunResult> run = () -> {
            start.await();
            return cron(LocalDate.of(2026, 8, 23)).runAll();
        };
        for (int i = 0; i < runs; i++) {
            results.add(executor.submit(run));
        }
        start.countDown();
        List<String> created = new ArrayList<>();
        for (Future<RunResult> result : results) {
            RunResult runResult = result.get();
            assertEquals(List.of(), runResult.failedSeriesIds());
            created.addAll(runResult.createdEventIds());
        }
        executor.shutdown();

        assertEquals(1, created.size());
        assertEquals(created, collectionIds("Events/Active/Public"));
        assertEquals(created, collectionIds("EventsMetadata"));
        assertEquals(2, db.collection("Tickets").get().get().size());
        assertEquals(1, db.collection("Orders").get().get().size());
        assertEquals(created, doc("EventCollections/Active/Public/collection-1").get("eventIds"));
        assertEquals(created(created.get(0)), schedule(SERIES_ID, true, false).getDates().get(FIRST_DATE));
    }

    @Test
    public void aFailedCommitWritesNothingAndTheNextRunCatchesUpTheDateOnce() throws Exception {
        // No organiser documents, so the commit that adds the event to the organiser lists fails.
        RecurrenceTemplateRepository.createRecurrenceTemplate(SERIES_ID, true, false,
                legacyTemplate(eventData(false), List.of(new ReservedSlot("a@example.com", "A", 1))));

        RunResult failed = cron(LocalDate.of(2026, 8, 23)).runAll();

        assertEquals(List.of(SERIES_ID), failed.failedSeriesIds());
        assertTrue(collectionIds("Events/Active/Public").isEmpty());
        assertTrue(collectionIds("EventsMetadata").isEmpty());
        assertTrue(db.collection("Orders").get().get().isEmpty());
        assertTrue(db.collection("Tickets").get().get().isEmpty());
        // The conversion committed on its own, so the date is still scheduled.
        assertEquals(scheduled(), schedule(SERIES_ID, true, false).getDates().get(FIRST_DATE));

        seedOrganiser();
        logs.clear();
        RunResult next = cron(LocalDate.of(2026, 8, 24)).runAll();

        assertEquals(1, next.createdEventIds().size());
        assertEquals(next.createdEventIds(), collectionIds("Events/Active/Public"));
        assertEquals(created(next.createdEventIds().get(0)), schedule(SERIES_ID, true, false).getDates().get(FIRST_DATE));
        assertEquals(List.of(), logs(Level.SEVERE));
        assertEquals(List.of(), cron(LocalDate.of(2026, 8, 24)).runAll().createdEventIds());
    }

    @Test
    public void reportsTheFirstCommittedEventWhenTheNextCommitFails() throws Exception {
        seedOrganiser();
        seedConvertedSeries(true, 7, Map.of(FIRST_DATE, scheduled(), SECOND_DATE, scheduled()),
                LocalDate.of(2026, 8, 17));
        failAfterFirstCreation();

        RunResult result = cron(LocalDate.of(2026, 8, 25)).runAll();

        List<String> committedEventIds = collectionIds("Events/Active/Public");
        assertEquals(1, committedEventIds.size());
        assertEquals(committedEventIds, result.createdEventIds());
        assertEquals(List.of(SERIES_ID), result.failedSeriesIds());
        Map<String, RecurrenceDate> dates = schedule(SERIES_ID, true, false).getDates();
        assertEquals(created(committedEventIds.get(0)), dates.get(FIRST_DATE));
        assertEquals(scheduled(), dates.get(SECOND_DATE));
    }

    private void failAfterFirstCreation() {
        // The cron logs the creation after the commit and before it starts the next transaction.
        onLog = record -> {
            if (record.getMessage().startsWith("Series " + SERIES_ID + ": created event ")) {
                try {
                    db.document("Users/Active/Public/" + ORGANISER_ID).delete().get();
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            }
        };
    }

    @Test
    public void partialPublicationWarnsAndRetryCreatesOnlyTheMissingSession() throws Exception {
        LocalDate today = LocalDate.now(SYDNEY);
        String first = today.plusDays(1).toString();
        String second = today.plusDays(2).toString();
        seedOrganiser();
        seedConvertedSeries(true, Map.of(), today);
        failAfterFirstCreation();
        var request = new UpdateRecurrenceSeriesRequest(SERIES_ID, 1L, List.of(first, second), null, null,
                null, null, null, null, List.of(new ReservedSlot("a@example.com", "A", 2)), null);

        var response = new UpdateRecurrenceSeriesHandler().handle(request, AuthContext.authenticated(ORGANISER_ID));

        assertEquals(UpdateRecurrenceSeriesResponse.Warning.PUBLICATION_INCOMPLETE, response.warning());
        assertEquals(Long.valueOf(3), response.version());
        String firstId = collectionIds("Events/Active/Public").get(0);
        assertEquals(Map.of(first, created(firstId), second, scheduled()), response.schedule().getDates());

        onLog = record -> {};
        doc("Users/Active/Public/" + ORGANISER_ID, Map.of("publicUpcomingOrganiserEvents", List.of(firstId)));
        assertEquals(1, cron(today).runSeries(SERIES_ID).createdEventIds().size());
        assertTrue(cron(today).runSeries(SERIES_ID).createdEventIds().isEmpty());
        assertEquals(2, collectionIds("Events/Active/Public").size());
        assertEquals(2, db.collection("Orders").get().get().size());
        assertEquals(4, db.collection("Tickets").get().get().size());
    }

    @Test
    public void missingTicketsHoldPublicationUntilInventoryIsRepaired() throws Exception {
        seedOrganiser();
        NewEventData eventData = eventData(true);
        eventData.setEventTicketTypes(null);
        RecurrenceTemplateRepository.createRecurrenceTemplate(SERIES_ID, true, true,
                legacyTemplate(eventData, List.of(new ReservedSlot("a@example.com", "A", 1))));

        assertReservationsHeld();

        db.document(seriesPath(SERIES_ID, true, true)).update("eventData.eventTicketTypes",
                eventData(true).getEventTicketTypes()).get();
        var cron = cron(LocalDate.of(2026, 8, 23));
        assertEquals(1, cron.runSeries(SERIES_ID).createdEventIds().size());
        assertTrue(cron.runSeries(SERIES_ID).createdEventIds().isEmpty());
        assertEquals(1, collectionIds("Tickets").size());
    }

    @Test
    public void insufficientOrInconsistentInventoryCannotPartiallyPublishReservations() throws Exception {
        seedOrganiser();
        NewEventData eventData = eventData(true);
        eventData.getEventTicketTypes().get("ga").setVacancy(1);
        RecurrenceTemplateRepository.createRecurrenceTemplate(SERIES_ID, true, true, legacyTemplate(eventData, List.of(
                new ReservedSlot("alice@example.com", "Alice", 2), new ReservedSlot("bob@example.com", "Bob", 1))));

        assertReservationsHeld();

        db.document(seriesPath(SERIES_ID, true, true)).update("eventData.eventTicketTypes.ga.capacity", 2,
                "eventData.eventTicketTypes.ga.vacancy", 4).get();
        assertReservationsHeld();

        db.document(seriesPath(SERIES_ID, true, true)).update("eventData.eventTicketTypes.ga.capacity", 4,
                "eventData.eventTicketTypes.ga.id", "vip").get();
        assertReservationsHeld();
    }

    private void assertReservationsHeld() throws Exception {
        RunResult result = cron(LocalDate.of(2026, 8, 23)).runAll();
        assertEquals(List.of(SERIES_ID), result.heldSeriesIds());
        assertTrue(result.createdEventIds().isEmpty());
        assertEquals(scheduled(), schedule(SERIES_ID, true, true).getDates().get(FIRST_DATE));
        for (String path : List.of("Events/Active/Private", "EventsMetadata", "Orders", "Tickets")) {
            assertTrue(path, collectionIds(path).isEmpty());
        }
    }

    @Test
    public void createsEveryDueDateAndMovesTheSeriesToInactiveWhenNoDateCanStillBeCreated() throws Exception {
        seedOrganiser();
        // createDaysBefore 7: both create dates have come and neither session has ended, so both are due.
        seedConvertedSeries(true, 7, Map.of(FIRST_DATE, scheduled(), SECOND_DATE, scheduled()),
                LocalDate.of(2026, 8, 17));

        RunResult result = cron(LocalDate.of(2026, 8, 25)).runAll();

        assertEquals(2, result.createdEventIds().size());
        assertEquals(List.of(SERIES_ID), result.movedToInactiveSeriesIds());
        assertTrue(collectionIds("RecurringEvents/Active/Public").isEmpty());
        RecurrenceTemplate moved = template(SERIES_ID, false, false);
        assertFalse(moved.getEventData().getIsActive());
        assertFalse(moved.getRecurrenceData().getRecurrenceEnabled());
        RecurrenceSchedule schedule = schedule(SERIES_ID, false, false);
        assertEquals(RecurrenceDateStatus.CREATED, schedule.getDates().get(FIRST_DATE).getStatus());
        assertEquals(RecurrenceDateStatus.CREATED, schedule.getDates().get(SECOND_DATE).getStatus());
        // Seeded at 1, then one write for each session and one for the move.
        assertEquals(Long.valueOf(4), schedule.getVersion());
        assertEquals("kept", doc("RecurringEvents/InActive/Public/" + SERIES_ID).get("unmappedField"));
        assertEquals(List.of(FIRST, SECOND), moved.getRecurrenceData().getAllRecurrences());
    }

    @Test
    public void aSeriesWithADateThatCanStillBeCreatedStaysActiveWithGenerationOff() throws Exception {
        seedOrganiser();
        seedConvertedSeries(false, Map.of(FIRST_DATE, scheduled(), SECOND_DATE, scheduled()), LocalDate.of(2026, 8, 20));

        RunResult result = cron(LocalDate.of(2026, 8, 31)).runAll();

        assertEquals(List.of(), result.createdEventIds());
        assertEquals(List.of(), result.movedToInactiveSeriesIds());
        assertEquals(List.of(SERIES_ID), collectionIds("RecurringEvents/Active/Public"));
        // The first date expired, so the old fields drop it and the version moves on.
        assertEquals(List.of(SECOND), template(SERIES_ID, true, false).getRecurrenceData().getAllRecurrences());
        assertEquals(Long.valueOf(2), schedule(SERIES_ID, true, false).getVersion());

        RunResult later = cron(LocalDate.of(2026, 9, 2)).runAll();
        assertEquals(List.of(SERIES_ID), later.movedToInactiveSeriesIds());
        assertEquals(List.of(), logs(Level.SEVERE));
    }

    @Test
    public void aMissedDateLogsOneErrorOnTheDayAfterItsCreateDateOnly() throws Exception {
        seedOrganiser();
        // createDaysBefore 0: the cron should have created 25 August on 25 August, but did not run.
        seedConvertedSeries(true, 0, Map.of(FIRST_DATE, scheduled(), SECOND_DATE, scheduled()),
                LocalDate.of(2026, 8, 20));

        assertEquals(List.of(), cron(LocalDate.of(2026, 8, 26)).runAll().createdEventIds());
        assertEquals(1, logs(Level.SEVERE).size());
        assertTrue(logs(Level.SEVERE).get(0).contains("date " + FIRST_DATE + " was not created"));

        logs.clear();
        cron(LocalDate.of(2026, 8, 27)).runAll();
        assertEquals(List.of(), logs(Level.SEVERE));
        assertEquals(List.of(SERIES_ID), collectionIds("RecurringEvents/Active/Public"));
    }

    @Test
    public void heldReservationsDoNotHideAMissedDate() throws Exception {
        seedOrganiser();
        seedConvertedSeries(true, 0, Map.of(FIRST_DATE, scheduled(), "2026-08-26", scheduled()),
                LocalDate.of(2026, 8, 20));
        var slots = List.of(new ReservedSlot("a@example.com", "A", 1));
        db.document(seriesPath(SERIES_ID, true, false)).update("schedule.reservedSlots", slots,
                "recurrenceData.reservedSlots", slots, "eventData.eventTicketTypes.ga.vacancy", 0).get();

        RunResult result = cron(LocalDate.of(2026, 8, 26)).runAll();

        assertEquals(List.of(SERIES_ID), result.heldSeriesIds());
        assertEquals(1, logs(Level.SEVERE).stream()
                .filter(log -> log.contains("date " + FIRST_DATE + " was not created")).count());
    }

    @Test
    public void sessionEndingAtCreationMidnightWarnsAndMovesInactiveTheNextDay() throws Exception {
        seedOrganiser();
        RecurrenceSchedule schedule = RecurrenceSchedule.builder()
                .dates(new HashMap<>(Map.of(SECOND_DATE, scheduled()))).startTime("00:00")
                .timeZone("Australia/Sydney").createDaysBefore(0).version(1L).build();
        NewEventData eventData = eventData(false);
        eventData.setStartDate(timestamp("2026-08-24T14:00:00Z"));
        eventData.setEndDate(timestamp("2026-08-24T14:00:00Z"));
        eventData.setRegistrationDeadline(timestamp("2026-08-24T13:30:00Z"));
        seedSeries(true, eventData, schedule, LocalDate.of(2026, 8, 20));

        assertEquals(List.of(), cron(LocalDate.of(2026, 9, 1)).runAll().movedToInactiveSeriesIds());
        assertEquals(List.of(SERIES_ID), cron(LocalDate.of(2026, 9, 2)).runAll().movedToInactiveSeriesIds());

        assertEquals(List.of(), logs(Level.SEVERE));
        assertEquals(1, logs(Level.WARNING).stream().filter(log -> log.contains("was never created")).count());
        assertTrue(collectionIds("Events/Active/Public").isEmpty());
    }

    @Test
    public void createsOnceAfterRegistrationClosesAndKeepsTheDeadline() throws Exception {
        seedOrganiser();
        // Registration closes an hour before the session starts and 30 minutes before the cron runs.
        RecurrenceSchedule schedule = RecurrenceSchedule.builder()
                .dates(new HashMap<>(Map.of(SECOND_DATE, scheduled()))).startTime("00:30")
                .timeZone("Australia/Sydney").createDaysBefore(0).version(1L).build();
        NewEventData eventData = eventData(false);
        eventData.setStartDate(timestamp("2026-08-24T14:30:00Z"));
        eventData.setEndDate(timestamp("2026-08-24T16:30:00Z"));
        eventData.setRegistrationDeadline(timestamp("2026-08-24T13:30:00Z"));
        seedSeries(true, eventData, schedule, LocalDate.of(2026, 8, 20));

        RunResult result = cron(LocalDate.of(2026, 9, 1)).runAll();

        assertEquals(1, result.createdEventIds().size());
        Map<String, Object> created = doc("Events/Active/Public/" + result.createdEventIds().get(0));
        assertEquals(timestamp("2026-08-31T13:30:00Z"), created.get("registrationDeadline"));
        assertEquals(timestamp("2026-08-31T16:30:00Z"), created.get("endDate"));
        assertTrue(cron(LocalDate.of(2026, 9, 1)).runAll().createdEventIds().isEmpty());
        assertEquals(List.of(), logs(Level.SEVERE));
        assertFalse(logs(Level.WARNING).stream().anyMatch(log -> log.contains("was never created")));
    }

    @Test
    public void withoutLinksOnlyAnArchiveWithNoLiveCopyCancelsASession() throws Exception {
        seedOrganiser();
        doc("DeletedEvents/deleted", Map.of("name", "deleted"));
        doc("DeletedEvents/both", Map.of("name", "both"));
        doc("Events/InActive/Private/both", Map.of("startDate", "invalid"));
        doc("Events/Active/Public/live", Map.of("startDate", FIRST));
        seedConvertedSeries(true, Map.of("2026-07-28", created("live"), "2026-08-04", created("deleted"),
                "2026-08-11", created("both"), "2026-08-18", created("missing"), FIRST_DATE, scheduled(),
                SECOND_DATE, scheduled()),
                LocalDate.of(2026, 8, 19));

        RunResult result = cron(LocalDate.of(2026, 8, 23)).runAll();

        assertTrue(result.failedSeriesIds().isEmpty());
        assertEquals(1, result.createdEventIds().size());
        assertEquals(Map.of("2026-07-28", created("live"),
                "2026-08-04", new RecurrenceDate(RecurrenceDateStatus.CANCELLED, "deleted"),
                "2026-08-11", created("both"), "2026-08-18", created("missing"),
                FIRST_DATE, created(result.createdEventIds().get(0)), SECOND_DATE, scheduled()),
                schedule(SERIES_ID, true, false).getDates());
        assertEquals(1, logs(Level.INFO).stream().filter(log -> log.contains("cancelled dates [2026-08-04]")).count());
    }

    @Test
    public void rechecksLinksAndDeletionsBetweenCreationAndTheNextTransaction() throws Exception {
        seedOrganiser();
        doc("Events/Active/Public/old", Map.of("startDate", FIRST));
        seedConvertedSeries(true, Map.of("2026-08-18", created("old"), FIRST_DATE, scheduled(),
                SECOND_DATE, scheduled()), LocalDate.of(2026, 8, 22));
        String linkPath = "CustomLinks/Events/" + ORGANISER_ID + "/link-1";
        onLog = record -> {
            if (record.getMessage().startsWith("Series " + SERIES_ID + ": created event ")) {
                try {
                    db.batch().delete(db.document("Events/Active/Public/old"))
                            .set(db.document("DeletedEvents/old"), Map.of("startDate", FIRST))
                            .set(db.document(linkPath), Map.of("type", "recurring", "referenceId", SERIES_ID,
                                    "eventReference", "old"))
                            .commit().get();
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            }
        };

        RunResult result = cron(LocalDate.of(2026, 8, 23)).runAll();

        assertTrue(result.failedSeriesIds().isEmpty());
        assertEquals(1, result.createdEventIds().size());
        assertEquals(result.createdEventIds().get(0), doc(linkPath).get("eventReference"));
        assertEquals(new RecurrenceDate(RecurrenceDateStatus.CANCELLED, "old"),
                schedule(SERIES_ID, true, false).getDates().get("2026-08-18"));
    }

    @Test
    public void cancelsDatesWhoseSessionWasDeletedAndPointsLinksToTheLatestLiveSession() throws Exception {
        checkDeletedSessionAndLink(false);
    }

    @Test
    public void heldReservationsDoNotBlockDeletedSessionAndLinkUpdates() throws Exception {
        checkDeletedSessionAndLink(true);
    }

    private void checkDeletedSessionAndLink(boolean holdReservations) throws Exception {
        seedOrganiser();
        doc("Events/InActive/Public/event-live", Map.of("startDate", timestamp("2026-08-11T09:00:00Z")));
        doc("DeletedEvents/event-deleted", Map.of("startDate", timestamp("2026-08-18T09:00:00Z")));
        seedConvertedSeries(true, Map.of("2026-08-11", created("event-live"),
                "2026-08-18", created("event-deleted"), FIRST_DATE, scheduled()), LocalDate.of(2026, 8, 19));
        doc("CustomLinks/Events/" + ORGANISER_ID + "/link-1", Map.of("customEventLink", "/e/weekly",
                "id", "link-1", "eventReference", "event-deleted", "referenceId", SERIES_ID, "type", "recurring"));

        if (holdReservations) {
            var slots = List.of(new ReservedSlot("a@example.com", "A", 1));
            db.document(seriesPath(SERIES_ID, true, false)).update("schedule.reservedSlots", slots,
                    "recurrenceData.reservedSlots", slots, "eventData.eventTicketTypes.ga.vacancy", 0).get();
        }
        RunResult result = cron(LocalDate.of(2026, 8, holdReservations ? 23 : 20)).runAll();
        assertEquals(holdReservations ? List.of(SERIES_ID) : List.of(), result.heldSeriesIds());
        assertTrue(result.createdEventIds().isEmpty());

        RecurrenceSchedule schedule = schedule(SERIES_ID, true, false);
        assertEquals(scheduled(), schedule.getDates().get(FIRST_DATE));
        assertEquals(RecurrenceDate.builder().status(RecurrenceDateStatus.CANCELLED).eventId("event-deleted").build(),
                schedule.getDates().get("2026-08-18"));
        assertEquals(created("event-live"), schedule.getDates().get("2026-08-11"));
        assertEquals(Long.valueOf(2), schedule.getVersion());
        RecurrenceData recurrenceData = template(SERIES_ID, true, false).getRecurrenceData();
        assertEquals(Map.of("2026-08-11 19:00:00 GMT+10", "event-live"), recurrenceData.getPastRecurrences());
        assertEquals(List.of(timestamp("2026-08-11T09:00:00Z"), FIRST), recurrenceData.getAllRecurrences());
        assertEquals("event-live", doc("CustomLinks/Events/" + ORGANISER_ID + "/link-1").get("eventReference"));
    }

    @Test
    public void linksMoveToTheNextSessionOnARunThatCreatesNothing() throws Exception {
        seedOrganiser();
        doc("Events/Active/Public/event-first", Map.of("startDate", FIRST));
        doc("Events/Active/Public/event-second", Map.of("startDate", SECOND));
        seedConvertedSeries(true, Map.of(FIRST_DATE, created("event-first"), SECOND_DATE, created("event-second"),
                "2026-09-15", scheduled()), LocalDate.of(2026, 8, 24));
        doc("CustomLinks/Events/" + ORGANISER_ID + "/link-1", Map.of("customEventLink", "/e/weekly",
                "id", "link-1", "eventReference", "event-first", "referenceId", SERIES_ID, "type", "recurring"));
        Map<String, Object> seriesBefore = doc("RecurringEvents/Active/Public/" + SERIES_ID);

        cron(LocalDate.of(2026, 8, 25)).runAll();
        assertEquals("event-first", doc("CustomLinks/Events/" + ORGANISER_ID + "/link-1").get("eventReference"));

        cron(LocalDate.of(2026, 8, 26)).runAll();
        assertEquals("event-second", doc("CustomLinks/Events/" + ORGANISER_ID + "/link-1").get("eventReference"));
        // An earlier run reaches this series after another run advanced the link.
        Clock delayed = mock(Clock.class);
        Instant start = FIRST.toSqlTimestamp().toInstant();
        when(delayed.instant()).thenReturn(start.minusSeconds(1), start.plusSeconds(1));
        RunResult result = new RecurrenceScheduleCronService(delayed, null).runAll();
        assertTrue(result.failedSeriesIds().isEmpty());
        assertEquals("event-second", doc("CustomLinks/Events/" + ORGANISER_ID + "/link-1").get("eventReference"));
        assertEquals(seriesBefore, doc("RecurringEvents/Active/Public/" + SERIES_ID));
    }

    @Test
    public void inactiveSeriesLinksFollowMovedSessionsAfterTheirOriginalDatesPass() throws Exception {
        doc("Events/Active/Public/event-first", Map.of("startDate", timestamp("2026-09-08T09:00:00Z")));
        doc("Events/Active/Public/event-second", Map.of("startDate", timestamp("2026-09-15T09:00:00Z")));
        NewEventData inactiveEvent = eventData(false);
        inactiveEvent.setIsActive(false);
        RecurrenceSchedule schedule = RecurrenceSchedule.builder()
                .dates(Map.of(FIRST_DATE, created("event-first"), SECOND_DATE, created("event-second")))
                .startTime("19:00").timeZone("Australia/Sydney").createDaysBefore(2).version(1L).build();
        seedSeries(false, inactiveEvent, schedule, LocalDate.of(2026, 9, 2));
        String linkPath = "CustomLinks/Events/" + ORGANISER_ID + "/link-1";
        doc(linkPath, Map.of("customEventLink", "/e/weekly", "id", "link-1", "eventReference", "old-target",
                "referenceId", SERIES_ID, "type", "recurring"));

        cron(LocalDate.of(2026, 9, 7)).runAll();
        assertEquals("event-first", doc(linkPath).get("eventReference"));

        RunResult result = cron(LocalDate.of(2026, 9, 9)).runAll();
        assertTrue(result.createdEventIds().isEmpty());
        assertTrue(result.failedSeriesIds().isEmpty());
        assertEquals("event-second", doc(linkPath).get("eventReference"));
    }

    @Test
    public void ownerCanCreateAndOverwriteALinkPointingToTheNextActualStart() throws Exception {
        Instant now = Instant.now();
        doc("Events/Active/Public/event-later", Map.of("startDate", timestamp(now.plus(14, ChronoUnit.DAYS).toString())));
        doc("Events/Active/Private/event-next", Map.of("startDate", timestamp(now.plus(7, ChronoUnit.DAYS).toString())));
        doc("DeletedEvents/event-deleted", Map.of("startDate", timestamp(now.plus(1, ChronoUnit.DAYS).toString())));
        seedConvertedSeries(true, Map.of(FIRST_DATE, created("event-later"), SECOND_DATE, created("event-next"),
                "2026-09-08", created("event-deleted")), LocalDate.of(2026, 8, 24));
        SaveRecurrenceCustomLinkHandler handler = new SaveRecurrenceCustomLinkHandler();
        AuthContext owner = AuthContext.authenticated(ORGANISER_ID);
        CustomEventLink request = recurringLink();

        CustomEventLink createdLink = handler.handle(request, owner);
        assertEquals("event-next", createdLink.getEventReference());
        assertEquals(createdLink, db.document(SERIES_LINK_PATH).get().get().toObject(CustomEventLink.class));

        request.setCustomEventLinkName("New weekly name");
        CustomEventLink updatedLink = handler.handle(request, owner);
        assertEquals("New weekly name", updatedLink.getCustomEventLinkName());
        assertEquals("event-next", updatedLink.getEventReference());
        assertEquals(updatedLink, db.document(SERIES_LINK_PATH).get().get().toObject(CustomEventLink.class));
    }

    @Test
    public void renamingALinkRemovesThePreviousSlug() throws Exception {
        seedConvertedSeries(true, Map.of(FIRST_DATE, scheduled()), LocalDate.of(2026, 8, 24));
        SaveRecurrenceCustomLinkHandler handler = new SaveRecurrenceCustomLinkHandler();
        AuthContext owner = AuthContext.authenticated(ORGANISER_ID);
        CustomEventLink link = recurringLink();
        handler.handle(link, owner);

        link.setCustomEventLink("weekly-social");
        CustomEventLink renamed = handler.handle(link, owner);

        assertFalse(db.document(SERIES_LINK_PATH).get().get().exists());
        assertEquals(renamed, db.document(SERIES_LINK_PATH + "-social").get().get().toObject(CustomEventLink.class));
    }

    @Test
    public void delayedLinkSaveSkipsASessionThatJustStarted() throws Exception {
        doc("Events/Active/Public/first", Map.of("startDate", FIRST));
        doc("Events/Active/Public/second", Map.of("startDate", SECOND));
        seedConvertedSeries(true, Map.of(FIRST_DATE, created("first"), SECOND_DATE, created("second")),
                LocalDate.of(2026, 8, 24));
        Clock delayed = mock(Clock.class);
        Instant start = FIRST.toSqlTimestamp().toInstant();
        when(delayed.instant()).thenReturn(start.minusSeconds(1));
        SaveRecurrenceCustomLinkHandler handler = new SaveRecurrenceCustomLinkHandler() {
            @Override
            protected Clock clock() {
                return delayed;
            }
        };

        try (var firebase = mockStatic(FirebaseService.class)) {
            firebase.when(FirebaseService::getFirestore).thenReturn(db);
            firebase.when(() -> FirebaseService.createFirestoreTransaction(org.mockito.ArgumentMatchers.any()))
                    .thenAnswer(call -> {
                        when(delayed.instant()).thenReturn(start);
                        return call.callRealMethod();
                    });
            CustomEventLink saved = handler.handle(recurringLink(), AuthContext.authenticated(ORGANISER_ID));
            assertEquals("second", saved.getEventReference());
        }
        assertEquals("second", doc(SERIES_LINK_PATH).get("eventReference"));
    }

    @Test
    public void anotherLinkIdCannotReplaceTheLinkAtTheSameSlug() throws Exception {
        seedConvertedSeries(true, Map.of(FIRST_DATE, scheduled()), LocalDate.of(2026, 8, 24));
        SaveRecurrenceCustomLinkHandler handler = new SaveRecurrenceCustomLinkHandler();
        AuthContext owner = AuthContext.authenticated(ORGANISER_ID);
        CustomEventLink original = handler.handle(recurringLink(), owner);
        CustomEventLink replacement = recurringLink();
        replacement.setId("link-2");

        try {
            handler.handle(replacement, owner);
            fail("Expected the save to reject a different link ID");
        } catch (IllegalArgumentException expected) {
            assertEquals("This link name is already used", expected.getMessage());
            assertEquals(original, db.document(SERIES_LINK_PATH).get().get().toObject(CustomEventLink.class));
        }
    }

    @Test
    public void invalidSlugAndMissingOrBlankIdsAreRejected() throws Exception {
        SaveRecurrenceCustomLinkHandler handler = new SaveRecurrenceCustomLinkHandler();
        AuthContext owner = AuthContext.authenticated(ORGANISER_ID);
        CustomEventLink invalidSlug = recurringLink();
        invalidSlug.setCustomEventLink("weekly#final");

        try {
            handler.handle(invalidSlug, owner);
            fail("Expected the save to reject an invalid slug");
        } catch (IllegalArgumentException expected) {
            assertEquals("A valid custom link slug is required", expected.getMessage());
        }

        for (String id : new String[] {null, "  "}) {
            CustomEventLink invalidId = recurringLink();
            invalidId.setId(id);
            try {
                handler.handle(invalidId, owner);
                fail("Expected the save to require a link ID");
            } catch (IllegalArgumentException expected) {
                assertEquals("A link ID is required", expected.getMessage());
            }
        }
    }

    @Test
    public void anotherOrganiserCannotSaveALinkToTheSeries() throws Exception {
        seedConvertedSeries(true, Map.of(FIRST_DATE, scheduled()), LocalDate.of(2026, 8, 24));

        try {
            new SaveRecurrenceCustomLinkHandler().handle(recurringLink(), AuthContext.authenticated("organiser-2"));
            fail("Expected the save to reject the other organiser");
        } catch (AuthorizationException expected) {
            assertFalse(db.document(SERIES_LINK_PATH).get().get().exists());
            assertFalse(db.document("CustomLinks/Events/organiser-2/weekly").get().get().exists());
        }
    }

    @Test
    public void linkToASeriesWithoutCreatedSessionsHasANullTarget() throws Exception {
        seedConvertedSeries(true, Map.of(FIRST_DATE, scheduled()), LocalDate.of(2026, 8, 24));

        CustomEventLink savedLink = new SaveRecurrenceCustomLinkHandler().handle(recurringLink(),
                AuthContext.authenticated(ORGANISER_ID));

        assertNull(savedLink.getEventReference());
        Map<String, Object> savedDocument = doc(SERIES_LINK_PATH);
        assertTrue(savedDocument.containsKey("eventReference"));
        assertNull(savedDocument.get("eventReference"));
    }

    @Test
    public void linkToAnUnconvertedSeriesIsRejectedWithoutWriting() throws Exception {
        RecurrenceTemplateRepository.createRecurrenceTemplate(SERIES_ID, true, false,
                legacyTemplate(eventData(false), List.of()));

        try {
            new SaveRecurrenceCustomLinkHandler().handle(recurringLink(), AuthContext.authenticated(ORGANISER_ID));
            fail("Expected the save to reject an unconverted series");
        } catch (RecurrenceTemplateConflictException expected) {
            assertEquals("This series is being updated. Refresh the page and try again.", expected.getMessage());
            assertFalse(db.document(SERIES_LINK_PATH).get().get().exists());
        }
    }

    @Test
    public void linkSaveKeepsTheNewerTargetWhenLegacyHistoryHasChanged() throws Exception {
        seedConvertedSeries(true, Map.of(FIRST_DATE, scheduled()), LocalDate.of(2026, 8, 24));
        CustomEventLink existing = recurringLink();
        existing.setEventReference("event-from-old-cron");
        db.document(SERIES_LINK_PATH).set(existing).get();
        db.document("RecurringEvents/Active/Public/" + SERIES_ID)
                .update("recurrenceData.pastRecurrences", Map.of(FIRST_KEY, "event-from-old-cron")).get();

        try {
            new SaveRecurrenceCustomLinkHandler().handle(recurringLink(), AuthContext.authenticated(ORGANISER_ID));
            fail("Expected the save to preserve the newer target");
        } catch (RecurrenceTemplateConflictException expected) {
            assertEquals(existing, db.document(SERIES_LINK_PATH).get().get().toObject(CustomEventLink.class));
        }
    }

    @Test
    public void anUnreadableSeriesIsLoggedAndRunWithoutStoppingOtherSeries() throws Exception {
        seedOrganiser();
        String path = "RecurringEvents/InActive/Public/broken-series";
        doc(path, Map.of("schedule", Map.of("dates", Map.of(FIRST_DATE, Map.of("status", "UNKNOWN")))));
        RecurrenceTemplateRepository.createRecurrenceTemplate(SERIES_ID, true, false,
                legacyTemplate(eventData(false), List.of()));

        RunResult result = cron(LocalDate.of(2026, 8, 23)).runAll();

        assertEquals(List.of("broken-series"), result.failedSeriesIds());
        assertEquals(1, result.createdEventIds().size());
        assertEquals(1, logs(Level.SEVERE).stream().filter(log -> log.startsWith(
                "Recurrence schedule cron could not read " + path + ":")).count());
    }

    @Test
    public void aHeldSeriesIsNotWrittenAndDoesNotStopTheOthers() throws Exception {
        seedOrganiser();
        RecurrenceTemplate template = legacyTemplate(eventData(false), List.of());
        RecurrenceTemplateRepository.createRecurrenceTemplate("held-series", true, false, template);
        RecurrenceTemplateRepository.createRecurrenceTemplate("held-series", false, false, template);
        RecurrenceTemplateRepository.createRecurrenceTemplate(SERIES_ID, true, false, template);
        Map<String, Object> heldBefore = doc("RecurringEvents/Active/Public/held-series");

        RunResult result = cron(LocalDate.of(2026, 8, 23)).runAll();

        assertEquals(List.of("held-series"), result.heldSeriesIds());
        assertEquals(1, result.createdEventIds().size());
        assertEquals(heldBefore, doc("RecurringEvents/Active/Public/held-series"));
        assertEquals(heldBefore, doc("RecurringEvents/InActive/Public/held-series"));
        assertEquals(1, logs(Level.SEVERE).size());
        assertTrue(logs(Level.SEVERE).get(0).contains(HoldReason.MULTIPLE_COPIES.name()));
    }

    @Test
    public void onlyAnActiveHeldSeriesLogsAnError() throws Exception {
        seedOrganiser();
        RecurrenceData recurrenceData = legacyTemplate(eventData(false), List.of()).getRecurrenceData().toBuilder()
                .pastRecurrences(Map.of(FIRST_KEY, "missing-event")).build();
        RecurrenceTemplate template = RecurrenceTemplate.builder().eventData(eventData(false))
                .recurrenceData(recurrenceData).build();
        RecurrenceTemplateRepository.createRecurrenceTemplate("active-series", true, false, template);
        RecurrenceTemplateRepository.createRecurrenceTemplate("inactive-series", false, false, template);
        Map<String, Object> inactiveBefore = doc("RecurringEvents/InActive/Public/inactive-series");

        RunResult result = cron(LocalDate.of(2026, 8, 23)).runAll();

        assertEquals(List.of("active-series", "inactive-series"), result.heldSeriesIds());
        assertEquals(inactiveBefore, doc("RecurringEvents/InActive/Public/inactive-series"));
        assertEquals(1, logs(Level.SEVERE).size());
        assertTrue(logs(Level.SEVERE).get(0).contains("active-series publication is held: MISSING_SESSION"));
        assertEquals(1, logs(Level.WARNING).size());
        assertTrue(logs(Level.WARNING).get(0).contains("inactive-series is held: MISSING_SESSION"));
    }

    @Test
    public void aConvertedSeriesWithASessionAddedByTheOldCronIsHeldWithoutWrites() throws Exception {
        seedOrganiser();
        seedConvertedSeries(true, Map.of(FIRST_DATE, scheduled(), SECOND_DATE, scheduled()),
                LocalDate.of(2026, 8, 20));
        doc("Events/Active/Public/legacy-event", Map.of("startDate", FIRST));
        var series = db.document(seriesPath(SERIES_ID, true, false));
        series.update("recurrenceData.pastRecurrences", Map.of(FIRST_KEY, "legacy-event")).get();
        Timestamp before = series.get().get().getUpdateTime();

        RunResult result = cron(LocalDate.of(2026, 8, 23)).runAll();

        assertEquals(List.of(SERIES_ID), result.heldSeriesIds());
        assertTrue(result.failedSeriesIds().isEmpty());
        assertTrue(result.createdEventIds().isEmpty());
        assertEquals(List.of("legacy-event"), collectionIds("Events/Active/Public"));
        assertEquals(before, series.get().get().getUpdateTime());
        assertEquals(1, logs(Level.SEVERE).size());
        assertTrue(logs(Level.SEVERE).get(0).contains(HoldReason.OLD_FIELDS_CHANGED.name()));
    }

    @Test
    public void inactiveSeriesConvertsAndDropsExpiredDatesWithoutCreatingSessions() throws Exception {
        seedOrganiser();
        NewEventData eventData = eventData(false);
        eventData.setIsActive(false);
        RecurrenceTemplateRepository.createRecurrenceTemplate(SERIES_ID, false, false,
                legacyTemplate(eventData, List.of()));

        RunResult result = cron(LocalDate.of(2026, 8, 23)).runAll();

        assertEquals(List.of(), result.createdEventIds());
        assertEquals(List.of(FIRST, SECOND), template(SERIES_ID, false, false).getRecurrenceData().getAllRecurrences());
        assertEquals(1, logs(Level.WARNING).stream().filter(log -> log.contains("InActive path")).count());

        assertTrue(cron(LocalDate.of(2026, 8, 26)).runAll().createdEventIds().isEmpty());
        assertEquals(List.of(SECOND), template(SERIES_ID, false, false).getRecurrenceData().getAllRecurrences());

        assertTrue(cron(LocalDate.of(2026, 9, 2)).runAll().createdEventIds().isEmpty());
        assertTrue(template(SERIES_ID, false, false).getRecurrenceData().getAllRecurrences().isEmpty());
        assertEquals(Map.of(FIRST_DATE, scheduled(), SECOND_DATE, scheduled()),
                schedule(SERIES_ID, false, false).getDates());

        var series = db.document(seriesPath(SERIES_ID, false, false));
        Timestamp before = series.get().get().getUpdateTime();
        assertTrue(cron(LocalDate.of(2026, 9, 3)).runAll().createdEventIds().isEmpty());
        assertEquals(before, series.get().get().getUpdateTime());
        assertTrue(collectionIds("Events/Active/Public").isEmpty());
    }

    @Test
    public void createsALaterDateEarlyAndTheCronStillCreatesEachOtherDateOnce() throws Exception {
        seedOrganiser();
        String thirdDate = "2026-09-08";
        seedSeries(true, eventData(false), RecurrenceSchedule.builder()
                .dates(new HashMap<>(Map.of(FIRST_DATE, scheduled(), SECOND_DATE, scheduled(), thirdDate, scheduled())))
                .startTime("19:00").timeZone("Australia/Sydney").createDaysBefore(2).version(1L)
                .reservedSlots(List.of(new ReservedSlot("alice@example.com", "Alice", 2))).build(),
                LocalDate.of(2026, 8, 20));
        doc(SERIES_LINK_PATH, JavaUtils.toMap(recurringLink()));
        doc("EventCollections/Active/Public/collection", Map.of(
                "recurringEventTemplateIds", List.of(SERIES_ID), "eventIds", List.of()));

        String third = cron(LocalDate.of(2026, 8, 20)).createSessionNow(SERIES_ID, thirdDate, 1L, ORGANISER_ID);

        assertEquals(timestamp("2026-09-08T09:00:00Z"), doc("Events/Active/Public/" + third).get("startDate"));
        assertEquals(2, ticketsOf(third).size());
        assertEquals(third, doc(SERIES_LINK_PATH).get("eventReference"));
        assertEquals(List.of(third), doc("EventCollections/Active/Public/collection").get("eventIds"));
        RecurrenceSchedule early = schedule(SERIES_ID, true, false);
        assertEquals(created(third), early.getDates().get(thirdDate));
        assertEquals(Long.valueOf(2), early.getVersion());
        assertEquals(3, template(SERIES_ID, true, false).getRecurrenceData().getAllRecurrences().size());

        List<String> byCron = new ArrayList<>();
        for (LocalDate day = LocalDate.of(2026, 8, 21); day.isBefore(LocalDate.of(2026, 9, 10)); day = day.plusDays(1)) {
            RunResult result = cron(day).runAll();
            assertEquals(List.of(), result.heldSeriesIds());
            assertEquals(List.of(), result.failedSeriesIds());
            byCron.addAll(result.createdEventIds());
            if (day.equals(LocalDate.of(2026, 8, 23))) {
                // The earlier date is now the next session.
                assertEquals(byCron.get(0), doc(SERIES_LINK_PATH).get("eventReference"));
            }
        }

        assertEquals(2, byCron.size());
        assertEquals(List.of(), logs(Level.SEVERE));
        assertEquals(3, collectionIds("Events/Active/Public").size());
        assertEquals(List.of(third, byCron.get(0), byCron.get(1)),
                doc("EventCollections/Active/Public/collection").get("eventIds"));
        assertEquals(Map.of(FIRST_DATE, created(byCron.get(0)), SECOND_DATE, created(byCron.get(1)),
                thirdDate, created(third)), schedule(SERIES_ID, false, false).getDates());
    }

    @Test
    public void creatingTheLastDateEarlyWithCreationOffLeavesTheMoveToTheCron() throws Exception {
        seedOrganiser();
        NewEventData eventData = eventData(true);
        seedSeries(false, eventData, RecurrenceSchedule.builder().dates(new HashMap<>(Map.of(SECOND_DATE, scheduled())))
                .startTime("19:00").timeZone("Australia/Sydney").createDaysBefore(2).version(1L).build(),
                LocalDate.of(2026, 8, 20));
        LocalDate today = LocalDate.of(2026, 8, 20);

        String eventId = cron(today).createSessionNow(SERIES_ID, SECOND_DATE, 1L, ORGANISER_ID);

        doc("Events/Active/Private/" + eventId);
        assertEquals(created(eventId), schedule(SERIES_ID, true, true).getDates().get(SECOND_DATE));
        assertEquals(List.of(SERIES_ID), cron(today.plusDays(1)).runAll().movedToInactiveSeriesIds());
        assertEquals(created(eventId), RecurringEventsService.readRecurrenceSeriesSchedule(SERIES_ID, ORGANISER_ID)
                .getDates().get(SECOND_DATE));
        assertEquals(List.of(), logs(Level.SEVERE));
    }

    @Test
    public void createSessionNowWritesNothingWhenACheckFails() throws Exception {
        seedOrganiser();
        LocalDate today = LocalDate.of(2026, 8, 26);
        seedConvertedSeries(true, Map.of(FIRST_DATE, scheduled(), SECOND_DATE, scheduled(),
                "2026-09-08", RecurrenceDate.builder().status(RecurrenceDateStatus.CANCELLED).build(),
                "2026-09-15", created("event-15")), today);
        String path = seriesPath(SERIES_ID, true, false);

        assertNotCreated(AuthorizationException.class, today, SECOND_DATE, 1L, "organiser-2");
        assertNotCreated(RecurrenceTemplateConflictException.class, today, SECOND_DATE, 2L, ORGANISER_ID);
        assertNotCreated(RecurrenceTemplateConflictException.class, today, "2026-09-08", 1L, ORGANISER_ID);
        assertNotCreated(RecurrenceTemplateConflictException.class, today, "2026-09-15", 1L, ORGANISER_ID);
        assertNotCreated(RecurrenceTemplateConflictException.class, today, "2026-09-22", 1L, ORGANISER_ID);
        assertNotCreated(IllegalArgumentException.class, today, FIRST_DATE, 1L, ORGANISER_ID);

        db.document(path).update("schedule.reservedSlots",
                List.of(Map.of("email", "a@example.com", "name", "A", "slots", 1000))).get();
        assertNotCreated(IllegalArgumentException.class, today, SECOND_DATE, 1L, ORGANISER_ID);
        db.document(path).update("schedule.reservedSlots", List.of()).get();

        db.document(path).update("recurrenceData.pastRecurrences", Map.of(FIRST_KEY, "event-from-old-cron")).get();
        assertNotCreated(RecurrenceTemplateConflictException.class, today, SECOND_DATE, 1L, ORGANISER_ID);
        db.document(path).update("recurrenceData.pastRecurrences", Map.of()).get();

        db.document(path).update("eventData.registrationDeadline", null).get();
        assertNotCreated(RecurrenceTemplateConflictException.class, today, SECOND_DATE, 1L, ORGANISER_ID);
        db.document(path).update("eventData.registrationDeadline", SECOND).get();

        doc(seriesPath(SERIES_ID, false, false), doc(path));
        assertNotCreated(RecurrenceTemplateConflictException.class, today, SECOND_DATE, 1L, ORGANISER_ID);
        db.document(path).delete().get();
        assertNotCreated(RecurrenceTemplateConflictException.class, today, SECOND_DATE, 1L, ORGANISER_ID);
    }

    private static void assertNotCreated(Class<? extends Exception> expected, LocalDate today, String date,
            long version, String uid) throws Exception {
        var before = seriesDocuments();
        try {
            cron(today).createSessionNow(SERIES_ID, date, version, uid);
            fail("Expected " + expected.getSimpleName());
        } catch (Exception e) {
            assertEquals(e.toString(), expected, e.getClass());
        }
        assertEquals(before, seriesDocuments());
        for (String collection : List.of("Events/Active/Public", "EventsMetadata")) {
            assertEquals(List.of(), collectionIds(collection));
        }
    }

    private static List<Object> seriesDocuments() throws Exception {
        List<Object> documents = new ArrayList<>();
        for (boolean active : List.of(true, false)) {
            documents.add(db.document(seriesPath(SERIES_ID, active, false)).get().get().getData());
        }
        return documents;
    }

    @Test
    public void twoRequestsAtOnceCreateOneSession() throws Exception {
        LocalDate today = LocalDate.of(2026, 8, 20);
        Callable<Boolean> click = () -> createsSession(today);

        assertOneSessionFromConcurrentCalls(today, click, click);
    }

    @Test
    public void aRequestAtTheSameTimeAsTheCronCreatesOneSession() throws Exception {
        // 23 August is the create date of the first session, so the cron creates it too.
        LocalDate today = LocalDate.of(2026, 8, 23);

        assertOneSessionFromConcurrentCalls(today, () -> createsSession(today),
                () -> !cron(today).runSeries(SERIES_ID).createdEventIds().isEmpty());
    }

    private static boolean createsSession(LocalDate today) throws Exception {
        try {
            cron(today).createSessionNow(SERIES_ID, FIRST_DATE, 1L, ORGANISER_ID);
            return true;
        } catch (RecurrenceTemplateConflictException expected) {
            return false;
        }
    }

    private static void assertOneSessionFromConcurrentCalls(LocalDate today, Callable<Boolean> first,
            Callable<Boolean> second) throws Exception {
        seedOrganiser();
        seedConvertedSeries(true, Map.of(FIRST_DATE, scheduled(), SECOND_DATE, scheduled()), today.minusDays(1));
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            List<Future<Boolean>> results = Stream.of(first, second).map(call -> executor.submit(() -> {
                start.await();
                return call.call();
            })).toList();
            start.countDown();
            assertEquals(1, (results.get(0).get() ? 1 : 0) + (results.get(1).get() ? 1 : 0));
        } finally {
            executor.shutdownNow();
        }
        assertEquals(1, collectionIds("Events/Active/Public").size());
        assertEquals(Long.valueOf(2), schedule(SERIES_ID, true, false).getVersion());
    }

    @Test
    public void theCreateSessionRequestReturnsTheEventAndStoredSchedule() throws Exception {
        LocalDate today = LocalDate.now(SYDNEY);
        String date = today.plusDays(30).toString();
        seedOrganiser();
        seedConvertedSeries(true, Map.of(date, scheduled()), today);

        UpdateRecurrenceSeriesResponse response = new CreateRecurrenceSessionHandler().handle(
                new CreateRecurrenceSessionRequest(SERIES_ID, date, 1L), AuthContext.authenticated(ORGANISER_ID));

        List<String> events = collectionIds("Events/Active/Public");
        assertEquals(1, events.size());
        assertEquals(Long.valueOf(2), response.version());
        assertEquals(created(events.get(0)), response.schedule().getDates().get(date));
    }

    private static RecurrenceScheduleCronService cron(LocalDate today) {
        return cron(today, today);
    }

    private static RecurrenceScheduleCronService cron(LocalDate today, LocalDate cutoverDate) {
        return new RecurrenceScheduleCronService(Clock.fixed(runInstant(today), ZoneOffset.UTC), cutoverDate);
    }

    // The cron runs at 00:00 Sydney time; a few minutes later is still that day.
    private static Instant runInstant(LocalDate today) {
        return today.atStartOfDay(SYDNEY).plusMinutes(5).toInstant();
    }

    private static RecurrenceTemplate legacyTemplate(NewEventData eventData, List<ReservedSlot> slots) {
        return RecurrenceTemplate.builder().eventData(eventData).recurrenceData(RecurrenceData.builder()
                .frequency(RecurrenceData.Frequency.WEEKLY)
                .recurrenceAmount(1)
                .createDaysBefore(2)
                .recurrenceEnabled(true)
                .allRecurrences(List.of(FIRST, SECOND))
                .pastRecurrences(Map.of())
                .reservedSlots(new ArrayList<>(slots))
                .build()).build();
    }

    private static void seedConvertedSeries(boolean enabled, Map<String, RecurrenceDate> dates, LocalDate seededOn)
            throws Exception {
        seedConvertedSeries(enabled, 2, dates, seededOn);
    }

    private static void seedConvertedSeries(boolean enabled, int createDaysBefore, Map<String, RecurrenceDate> dates,
            LocalDate seededOn) throws Exception {
        RecurrenceSchedule schedule = RecurrenceSchedule.builder().dates(new HashMap<>(dates)).startTime("19:00")
                .timeZone("Australia/Sydney").createDaysBefore(createDaysBefore).version(1L).build();
        seedSeries(enabled, eventData(false), schedule, seededOn);
    }

    private static void seedSeries(boolean enabled, NewEventData eventData, RecurrenceSchedule schedule,
            LocalDate seededOn) throws Exception {
        boolean active = eventData.getIsActive();
        boolean privateEvent = eventData.getIsPrivate();
        RecurrenceTemplateRepository.createRecurrenceTemplate(SERIES_ID, active, privateEvent,
                legacyTemplate(eventData, List.of()));
        db.document(seriesPath(SERIES_ID, active, privateEvent)).update("unmappedField", "kept").get();
        FirebaseService.createFirestoreTransaction(transaction -> {
            var copy = RecurrenceSeriesRepository.readAllCopies(SERIES_ID, transaction).get(0);
            RecurrenceSeriesRepository.update(copy, new SeriesWrite(schedule, runInstant(seededOn), Map.of(),
                    Map.of("recurrenceEnabled", enabled)), transaction);
            return null;
        });
    }

    private static NewEventData eventData(boolean isPrivate) {
        NewEventData data = RecurringEventsIntegrationTest.eventData(isPrivate);
        data.setLocation(LOCATION);
        return data;
    }

    private static RecurrenceDate scheduled() {
        return RecurrenceDate.builder().status(RecurrenceDateStatus.SCHEDULED).build();
    }

    private static RecurrenceDate created(String eventId) {
        return RecurrenceDate.builder().status(RecurrenceDateStatus.CREATED).eventId(eventId).build();
    }

    private static CustomEventLink recurringLink() {
        return new CustomEventLink("weekly", "Weekly", "link-1", "stale-event", SERIES_ID, "Series", "recurring");
    }

    private static String seriesPath(String seriesId, boolean isActive, boolean isPrivate) {
        return "RecurringEvents/" + (isActive ? "Active" : "InActive") + "/" + (isPrivate ? "Private" : "Public") + "/"
                + seriesId;
    }

    private static RecurrenceSchedule schedule(String seriesId, boolean isActive, boolean isPrivate) throws Exception {
        RecurrenceSchedule schedule = db.document(seriesPath(seriesId, isActive, isPrivate)).get().get()
                .get("schedule", RecurrenceSchedule.class);
        assertTrue("Missing schedule on " + seriesId, schedule != null);
        return schedule;
    }

    private static RecurrenceTemplate template(String seriesId, boolean isActive, boolean isPrivate) throws Exception {
        return db.document(seriesPath(seriesId, isActive, isPrivate)).get().get().toObject(RecurrenceTemplate.class);
    }

    private static List<Map<String, Object>> ordersOf(String eventId) throws Exception {
        List<Map<String, Object>> orders = new ArrayList<>();
        for (Object orderId : (List<?>) doc("EventsMetadata/" + eventId).get("orderIds")) {
            orders.add(doc("Orders/" + orderId));
        }
        return orders;
    }

    private static List<Map<String, Object>> ticketsOf(String eventId) throws Exception {
        List<Map<String, Object>> tickets = new ArrayList<>();
        for (QueryDocumentSnapshot ticket : db.collection("Tickets").whereEqualTo("eventId", eventId).get().get()) {
            tickets.add(ticket.getData());
        }
        return tickets;
    }

    private static List<Map<String, Object>> stripIds(List<Map<String, Object>> documents) {
        return documents.stream().map(document -> {
            Map<String, Object> stripped = new HashMap<>(document);
            for (String field : List.of("orderId", "ticketId", "eventId", "tickets", "datePurchased",
                    "purchaseDate")) {
                stripped.remove(field);
            }
            return stripped;
        }).toList();
    }

    private List<String> logs(Level level) {
        synchronized (logs) {
            return logs.stream().filter(log -> log.getLevel().equals(level)).map(LogRecord::getMessage).toList();
        }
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

    private static Timestamp timestamp(String instant) {
        return Timestamp.parseTimestamp(instant);
    }
}
