package com.functions.events.services;

import static com.functions.events.services.RecurringEventsIntegrationTest.clearEmulator;
import static com.functions.events.services.RecurringEventsIntegrationTest.setStaticDb;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.BufferedWriter;
import java.io.StringWriter;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.functions.events.repositories.RecurringEventsCronRunRepository;
import com.functions.firebase.services.FirebaseService;
import com.functions.stripe.config.StripeConfig;
import com.functions.tickets.controllers.ExpirePendingBookingsCronEndpoint;
import com.functions.tickets.services.BookingApprovalService;
import com.functions.tickets.services.BookingApprovalService.ExpirePendingOrdersResult;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreOptions;
import com.google.cloud.functions.HttpRequest;
import com.google.cloud.functions.HttpResponse;

/** The check for a missed recurringEventsCron run, against the Firestore emulator. */
public class RecurringEventsCronWatchIntegrationTest {
    private static final String PROJECT_ID = "recurring-cron-watch-test";
    private static final Logger WATCH_LOGGER = Logger.getLogger(RecurringEventsCronWatch.class.getName());
    private static final LocalDate DAY = LocalDate.of(2027, 1, 12);
    private static Firestore db;
    private Object previousDb;
    private final List<String> errors = new ArrayList<>();
    private final Handler logHandler = new Handler() {
        @Override
        public void publish(LogRecord record) {
            if (record.getLevel() == Level.SEVERE) {
                synchronized (errors) {
                    errors.add(record.getMessage());
                }
            }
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
        previousDb = setStaticDb(FirebaseService.class, db);
        WATCH_LOGGER.addHandler(logHandler);
    }

    @After
    public void tearDown() throws Exception {
        if (db == null) {
            return;
        }
        WATCH_LOGGER.removeHandler(logHandler);
        setStaticDb(FirebaseService.class, previousDb);
    }

    @Test
    public void theExpiryCronReportsAMissedRunOnceFrom0030() throws Exception {
        RecurringEventsCronRunRepository.recordCompleted(DAY.minusDays(1));

        assertEquals("{\"checked\":0,\"expired\":0,\"errors\":0}", callExpiryCron(at(DAY, 0, 29), 200));
        assertEquals(List.of(), errors);
        assertNull(state().getString("alertedDate"));

        callExpiryCron(at(DAY, 0, 30), 200);
        callExpiryCron(at(DAY, 0, 45), 200);
        callExpiryCron(at(DAY, 23, 45), 200);

        assertEquals(1, errors.size());
        assertTrue(errors.get(0).startsWith("recurringEventsCron did not finish on"));
        assertEquals(DAY.toString(), state().getString("alertedDate"));
    }

    @Test
    public void aFinishedRunIsNotReportedAndTheNextMissedDaysAre() throws Exception {
        RecurringEventsCronRunRepository.recordCompleted(DAY);
        RecurringEventsCronWatch.check(at(DAY, 0, 30));
        RecurringEventsCronWatch.check(at(DAY, 23, 45));
        assertEquals(List.of(), errors);

        RecurringEventsCronWatch.check(at(DAY.plusDays(1), 0, 30));
        RecurringEventsCronWatch.check(at(DAY.plusDays(2), 0, 30));
        assertEquals(2, errors.size());
    }

    @Test
    public void aManualDaytimeRunCountsForItsOwnDayOnly() throws Exception {
        RecurringEventsCronRunRepository.recordCompleted(DAY.minusDays(1));
        RecurringEventsCronWatch.check(at(DAY, 0, 30));

        RecurringEventsCronRunRepository.recordCompleted(DAY);
        RecurringEventsCronWatch.check(at(DAY, 14, 0));
        assertEquals(1, errors.size());

        RecurringEventsCronWatch.check(at(DAY.plusDays(1), 0, 30));
        assertEquals(2, errors.size());
    }

    @Test
    public void anOlderRunThatFinishesLateDoesNotReplaceANewerDate() throws Exception {
        RecurringEventsCronRunRepository.recordCompleted(DAY);
        RecurringEventsCronRunRepository.recordCompleted(DAY.minusDays(1));

        assertEquals(DAY.toString(), state().getString("lastCompletedDate"));
    }

    @Test
    public void anAbsentRecordStartsTheWatchWithTheNextNight() throws Exception {
        RecurringEventsCronWatch.check(at(DAY, 0, 29));
        assertFalse(state().exists());

        RecurringEventsCronWatch.check(at(DAY, 0, 45));

        assertEquals(List.of(), errors);
        assertEquals(DAY.toString(), state().getString("lastCompletedDate"));
        assertNull(state().getString("alertedDate"));

        RecurringEventsCronWatch.check(at(DAY.plusDays(1), 0, 30));
        assertEquals(1, errors.size());
    }

    @Test
    public void concurrentChecksReportAMissedRunOnce() throws Exception {
        RecurringEventsCronRunRepository.recordCompleted(DAY.minusDays(1));
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> checks = new ArrayList<>();
        try {
            for (int i = 0; i < 4; i++) {
                checks.add(pool.submit(() -> {
                    start.await();
                    RecurringEventsCronWatch.check(at(DAY, 0, 30));
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> check : checks) {
                check.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, errors.size());
        assertTrue(errors.get(0).startsWith("recurringEventsCron did not finish on"));
    }

    @Test
    public void aClaimThatIsRetriedAfterItsCommitStillReports() throws Exception {
        RecurringEventsCronRunRepository.recordCompleted(DAY.minusDays(1));

        // Runs the same callback twice, as the SDK does when it loses the reply to a commit.
        try (var firebase = mockStatic(FirebaseService.class, invocation -> {
            if (invocation.getMethod().getName().equals("createFirestoreTransaction")) {
                invocation.callRealMethod();
            }
            return invocation.callRealMethod();
        })) {
            RecurringEventsCronWatch.check(at(DAY, 0, 30));
        }

        assertEquals(1, errors.size());
    }

    @Test
    public void the0030DeadlineIsSydneyTimeAcrossTheEndOfDaylightSaving() throws Exception {
        // Sydney leaves daylight saving at 03:00 on 4 April 2027, from UTC+11 to UTC+10.
        RecurringEventsCronRunRepository.recordCompleted(LocalDate.of(2027, 4, 4));

        RecurringEventsCronWatch.check(fixed("2027-04-04T13:30:00Z"));
        RecurringEventsCronWatch.check(fixed("2027-04-04T14:29:00Z"));
        assertEquals(List.of(), errors);

        RecurringEventsCronWatch.check(fixed("2027-04-04T14:30:00Z"));
        assertEquals(1, errors.size());
    }

    @Test
    public void aFailedCheckDoesNotChangeTheExpiryResponse() throws Exception {
        db.document("CronRuns/recurringEventsCron")
                .set(Map.of("lastCompletedDate", "not a date")).get();

        assertEquals("{\"checked\":0,\"expired\":0,\"errors\":0}", callExpiryCron(at(DAY, 0, 30), 200));
        assertEquals(List.of("Could not check that recurringEventsCron finished"), errors);
    }

    @Test
    public void aFailedExpiryPassStillChecksTheNightlyRun() throws Exception {
        RecurringEventsCronRunRepository.recordCompleted(DAY.minusDays(1));

        try (var service = mockStatic(BookingApprovalService.class)) {
            service.when(BookingApprovalService::expirePendingOrders).thenThrow(new IllegalStateException("down"));
            serve(at(DAY, 0, 30), 500);
        }

        assertEquals(1, errors.size());
    }

    private static String callExpiryCron(Clock clock, int status) throws Exception {
        try (var service = mockStatic(BookingApprovalService.class)) {
            service.when(BookingApprovalService::expirePendingOrders)
                    .thenReturn(new ExpirePendingOrdersResult(0, 0, 0));
            return serve(clock, status);
        }
    }

    private static String serve(Clock clock, int status) throws Exception {
        var request = mock(HttpRequest.class);
        var response = mock(HttpResponse.class);
        var body = new StringWriter();
        var writer = new BufferedWriter(body);
        when(request.getMethod()).thenReturn("GET");
        when(response.getWriter()).thenReturn(writer);
        try (var stripe = mockStatic(StripeConfig.class)) {
            new ExpirePendingBookingsCronEndpoint(clock).service(request, response);
        }
        verify(response).setStatusCode(status);
        writer.flush();
        return body.toString();
    }

    private static Clock at(LocalDate date, int hour, int minute) {
        Instant instant = LocalDateTime.of(date.getYear(), date.getMonth(), date.getDayOfMonth(), hour, minute)
                .atZone(RecurrenceScheduleCronService.CRON_ZONE).toInstant();
        return Clock.fixed(instant, ZoneOffset.UTC);
    }

    private static Clock fixed(String instant) {
        return Clock.fixed(Instant.parse(instant), ZoneOffset.UTC);
    }

    private static DocumentSnapshot state() throws Exception {
        return db.document("CronRuns/recurringEventsCron").get().get();
    }
}
