package com.functions.events.tools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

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
    public void refusesDevKeyWithWrongProjectBeforeLoadingCredentials() throws Exception {
        Path metadata = temp.newFile("metadata.json").toPath();
        Files.writeString(metadata, "{\"project_id\":\"another-project\"}");
        assertRefused(args(DEV), Map.of(KEY, metadata.toString()), "project_id must match --project");
        assertRefused(args(DEV), Map.of(KEY, "functions_key.json"), "separate development key file");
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
                new Loaded(snapshot, Map.of()), new PrintStream(output));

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
        JsonNode aggregateReport = mapper.readTree(aggregate);
        assertEquals(2, aggregateReport.path("seriesTotal").asInt());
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
    public void redactsAnInvalidSessionIdFromViolations() throws Exception {
        NewEventData event = new NewEventData();
        event.setStartDate(Timestamp.parseTimestamp("2027-01-11T08:00:00Z"));
        event.setEndDate(Timestamp.parseTimestamp("2027-01-11T09:00:00Z"));
        event.setRegistrationDeadline(event.getStartDate());
        String date = "2027-01-11";
        String invalidId = "private-guest@example.com";
        String otherInvalidId = "Private guest name";
        Instant start = Instant.parse("2027-01-11T08:00:00Z");
        String sharedDate = "2027-01-18";
        String sharedId = "private-shared@example.com";
        RecurrenceDate shared = RecurrenceDate.builder().status(RecurrenceDateStatus.CREATED).eventId(sharedId).build();
        RecurrenceSchedule schedule = RecurrenceSchedule.builder()
                .startTime("19:00").timeZone("Australia/Sydney").createDaysBefore(2)
                .dates(Map.of(date, RecurrenceDate.builder()
                        .status(RecurrenceDateStatus.CREATED).eventId(invalidId).build(), sharedDate, shared))
                .build();
        SeriesCopy copy = new SeriesCopy(StoragePath.ACTIVE_PUBLIC, RecurrenceTemplate.builder()
                .eventData(event).recurrenceData(RecurrenceData.builder().build()).build(), schedule);
        var other = new SeriesCopy(StoragePath.ACTIVE_PUBLIC, copy.template(),
                schedule.toBuilder().dates(Map.of(sharedDate, shared)).build());
        var snapshot = new RecurrenceSnapshot(Map.of("series", List.of(copy), "other-series", List.of(other)), Map.of(
                otherInvalidId, new LiveEvent(otherInvalidId, StoragePath.ACTIVE_PUBLIC, start, "series", date),
                "event", new LiveEvent("event", StoragePath.ACTIVE_PUBLIC, start, "series", date),
                sharedId, new LiveEvent(sharedId, StoragePath.ACTIVE_PUBLIC, Instant.parse("2027-01-18T08:00:00Z"),
                        "other-series", sharedDate)),
                Set.of(), Set.of(sharedId), List.of());
        Path dir = temp.newFolder().toPath();

        RecurringDryRun.writeReport("demo-report", dir, Instant.parse("2026-12-19T00:00:00Z"),
                new Loaded(snapshot, Map.of()), new PrintStream(new ByteArrayOutputStream()));

        String json = Files.readString(dir.resolve("series.json"));
        assertFalse(json.contains(invalidId));
        assertFalse(json.contains(otherInvalidId));
        assertFalse(json.contains(sharedId));
        JsonNode result = new ObjectMapper().readTree(json).path("series");
        assertEquals("ALREADY_CONVERTED", result.path("state").asText());
        List<String> details = result.path("violations").findValuesAsText("detail");
        assertTrue(details.contains("The event is missing from Events and DeletedEvents"));
        assertTrue(details.contains("2 live sessions"));
        assertTrue(details.contains("More than one series names the event"));
        assertTrue(details.contains("The event links back to another series"));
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
