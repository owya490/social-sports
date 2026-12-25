package com.functions.events.tools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.functions.events.models.NewEventData;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.models.ReservedSlot;
import com.functions.events.services.RecurrenceScheduleConversion.HoldReason;
import com.functions.events.tools.ProdReadOnlyGuard.TokenInfoClient;
import com.functions.events.tools.ReadOnlyFirestore.Document;
import com.functions.events.tools.RecurrenceSnapshotLoader.Loaded;
import com.functions.events.verification.RecurrenceSnapshot;
import com.functions.events.verification.RecurrenceSnapshot.CustomLink;
import com.functions.events.verification.RecurrenceSnapshot.LiveEvent;
import com.functions.events.verification.RecurrenceSnapshot.SeriesCopy;
import com.functions.events.verification.RecurrenceSnapshot.StoragePath;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.FirestoreOptions;

public class RecurringDryRunTest {
    private static final String PROD = "socialsportsprod";
    private static final String DEV = "socialsports-44162";
    private static final String HOST = "FIRESTORE_EMULATOR_HOST";
    private static final String KEY = "RECURRING_DRY_RUN_KEY_FILE";

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void refusesInvalidArguments() {
        assertRefused(new String[0], Map.of(), "--project and --out are required");
        assertRefused(new String[] {"--project", DEV, "--out", "out", "--now", "today"}, Map.of(), "ISO instant");
        assertRefused(new String[] {"--project", DEV, "--out", "out", "--cutover-date", "2027-02-30"},
                Map.of(), "YYYY-MM-DD");
    }

    @Test
    public void refusesUnsupportedProjectsAndEmulatorHosts() {
        assertRefused(args("a-project"), Map.of(), "without a local Firestore emulator");
        assertRefused(args("a-project"), Map.of(HOST, "other.example.com:8080"), "must use localhost");
        assertRefused(args("a-project"), Map.of(HOST, "127.0.0.1:65536"), "valid port");
        assertRefused(args(DEV), Map.of(HOST, "localhost:8080"), "Unset FIRESTORE_EMULATOR_HOST");
    }

    @Test
    public void usesTheLoopbackHostWithEmulatorCredentials() {
        String host = "127.0.0.1:8797";
        PrintStream output = new PrintStream(new ByteArrayOutputStream());
        int code = RecurringDryRun.run(args("demo-dryrun"), Map.of(HOST, host), output, output,
                new ProdReadOnlyGuard(), options -> {
                    assertEquals(host, options.getHost());
                    assertTrue(options.getCredentials() instanceof FirestoreOptions.EmulatorCredentials);
                    throw new IllegalStateException("Stop before opening the connection");
                });
        assertEquals(1, code);
    }

    @Test
    public void refusesKeyFilesAndEmulatorHostsForProduction() {
        assertRefused(args(PROD), Map.of(KEY, "unread-file"), "Unset RECURRING_DRY_RUN_KEY_FILE");
        assertRefused(args(PROD), Map.of(HOST, "127.0.0.1:8080"), "Unset FIRESTORE_EMULATOR_HOST");
    }

    @Test
    public void refusesProductionWithoutExpectedServiceAccount() {
        assertRefused(args(PROD), Map.of("RECURRING_DRY_RUN_ACCESS_TOKEN", "test-token"),
                "Set RECURRING_DRY_RUN_EXPECTED_SA for production.");
    }

    @Test
    public void refusesApplicationCredentialsForEveryProject() {
        Map<String, String> env = Map.of("GOOGLE_APPLICATION_CREDENTIALS", "");
        assertRefused(args(PROD), env, "Unset GOOGLE_APPLICATION_CREDENTIALS");
        assertRefused(args(DEV), env, "Unset GOOGLE_APPLICATION_CREDENTIALS");
        assertRefused(args("demo-dryrun"), Map.of("GOOGLE_APPLICATION_CREDENTIALS", "unread-file",
                HOST, "localhost:8080"), "Unset GOOGLE_APPLICATION_CREDENTIALS");
    }

    @Test
    public void refusesDevKeyWithWrongProjectBeforeLoadingCredentials() throws Exception {
        Path metadata = temp.newFile("metadata.json").toPath();
        Files.writeString(metadata, "{\"project_id\":\"another-project\"}");
        assertRefused(args(DEV), Map.of(KEY, metadata.toString()), "project_id must match --project");
        assertRefused(args(DEV), Map.of(KEY, "functions_key.json"), "separate development key file");
    }

    @Test
    public void refusesDevKeyWithATypeOtherThanServiceAccount() throws Exception {
        Path metadata = temp.newFile("metadata.json").toPath();
        Files.writeString(metadata, "{\"project_id\":\"" + DEV + "\",\"type\":\"authorized_user\"}");
        assertRefused(args(DEV), Map.of(KEY, metadata.toString()), "type must be service_account");
    }

    @Test
    public void reportsTheExplicitCutoverDateOrDefaultsToSydney() throws Exception {
        Path dir = temp.newFolder().toPath();
        List<String> args = List.of("--project", DEV, "--out", dir.toString(), "--now", "2026-12-19T13:00:00Z");
        Map<String, String> env = Map.of("RECURRING_DRY_RUN_ACCESS_TOKEN", "test-token");
        Timestamp start = Timestamp.parseTimestamp("2026-12-21T08:00:00Z");
        NewEventData event = new NewEventData();
        event.setLocation("Sydney NSW 2000, Australia");
        event.setStartDate(start);
        event.setEndDate(Timestamp.parseTimestamp("2026-12-21T09:00:00Z"));
        event.setRegistrationDeadline(start);
        RecurrenceData recurrence = RecurrenceData.builder().createDaysBefore(2).recurrenceEnabled(true)
                .frequency(RecurrenceData.Frequency.WEEKLY)
                .allRecurrences(List.of(start, Timestamp.parseTimestamp("2026-12-28T08:00:00Z"))).build();
        Document document = mock(Document.class);
        when(document.id()).thenReturn("series");
        when(document.template()).thenReturn(RecurrenceTemplate.builder()
                .eventData(event).recurrenceData(recurrence).build());
        Function<FirestoreOptions, ReadOnlyFirestore> connect = options -> {
            assertEquals(DEV, options.getQuotaProjectId());
            ReadOnlyFirestore firestore = mock(ReadOnlyFirestore.class);
            when(firestore.stream("RecurringEvents/Active/Public")).thenReturn(Stream.of(document));
            return firestore;
        };
        Path aggregate = dir.resolve("aggregate.json");
        ObjectMapper mapper = new ObjectMapper();
        try (PrintStream output = new PrintStream(new ByteArrayOutputStream())) {
            assertEquals(0, RecurringDryRun.run(args.toArray(String[]::new), env, output, output,
                    new ProdReadOnlyGuard(), connect));
            JsonNode defaultReport = mapper.readTree(aggregate.toFile());
            assertEquals("2026-12-20", defaultReport.path("cutoverDate").asText());
            assertEquals(1, defaultReport.at("/diffTypes/MISSED_TO_CANCELLED").asInt(-1));

            var explicit = new ArrayList<>(args);
            explicit.addAll(List.of("--cutover-date", "2026-12-17"));
            assertEquals(0, RecurringDryRun.run(explicit.toArray(String[]::new), env, output, output,
                    new ProdReadOnlyGuard(), connect));
            assertEquals("2026-12-17", mapper.readTree(aggregate.toFile()).path("cutoverDate").asText());
            JsonNode series = mapper.readTree(dir.resolve("series.json").toFile());
            assertEquals(2, series.at("/series/dateCounts/SCHEDULED").asInt(-1));
            assertEquals("2026-12-21", series.at("/series/opensAtFirstRun/0").asText());

            var future = new ArrayList<>(args);
            future.addAll(List.of("--cutover-date", "2026-12-26"));
            assertEquals(0, RecurringDryRun.run(future.toArray(String[]::new), env, output, output,
                    new ProdReadOnlyGuard(), connect));
            JsonNode forecast = mapper.readTree(aggregate.toFile());
            assertEquals(1, forecast.path("opensAtFirstRun").asInt(-1));
            assertEquals("2026-12-19T13:00:00Z", forecast.path("now").asText());
            assertEquals("2026-12-25T13:00:00Z", forecast.path("firstRunAt").asText());
            JsonNode futureSeries = mapper.readTree(dir.resolve("series.json").toFile());
            assertEquals("2026-12-28", futureSeries.at("/series/opensAtFirstRun/0").asText());
        }
    }

    @Test
    public void reportsStateCodeAndInvalidDataWithoutPersonalDetails() throws Exception {
        NewEventData event = new NewEventData();
        event.setName("Synthetic private title");
        event.setDescription("Synthetic private description");
        event.setOrganiserId("synthetic-private-organiser");
        event.setEventLink("synthetic-private-slug");
        event.setLocation("Synthetic place, Brisbane QLD 4000, Australia");
        event.setStartDate(Timestamp.parseTimestamp("2027-01-11T08:00:00Z"));
        event.setEndDate(Timestamp.parseTimestamp("2027-01-11T09:00:00Z"));
        event.setRegistrationDeadline(event.getStartDate());
        RecurrenceData recurrence = RecurrenceData.builder().createDaysBefore(2).recurrenceEnabled(true)
                .frequency(RecurrenceData.Frequency.WEEKLY)
                .reservedSlots(List.of(new ReservedSlot("reserved@example.com", "Synthetic guest name", 2)))
                .allRecurrences(List.of(Timestamp.parseTimestamp("2027-01-18T09:00:00Z"))).build();
        SeriesCopy qld = new SeriesCopy(StoragePath.ACTIVE_PUBLIC,
                RecurrenceTemplate.builder().eventData(event).recurrenceData(recurrence).build(), null);
        NewEventData sydney = new NewEventData();
        sydney.setLocation("Sydney NSW 2000, Australia");
        sydney.setStartDate(event.getStartDate());
        sydney.setEndDate(event.getEndDate());
        sydney.setRegistrationDeadline(event.getStartDate());
        SeriesCopy invalid = new SeriesCopy(StoragePath.INACTIVE_PUBLIC,
                RecurrenceTemplate.builder().eventData(sydney).recurrenceData(recurrence).build(), null);
        var snapshot = new RecurrenceSnapshot(Map.of("qld", List.of(qld), "invalid", List.of(invalid)), Map.of(),
                Set.of(), Set.of(), List.of(new CustomLink(event.getOrganiserId(), "link-test", event.getEventLink(), null)));
        Path dir = temp.newFolder().toPath();
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        RecurringDryRun.writeReport("demo-report", dir, Instant.parse("2026-12-19T00:00:00Z"),
                LocalDate.parse("2026-12-19"), new Loaded(snapshot, Map.of()), new PrintStream(output));

        String series = Files.readString(dir.resolve("series.json"));
        String aggregate = Files.readString(dir.resolve("aggregate.json"));
        for (String privateValue : List.of(event.getName(), event.getDescription(), event.getOrganiserId(),
                event.getEventLink(), event.getLocation(), "Synthetic place", "reserved@example.com", "Synthetic guest name")) {
            assertFalse(privateValue, (series + aggregate + output).contains(privateValue));
        }
        var mapper = new ObjectMapper();
        JsonNode qldReport = mapper.readTree(series).path("qld");
        assertEquals("HELD", qldReport.path("state").asText());
        assertEquals("NO_DAYLIGHT_SAVING", qldReport.path("holdReason").asText());
        assertEquals("QLD", qldReport.path("holdDetail").asText());
        assertEquals("NO_TICKET_TYPE", qldReport.path("reservedSlotProblem").asText());
        JsonNode missing = mapper.readTree(series).path("id-" + RecurrenceSnapshotLoader.hashId(event.getEventLink()));
        assertEquals("MISSING", missing.path("state").asText());
        assertTrue(missing.path("paths").isEmpty());
        assertEquals(List.of("CUSTOM_LINK_TARGET"), missing.path("violations").findValuesAsText("rule"));
        assertEquals("Link names a missing series", missing.at("/violations/0/detail").asText());
        JsonNode aggregateReport = mapper.readTree(aggregate);
        assertEquals("2026-12-19", aggregateReport.path("cutoverDate").asText());
        assertEquals(3, aggregateReport.path("seriesTotal").asInt());
        assertEquals(1, aggregateReport.path("states").path("MISSING").asInt());
        assertEquals(1, aggregateReport.path("violations").path("CUSTOM_LINK_TARGET").asInt());
        assertTrue(aggregateReport.path("invalidDataHolds").get(0).path("detail").asText()
                .contains("is not at the UTC time of eventData.startDate"));
        JsonNode holdReasons = aggregateReport.path("holdReasons");
        assertEquals(HoldReason.values().length, holdReasons.size());
        for (HoldReason reason : HoldReason.values()) {
            int expected = reason == HoldReason.INVALID_DATA || reason == HoldReason.NO_DAYLIGHT_SAVING ? 1 : 0;
            assertEquals(reason.name(), expected, holdReasons.path(reason.name()).asInt(-1));
        }
    }

    @Test
    public void redactsInvalidIdsAndDatesFromTheReports() throws Exception {
        NewEventData event = new NewEventData();
        event.setStartDate(Timestamp.parseTimestamp("2027-01-11T08:00:00Z"));
        event.setEndDate(Timestamp.parseTimestamp("2027-01-11T09:00:00Z"));
        event.setRegistrationDeadline(event.getStartDate());
        String date = "2027-01-11";
        String invalidId = "guest@example.com";
        String invalidDate = "guest@example.com: draft";
        String invalidSeriesId = "private-series@example.com";
        String otherInvalidId = "Private guest name";
        Instant start = Instant.parse("2027-01-11T08:00:00Z");
        String sharedDate = "2027-01-18";
        String sharedId = "private-shared@example.com";
        RecurrenceDate shared = RecurrenceDate.builder().status(RecurrenceDateStatus.CREATED).eventId(sharedId).build();
        RecurrenceSchedule schedule = RecurrenceSchedule.builder().version(1L)
                .startTime("19:00").timeZone("Australia/Sydney").createDaysBefore(2)
                .dates(Map.of(date, RecurrenceDate.builder()
                        .status(RecurrenceDateStatus.CREATED).eventId(invalidId).build(), sharedDate, shared))
                .build();
        SeriesCopy copy = new SeriesCopy(StoragePath.ACTIVE_PUBLIC, RecurrenceTemplate.builder()
                .eventData(event).recurrenceData(RecurrenceData.builder().build()).build(), schedule);
        var other = new SeriesCopy(StoragePath.ACTIVE_PUBLIC, copy.template(),
                schedule.toBuilder().dates(Map.of(sharedDate, shared)).build());
        var invalid = new SeriesCopy(StoragePath.ACTIVE_PUBLIC, copy.template(),
                schedule.toBuilder().dates(Map.of(invalidDate, RecurrenceDate.builder().build())).build());
        var snapshot = new RecurrenceSnapshot(Map.of("series", List.of(copy), "other-series", List.of(other),
                invalidSeriesId, List.of(invalid)), Map.of(
                otherInvalidId, new LiveEvent(otherInvalidId, StoragePath.ACTIVE_PUBLIC, start, "series", date),
                "event", new LiveEvent("event", StoragePath.ACTIVE_PUBLIC, start, "series", date),
                sharedId, new LiveEvent(sharedId, StoragePath.ACTIVE_PUBLIC, Instant.parse("2027-01-18T08:00:00Z"),
                        "other-series", sharedDate)),
                Set.of(), Set.of(sharedId), List.of(new CustomLink(null, "link-test", "series", "private-wrong-slug")));
        Path dir = temp.newFolder().toPath();

        RecurringDryRun.writeReport("demo-report", dir, Instant.parse("2026-12-19T00:00:00Z"),
                LocalDate.parse("2026-12-19"), new Loaded(snapshot, Map.of()),
                new PrintStream(new ByteArrayOutputStream()));

        String json = Files.readString(dir.resolve("series.json"));
        assertFalse(json.contains(invalidDate));
        assertFalse(json.contains(invalidId));
        assertFalse(json.contains(invalidSeriesId));
        assertFalse(json.contains(otherInvalidId));
        assertFalse(json.contains(sharedId));
        assertFalse(json.contains("private-wrong-slug"));
        JsonNode rows = new ObjectMapper().readTree(json);
        JsonNode result = rows.path("series");
        assertEquals("ALREADY_CONVERTED", result.path("state").asText());
        List<String> details = result.path("violations").findValuesAsText("detail");
        assertTrue(details.contains("Session is missing"));
        assertTrue(details.contains("More than one series claims the session"));
        assertTrue(details.contains("Session points to a different series"));
        assertTrue(details.contains("Link points to the wrong session"));
        assertTrue(details.contains("More than one live session is on the same date"));
        JsonNode violations = rows.at("/id-ed1ceba1e289/violations");
        assertEquals(2, Collections.frequency(violations.findValuesAsText("rule"), "SCHEDULE_VALID"));
        assertTrue(violations.findValuesAsText("detail").containsAll(List.of("Date key is invalid", "Date status is missing")));
        violations.forEach(violation -> assertTrue(violation.path("date").isNull()));
    }

    @Test
    public void hashesTheEventIdForAMovedSession() throws Exception {
        String eventId = "guest@example.com";
        Timestamp start = Timestamp.parseTimestamp("2027-01-11T08:00:00Z");
        NewEventData event = new NewEventData();
        event.setStartDate(start);
        event.setEndDate(Timestamp.parseTimestamp("2027-01-11T09:00:00Z"));
        event.setRegistrationDeadline(start);
        event.setLocation("Sydney NSW 2000, Australia");
        RecurrenceData recurrence = RecurrenceData.builder().recurrenceEnabled(true).createDaysBefore(2)
                .allRecurrences(List.of(start)).pastRecurrences(Map.of("2027-01-11 19:00:00 GMT+11", eventId))
                .build();
        var copy = new SeriesCopy(StoragePath.ACTIVE_PUBLIC,
                RecurrenceTemplate.builder().eventData(event).recurrenceData(recurrence).build(), null);
        var moved = new LiveEvent(eventId, StoragePath.ACTIVE_PUBLIC, Instant.parse("2027-01-12T08:00:00Z"), null, null);
        var snapshot = new RecurrenceSnapshot(Map.of("series", List.of(copy)), Map.of(eventId, moved),
                Set.of(), Set.of(eventId), List.of());
        Path dir = temp.newFolder().toPath();

        RecurringDryRun.writeReport("demo-report", dir, Instant.parse("2026-12-19T00:00:00Z"),
                LocalDate.parse("2026-12-19"), new Loaded(snapshot, Map.of()),
                new PrintStream(new ByteArrayOutputStream()));

        String json = Files.readString(dir.resolve("series.json"));
        assertFalse(json.contains(eventId));
        assertEquals("id-513935c4d2db", new ObjectMapper().readTree(json).at("/series/movedSessions/0/eventId").asText());
    }

    @Test
    public void refusesToWriteReportsWithDuplicateSeriesKeys() throws Exception {
        SeriesCopy copy = new SeriesCopy(StoragePath.ACTIVE_PUBLIC, RecurrenceTemplate.builder().build(), null);
        var snapshot = new RecurrenceSnapshot(Map.of("id-ed1ceba1e289", List.of(copy)), Map.of(), Set.of(), Set.of(),
                List.of(new CustomLink("organiser", "link-one", "private-series@example.com", null)));
        Path dir = temp.newFolder().toPath();

        try (PrintStream output = new PrintStream(new ByteArrayOutputStream())) {
            RecurringDryRun.writeReport("demo-report", dir, Instant.parse("2026-12-19T00:00:00Z"),
                    LocalDate.parse("2026-12-19"), new Loaded(snapshot, Map.of()), output);
            fail("The report has duplicate series keys");
        } catch (IOException e) {
            assertEquals("Two series have the same report ID.", e.getMessage());
        }
        assertFalse(Files.exists(dir.resolve("series.json")));
        assertFalse(Files.exists(dir.resolve("aggregate.json")));
    }

    private static String[] args(String project) {
        return new String[] {"--project", project, "--out", "unused"};
    }

    @SuppressWarnings("unchecked")
    private static void assertRefused(String[] args, Map<String, String> env, String reason) {
        TokenInfoClient tokenInfo = mock(TokenInfoClient.class);
        Function<FirestoreOptions, ReadOnlyFirestore> connect = mock(Function.class);
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();

        int code = RecurringDryRun.run(args, env, new PrintStream(stdout), new PrintStream(stderr),
                new ProdReadOnlyGuard(tokenInfo), connect);

        assertEquals(stderr.toString(), 2, code);
        assertTrue(stderr.toString(), stderr.toString().contains(reason));
        assertEquals("", stdout.toString());
        verifyNoInteractions(tokenInfo, connect);
    }
}
