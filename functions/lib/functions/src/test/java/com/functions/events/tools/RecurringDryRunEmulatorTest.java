package com.functions.events.tools;

import static com.functions.events.verification.RecurrenceSnapshot.StoragePath.ACTIVE_PRIVATE;
import static com.functions.events.verification.RecurrenceSnapshot.StoragePath.ACTIVE_PUBLIC;
import static com.functions.events.verification.RecurrenceSnapshot.StoragePath.INACTIVE_PRIVATE;
import static com.functions.events.verification.RecurrenceSnapshot.StoragePath.INACTIVE_PUBLIC;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.functions.events.verification.RecurrenceSnapshot.StoragePath;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreOptions;
import com.google.cloud.firestore.WriteBatch;

public class RecurringDryRunEmulatorTest {
    private static final String NOW = "2026-12-19T00:00:00Z";
    private static final String EMULATOR_HOST = "FIRESTORE_EMULATOR_HOST";
    private static final String LOCATION = "Synthetic emulator court, Sydney NSW 2000, Australia";
    private static final String TITLE = "Synthetic emulator event title";
    private static final String GUEST_NAME = "Synthetic emulator guest name";
    private static final String GUEST_EMAIL = "emulator-guest@example.com";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void reportsLegacyScenariosWithoutChangingFirestore() throws Exception {
        String host = System.getenv(EMULATOR_HOST);
        assumeTrue("Requires a localhost Firestore emulator", RecurringDryRun.isLocalEmulator(host));
        String project = "demo-dryrun-" + UUID.randomUUID().toString().substring(0, 8);
        Path out = temp.newFolder().toPath();

        FirestoreOptions options = FirestoreOptions.newBuilder().setProjectId(project).setHost(host).setEmulatorHost(host)
                .setCredentials(new FirestoreOptions.EmulatorCredentials()).build();
        try (Firestore db = options.getService()) {
            seedLegacyScenarios(db);
            Map<String, StoredDocument> before = snapshot(db);
            assertEquals(13, before.size());

            ByteArrayOutputStream errors = new ByteArrayOutputStream();
            try (PrintStream stdout = new PrintStream(new ByteArrayOutputStream(), false, UTF_8);
                    PrintStream stderr = new PrintStream(errors, false, UTF_8)) {
                int exit = RecurringDryRun.run(new String[] {"--project", project, "--out", out.toString(), "--now", NOW},
                        Map.of(EMULATOR_HOST, host), stdout, stderr);
                assertEquals(errors.toString(UTF_8), 0, exit);
            }

            assertEquals("The dry run changed Firestore documents", before, snapshot(db));
        }

        JsonNode aggregate = JSON.readTree(out.resolve("aggregate.json").toFile());
        assertEquals(project, aggregate.path("project").asText());
        assertEquals(NOW, aggregate.path("now").asText());
        assertEquals(7, aggregate.path("seriesTotal").asInt(-1));
        assertEquals(7, aggregate.at("/states/CONVERTED_IN_MEMORY").asInt(-1));
        assertEquals(JSON.valueToTree(Map.of(
                ACTIVE_PUBLIC.name(), 6, ACTIVE_PRIVATE.name(), 1,
                INACTIVE_PUBLIC.name(), 0, INACTIVE_PRIVATE.name(), 0)),
                aggregate.path("seriesPerPath"));
        assertEquals(0, aggregate.at("/unreadableSeries/count").asInt(-1));
        assertTrue(aggregate.path("violations").toString(), aggregate.path("clean").asBoolean());
        assertEquals(1, aggregate.path("movedSessions").asInt(-1));
        assertEquals(0, aggregate.path("opensAtFirstRun").asInt(-1));
        assertEquals(1, aggregate.at("/diffTypes/RESERVATION_HOLD").asInt(-1));
        assertEquals(6, aggregate.at("/diffTypes/DST_TIME_CHANGE").asInt(-1));
        assertEquals(3, aggregate.at("/diffTypes/MONTHLY_29_31").asInt(-1));
        assertEquals(2, aggregate.at("/diffTypes/GENERATION_OFF").asInt(-1));
        assertEquals(1, aggregate.at("/diffTypes/DATE_CHANGE").asInt(-1));
        assertEquals(0, aggregate.at("/diffTypesWithin90Days/DST_TIME_CHANGE").asInt(-1));
        assertEquals(0, aggregate.at("/diffTypesWithin90Days/DATE_CHANGE").asInt(-1));
        assertEquals(0, aggregate.path("seriesWithTimeChangeWithin90Days").asInt(-1));

        JsonNode series = JSON.readTree(out.resolve("series.json").toFile());
        assertEquals(7, series.size());
        assertEquals(2, series.at("/S01/diffs").size());
        assertEquals(ACTIVE_PRIVATE.name(), series.at("/S04/paths/0").asText());
        assertEquals("NO_TICKET_TYPE", series.at("/S04/reservedSlotProblem").asText());
        assertTrue(series.at("/S04/opensAtFirstRun").isEmpty());
        assertEquals("RESERVATION_HOLD", series.at("/S04/diffs/0/types/0").asText());
        assertEquals("2026-12-22", series.at("/S06/movedSessions/0/date").asText());
        assertEquals("2026-12-23T08:00:00Z", series.at("/S06/movedSessions/0/start").asText());
        assertEquals(1, series.at("/S07/dateCounts/CANCELLED").asInt(-1));
        assertFalse(series.at("/S08/recurrenceEnabled").asBoolean(true));
        assertEquals(1, series.at("/S08/dateCounts/CREATED").asInt(-1));
        assertEquals(2, series.at("/S08/dateCounts/SCHEDULED").asInt(-1));
        assertEquals("2027-10-04T12:30:00Z", series.at("/S10/diffs/0/newStart").asText());
        for (String file : List.of("aggregate.json", "series.json")) {
            String report = Files.readString(out.resolve(file));
            for (String privateValue : List.of(LOCATION, TITLE, GUEST_NAME, GUEST_EMAIL, "moved-session")) {
                assertFalse(file + " contains fixture data", report.contains(privateValue));
            }
        }
    }

    private static void seedLegacyScenarios(Firestore db) throws Exception {
        WriteBatch batch = db.batch();
        seedSeries(db, batch, ACTIVE_PUBLIC, "S01", "WEEKLY", true, Map.of(),
                "2027-03-29T08:00:00Z", "2027-04-05T08:00:00Z", "2027-04-12T08:00:00Z");
        seedSeries(db, batch, ACTIVE_PUBLIC, "S03", "MONTHLY", true, Map.of(),
                "2027-01-30T23:00:00Z", "2027-02-28T23:00:00Z", "2027-03-30T23:00:00Z",
                "2027-04-30T23:00:00Z", "2027-05-30T23:00:00Z", "2027-06-30T23:00:00Z", "2027-07-30T23:00:00Z");
        seedSeries(db, batch, ACTIVE_PRIVATE, "S04", "WEEKLY", true, Map.of(),
                "2026-12-21T08:00:00Z", "2026-12-28T08:00:00Z");
        seedSeries(db, batch, ACTIVE_PUBLIC, "S06", "WEEKLY", true, Map.of("2026-12-22 19:00:00 GMT+11", "moved"),
                "2026-12-22T08:00:00Z", "2026-12-29T08:00:00Z");
        seedSeries(db, batch, ACTIVE_PUBLIC, "S07", "WEEKLY", true, Map.of("2026-12-22 19:00:00 GMT+11", "deleted"),
                "2026-12-22T08:00:00Z", "2026-12-29T08:00:00Z");
        seedSeries(db, batch, ACTIVE_PUBLIC, "S08", "WEEKLY", false, Map.of("2026-12-23 19:00:00 GMT+11", "orphan"),
                "2026-12-16T08:00:00Z", "2026-12-30T08:00:00Z");
        seedSeries(db, batch, ACTIVE_PUBLIC, "S10", "WEEKLY", true, Map.of(),
                "2027-09-27T13:30:00Z", "2027-10-04T13:30:00Z");

        batch.set(db.document("Events/Active/Public/moved"), Map.of(
                "startDate", Timestamp.parseTimestamp("2026-12-23T08:00:00Z"),
                "recurrenceTemplateId", "S06", "recurrenceDate", "2026-12-22"));
        batch.set(db.document("Events/Active/Public/orphan"),
                Map.of("startDate", Timestamp.parseTimestamp("2026-12-23T08:00:00Z")));
        batch.set(db.document("DeletedEvents/deleted"),
                Map.of("startDate", Timestamp.parseTimestamp("2026-12-22T08:00:00Z")));
        batch.set(db.document("EventsMetadata/moved"), Map.of("eventId", "moved"));
        batch.set(db.document("EventsMetadata/orphan"), Map.of("eventId", "orphan"));
        batch.set(db.document("CustomLinks/Events/fixture-organiser/moved-session"),
                Map.of("type", "recurring", "referenceId", "S06", "eventReference", "moved"));
        batch.commit().get(20, SECONDS);
    }

    private static void seedSeries(Firestore db, WriteBatch batch, StoragePath path, String id, String frequency,
            boolean enabled, Map<String, String> past, String... starts) {
        List<Timestamp> allRecurrences = Arrays.stream(starts).map(Timestamp::parseTimestamp).toList();
        Timestamp start = allRecurrences.get(0);
        String collection = path == ACTIVE_PRIVATE ? "RecurringEvents/Active/Private" : "RecurringEvents/Active/Public";
        batch.set(db.document(collection + "/" + id), Map.of(
                "eventData", Map.of("location", LOCATION, "name", TITLE, "organiserId", "fixture-organiser", "startDate", start,
                        "endDate", Timestamp.ofTimeSecondsAndNanos(start.getSeconds() + 3600, 0),
                        "isPrivate", path == ACTIVE_PRIVATE, "registrationDeadline", start),
                "recurrenceData", Map.of("frequency", frequency, "recurrenceAmount", starts.length - 1,
                        "recurrenceEnabled", enabled, "createDaysBefore", 2,
                        "pastRecurrences", past, "allRecurrences", allRecurrences,
                        "reservedSlots", List.of(Map.of("name", GUEST_NAME, "email", GUEST_EMAIL, "slots", 2)))));
    }

    private record StoredDocument(Map<String, Object> data, Timestamp created, Timestamp updated) {
    }

    private static Map<String, StoredDocument> snapshot(Firestore db) throws Exception {
        Map<String, StoredDocument> documents = new TreeMap<>();
        readCollections(db.listCollections(), documents);
        return documents;
    }

    private static void readCollections(Iterable<CollectionReference> collections, Map<String, StoredDocument> documents)
            throws Exception {
        for (CollectionReference collection : collections) {
            for (DocumentReference ref : collection.listDocuments()) {
                DocumentSnapshot doc = ref.get().get(20, SECONDS);
                if (doc.exists()) {
                    documents.put(ref.getPath(), new StoredDocument(doc.getData(), doc.getCreateTime(), doc.getUpdateTime()));
                }
                // A missing parent can still have subcollections, as in Events/Active/Public.
                readCollections(ref.listCollections(), documents);
            }
        }
    }
}
