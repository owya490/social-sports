package com.functions.events.tools;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.functions.events.models.EventTicketType;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.models.ReservedSlot;
import com.functions.events.services.EventTicketTypeService;
import com.functions.events.services.RecurrenceScheduleConversion.HoldReason;
import com.functions.events.tools.OldNewComparison.DateDiff;
import com.functions.events.tools.OldNewComparison.DiffType;
import com.functions.events.tools.RecurrenceSnapshotLoader.Loaded;
import com.functions.events.verification.RecurrenceInvariantCheck;
import com.functions.events.verification.RecurrenceInvariantCheck.Rule;
import com.functions.events.verification.RecurrenceInvariantCheck.SeriesResult;
import com.functions.events.verification.RecurrenceInvariantCheck.Violation;
import com.functions.events.verification.RecurrenceSnapshot.SeriesCopy;
import com.functions.events.verification.RecurrenceSnapshot.StoragePath;
import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.cloud.firestore.FirestoreOptions;

public final class RecurringDryRun {
    private static final String PROD_PROJECT = "socialsportsprod";
    private static final String DEV_PROJECT = "socialsports-44162";
    private static final String EMULATOR_HOST = "FIRESTORE_EMULATOR_HOST";
    private static final String KEY_FILE = "RECURRING_DRY_RUN_KEY_FILE";
    private static final String ACCESS_TOKEN = "RECURRING_DRY_RUN_ACCESS_TOKEN";
    private static final String EXPECTED_SA = "RECURRING_DRY_RUN_EXPECTED_SA";
    private static final String ADC_KEY_FILE = "GOOGLE_APPLICATION_CREDENTIALS";
    private static final ZoneId SYDNEY = ZoneId.of("Australia/Sydney");
    private static final Pattern DATE_KEY = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
    private static final Pattern REPORT_ID = Pattern.compile("[A-Za-z0-9_-]{1,128}");
    private static final Pattern LOOPBACK = Pattern.compile("(?:localhost|127\\.0\\.0\\.1):([0-9]{1,5})");
    private static final Pattern STATE_CODE = Pattern.compile(
            "(?:^|[\\s,])(NSW|ACT|VIC|TAS|SA|QLD|WA|NT)(?:\\s+\\d{4})?(?:\\s*,\\s*Australia)?\\s*$");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .enable(SerializationFeature.INDENT_OUTPUT)
            .build();

    private enum State {
        CONVERTED_IN_MEMORY, ALREADY_CONVERTED, HELD, NOT_CONVERTED, UNREADABLE, MISSING
    }

    private enum ReservedSlotProblem {
        NO_TICKET_TYPE, AMBIGUOUS_TICKET_TYPE, NO_VACANCY, INVALID_TICKET_TYPE_ID, INVALID_CAPACITY, EXCEEDS_VACANCY
    }

    private record Options(String project, Path out, Instant now, LocalDate cutoverDate) {
    }

    private record SeriesReport(List<String> paths, State state, HoldReason holdReason, String holdDetail,
            RecurrenceData.Frequency frequency, Boolean recurrenceEnabled, Integer createDaysBefore,
            String startTime, String timeZone, Map<String, Integer> dateCounts, List<DiffReport> diffs,
            List<Violation> violations, List<MovedReport> movedSessions, ReservedSlotProblem reservedSlotProblem,
            List<String> opensAtFirstRun) {
    }

    private record DiffReport(String date, String oldStart, String newStart, List<DiffType> types,
            boolean within90Days) {
    }

    private record MovedReport(String date, String eventId, String start) {
    }

    private RecurringDryRun() {
    }

    public static void main(String[] args) {
        // The SDK logs unrecognized document fields with their raw names.
        Logger.getLogger("com.google.cloud.firestore.CustomClassMapper").setLevel(Level.OFF);
        System.exit(run(args, System.getenv(), System.out, System.err));
    }

    static int run(String[] args, Map<String, String> env, PrintStream out, PrintStream err) {
        return run(args, env, out, err, new ProdReadOnlyGuard(),
                options -> new ReadOnlyFirestore(options.getService()));
    }

    static int run(String[] args, Map<String, String> env, PrintStream out, PrintStream err,
            ProdReadOnlyGuard prodGuard, Function<FirestoreOptions, ReadOnlyFirestore> connect) {
        Options options;
        FirestoreOptions firestoreOptions;
        try {
            options = parse(args);
            firestoreOptions = firestoreOptions(options.project(), env, prodGuard);
        } catch (IllegalArgumentException | IllegalStateException e) {
            err.println(e.getMessage());
            err.println("Usage: ./recurringDryRun.sh --project <id> --out <dir> [--now <ISO instant>]"
                    + " [--cutover-date YYYY-MM-DD]");
            err.println("For production, set " + ACCESS_TOKEN + " and " + EXPECTED_SA + ".");
            return 2;
        }

        try (ReadOnlyFirestore firestore = connect.apply(firestoreOptions)) {
            writeReport(options.project(), options.out(), options.now(), options.cutoverDate(),
                    RecurrenceSnapshotLoader.load(firestore), out);
            return 0;
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            err.println("Dry run failed while reading Firestore or writing the reports (" + e.getClass().getSimpleName()
                    + ").");
            return 1;
        }
    }

    private static Options parse(String[] args) {
        Map<String, String> values = new HashMap<>();
        for (int i = 0; i < args.length; i += 2) {
            String flag = args[i];
            if (!Set.of("--project", "--out", "--now", "--cutover-date").contains(flag) || i + 1 >= args.length
                    || args[i + 1].isBlank() || args[i + 1].startsWith("--")
                    || values.putIfAbsent(flag, args[i + 1]) != null) {
                throw new IllegalArgumentException("Unknown option, repeated option, or missing value.");
            }
        }
        if (!values.containsKey("--project") || !values.containsKey("--out")) {
            throw new IllegalArgumentException("--project and --out are required.");
        }
        Instant now;
        Path out;
        try {
            now = values.containsKey("--now") ? Instant.parse(values.get("--now")) : Instant.now();
            out = Path.of(values.get("--out"));
        } catch (DateTimeException | IllegalArgumentException e) {
            throw new IllegalArgumentException("Use an ISO instant for --now and a valid path for --out.");
        }
        String cutover = values.get("--cutover-date");
        if (cutover != null && !DATE_KEY.matcher(cutover).matches()) {
            throw new IllegalArgumentException("Use a valid YYYY-MM-DD date for --cutover-date.");
        }
        LocalDate cutoverDate;
        try {
            cutoverDate = cutover == null ? now.atZone(SYDNEY).toLocalDate() : LocalDate.parse(cutover);
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("Use a valid YYYY-MM-DD date for --cutover-date.");
        }
        return new Options(values.get("--project"), out, now, cutoverDate);
    }

    static boolean isLocalEmulator(String host) {
        if (host == null) {
            return false;
        }
        Matcher match = LOOPBACK.matcher(host);
        return match.matches() && Integer.parseInt(match.group(1)) > 0 && Integer.parseInt(match.group(1)) <= 65535;
    }

    private static FirestoreOptions firestoreOptions(String project, Map<String, String> env,
            ProdReadOnlyGuard prodGuard) {
        if (env.containsKey(ADC_KEY_FILE)) {
            throw new IllegalStateException("Unset GOOGLE_APPLICATION_CREDENTIALS for the dry run.");
        }
        if (!project.matches("[a-z0-9][a-z0-9-]*")) {
            throw new IllegalArgumentException("Use a valid project ID.");
        }
        boolean prod = PROD_PROJECT.equals(project);
        boolean dev = DEV_PROJECT.equals(project);
        String token = env.get(ACCESS_TOKEN);
        if (env.containsKey(EMULATOR_HOST)) {
            if (prod || dev) {
                throw new IllegalStateException("Unset FIRESTORE_EMULATOR_HOST for the deployed project.");
            }
            String host = env.get(EMULATOR_HOST);
            if (!isLocalEmulator(host)) {
                throw new IllegalStateException("FIRESTORE_EMULATOR_HOST must use localhost or 127.0.0.1 and a valid port.");
            }
            // The emulator accepts the "owner" token that EmulatorCredentials sends; it needs it to list collections.
            return FirestoreOptions.newBuilder().setProjectId(project).setHost(host).setEmulatorHost(host)
                    .setCredentials(new FirestoreOptions.EmulatorCredentials()).build();
        }
        if (!prod && !dev) {
            throw new IllegalStateException("Project is not allowed without a local Firestore emulator.");
        }
        if (prod) {
            if (env.containsKey(KEY_FILE)) {
                throw new IllegalStateException("Unset RECURRING_DRY_RUN_KEY_FILE for production.");
            }
            prodGuard.check(token, env.get(EXPECTED_SA));
        }
        GoogleCredentials credentials;
        if (env.containsKey(KEY_FILE)) {
            credentials = loadDevKey(project, env.get(KEY_FILE));
        } else if (token != null && !token.isBlank()) {
            credentials = GoogleCredentials.create(new AccessToken(token, null));
        } else {
            throw new IllegalStateException("Set RECURRING_DRY_RUN_KEY_FILE or RECURRING_DRY_RUN_ACCESS_TOKEN for dev.");
        }
        return FirestoreOptions.newBuilder().setProjectId(project).setQuotaProjectId(project)
                .setCredentials(credentials).build();
    }

    private static GoogleCredentials loadDevKey(String project, String keyFile) {
        try {
            Path supplied = Path.of(keyFile);
            if (supplied.endsWith("functions_key.json")) {
                throw new IllegalStateException("Use a separate development key file.");
            }
            Path path = supplied.toRealPath();
            if (path.endsWith("functions_key.json")) {
                throw new IllegalStateException("Use a separate development key file.");
            }
            byte[] data = Files.readAllBytes(path);
            JsonNode key = JSON.readTree(data);
            if (key == null || !project.equals(key.path("project_id").asText())) {
                throw new IllegalStateException("Development key project_id must match --project.");
            }
            if (!"service_account".equals(key.path("type").asText())) {
                throw new IllegalStateException("Development key type must be service_account.");
            }
            return GoogleCredentials.fromStream(new ByteArrayInputStream(data));
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalStateException("Cannot read development credentials from RECURRING_DRY_RUN_KEY_FILE.");
        }
    }

    static void writeReport(String project, Path out, Instant now, LocalDate cutoverDate, Loaded loaded,
            PrintStream stdout) throws IOException {
        var snapshot = loaded.snapshot();
        var converted = RecurrenceInvariantCheck.convertedAsTheCronWould(snapshot, now, cutoverDate);
        var invariant = RecurrenceInvariantCheck.check(converted, RecurrenceInvariantCheck.Context.anyTime(now, cutoverDate));
        Instant cutoverStart = cutoverDate.atStartOfDay(SYDNEY).toInstant();
        Instant firstRunAt = now.isBefore(cutoverStart) ? cutoverStart : now;
        Map<String, Set<String>> unreadablePaths = new TreeMap<>();
        List<Map<String, String>> unreadable = new ArrayList<>();
        new TreeMap<>(loaded.unreadable()).forEach((path, error) -> {
            int separator = path.lastIndexOf('/');
            String id = path.substring(separator + 1);
            String storagePath = path.substring(0, separator);
            unreadablePaths.computeIfAbsent(id, ignored -> new TreeSet<>()).add(storagePath);
            unreadable.add(Map.of("path", storagePath + "/" + safeId(id), "error", error));
        });

        Map<String, Integer> paths = counts(StoragePath.values());
        Map<String, Integer> states = counts(State.values());
        Map<String, Integer> holds = counts(HoldReason.values());
        Map<String, Integer> diffTypes = counts(DiffType.values());
        Map<String, Integer> diffTypesWithin90Days = counts(DiffType.values());
        Map<String, Integer> problems = counts(ReservedSlotProblem.values());
        Map<String, Integer> violations = counts(Rule.values());
        invariant.violationCounts().forEach((rule, count) -> violations.put(rule.name(), count));
        List<Map<String, String>> invalidDataHolds = new ArrayList<>();
        int duplicateSeries = 0;
        int timeChanges = 0;
        int movedSessions = 0;
        int opensAtFirstRun = 0;

        Map<String, SeriesReport> series = new TreeMap<>();
        Set<String> ids = new TreeSet<>(snapshot.series().keySet());
        ids.addAll(unreadablePaths.keySet());
        ids.addAll(invariant.series().keySet());
        for (String id : ids) {
            SeriesResult result = invariant.series().get(id);
            List<SeriesCopy> copies = snapshot.series().getOrDefault(id, List.of());
            Set<String> seriesPaths = new TreeSet<>(unreadablePaths.getOrDefault(id, Set.of()));
            copies.forEach(copy -> seriesPaths.add(copy.path().name()));
            seriesPaths.forEach(path -> paths.merge(path, 1, Integer::sum));
            if (seriesPaths.size() > 1) {
                duplicateSeries++;
            }
            SeriesCopy original = copies.stream().filter(copy -> copy.schedule() != null).findFirst()
                    .orElse(copies.isEmpty() ? null : copies.get(0));
            RecurrenceTemplate template = original == null ? null : original.template();
            RecurrenceData recurrence = template == null ? null : template.getRecurrenceData();
            RecurrenceSchedule schedule = original == null ? null : original.schedule();
            boolean alreadyConverted = schedule != null;
            if (original != null && !alreadyConverted) {
                schedule = converted.series().get(id).get(0).schedule();
            }
            State state = unreadablePaths.containsKey(id) ? State.UNREADABLE : switch (result.state()) {
                case CONVERTED -> alreadyConverted ? State.ALREADY_CONVERTED : State.CONVERTED_IN_MEMORY;
                case HELD -> State.HELD;
                case NOT_CONVERTED -> State.NOT_CONVERTED;
                case MISSING -> State.MISSING;
            };
            String reportId = state == State.MISSING ? hashedId(id) : safeId(id);
            states.merge(state.name(), 1, Integer::sum);

            HoldReason reason = state == State.HELD ? result.holdReason() : null;
            String detail = reason == null ? null : safeHoldDetail(reason, result.holdDetail(), template);
            if (reason != null) {
                holds.merge(reason.name(), 1, Integer::sum);
                if (reason == HoldReason.INVALID_DATA) {
                    invalidDataHolds.add(Map.of("seriesId", reportId, "detail", detail));
                }
            }

            Map<String, Integer> dateCounts = counts(RecurrenceDateStatus.values());
            if (schedule != null && schedule.getDates() != null) {
                schedule.getDates().values().forEach(date -> {
                    if (date != null && date.getStatus() != null) {
                        dateCounts.merge(date.getStatus().name(), 1, Integer::sum);
                    }
                });
            }

            List<ReservedSlot> slots = schedule != null ? schedule.getReservedSlots()
                    : recurrence == null ? null : recurrence.getReservedSlots();
            ReservedSlotProblem problem = reservedSlotProblem(template, slots);
            if (problem != null) {
                problems.merge(problem.name(), 1, Integer::sum);
            }

            List<DiffReport> diffs = new ArrayList<>();
            List<String> opens = new ArrayList<>();
            List<MovedReport> moved = new ArrayList<>();
            boolean timeChange = false;
            List<Violation> seriesViolations = result == null ? List.of() : result.violations();
            if (state == State.CONVERTED_IN_MEMORY
                    && seriesViolations.stream().noneMatch(violation -> violation.rule() == Rule.SCHEDULE_VALID)) {
                boolean active = original.path() == StoragePath.ACTIVE_PUBLIC || original.path() == StoragePath.ACTIVE_PRIVATE;
                var comparison = OldNewComparison.compare(template, schedule, snapshot.liveEvents(), firstRunAt, active,
                        problem != null);
                for (DateDiff diff : comparison.diffs()) {
                    for (DiffType type : diff.types()) {
                        diffTypes.merge(type.name(), 1, Integer::sum);
                        if (diff.within90Days()) {
                            diffTypesWithin90Days.merge(type.name(), 1, Integer::sum);
                        }
                    }
                    timeChange |= diff.within90Days()
                            && (diff.types().contains(DiffType.DATE_CHANGE)
                                    || diff.types().contains(DiffType.DST_TIME_CHANGE));
                    String date = safeDate(diff.date());
                    if (date != null && diff.types().contains(DiffType.OPENS_AT_FIRST_RUN)) {
                        opens.add(date);
                    }
                    if (diff.types().stream().anyMatch(type -> type != DiffType.SAME && type != DiffType.GENERATION_OFF)) {
                        diffs.add(new DiffReport(date, text(diff.oldStart()), text(diff.newStart()),
                                diff.types().stream().sorted().toList(), diff.within90Days()));
                    }
                }
                comparison.movedSessions().forEach(session ->
                        moved.add(new MovedReport(safeDate(session.date()), safeId(session.eventId()), text(session.start()))));
            }
            if (timeChange) {
                timeChanges++;
            }
            movedSessions += moved.size();
            opensAtFirstRun += opens.size();
            SeriesReport report = new SeriesReport(List.copyOf(seriesPaths), state, reason, detail,
                    recurrence == null ? null : recurrence.getFrequency(),
                    recurrence == null ? null : recurrence.getRecurrenceEnabled(),
                    schedule != null ? schedule.getCreateDaysBefore() : recurrence == null ? null : recurrence.getCreateDaysBefore(),
                    schedule == null ? null : safeTime(schedule.getStartTime()),
                    schedule == null ? null : safeZone(schedule.getTimeZone()),
                    dateCounts, diffs, seriesViolations.stream().map(RecurringDryRun::safeViolation).toList(),
                    moved, problem, opens);
            if (series.putIfAbsent(reportId, report) != null) {
                throw new IOException("Two series have the same report ID.");
            }
        }

        boolean clean = invariant.isClean() && unreadable.isEmpty();
        Map<String, Object> aggregate = Map.ofEntries(
                Map.entry("project", project), Map.entry("generatedAt", Instant.now().toString()),
                Map.entry("now", now.toString()), Map.entry("cutoverDate", cutoverDate.toString()),
                Map.entry("firstRunAt", firstRunAt.toString()),
                Map.entry("seriesTotal", series.size()),
                Map.entry("seriesPerPath", paths), Map.entry("seriesWithMoreThanOneCopy", duplicateSeries),
                Map.entry("states", states), Map.entry("holdReasons", holds),
                Map.entry("invalidDataHolds", invalidDataHolds),
                Map.entry("unreadableSeries", Map.of("count", unreadable.size(), "series", unreadable)),
                Map.entry("diffTypes", diffTypes), Map.entry("diffTypesWithin90Days", diffTypesWithin90Days),
                Map.entry("seriesWithTimeChangeWithin90Days", timeChanges), Map.entry("violations", violations),
                Map.entry("clean", clean), Map.entry("movedSessions", movedSessions),
                Map.entry("reservedSlotProblems", problems), Map.entry("opensAtFirstRun", opensAtFirstRun));
        Files.createDirectories(out);
        Path aggregateFile = out.resolve("aggregate.json");
        Path seriesFile = out.resolve("series.json");
        JSON.writeValue(aggregateFile.toFile(), aggregate);
        JSON.writeValue(seriesFile.toFile(), series);
        stdout.println(aggregateFile);
        stdout.println(seriesFile);
        stdout.printf("Series: %d, converted: %d, held: %d, unreadable: %d, violations: %d%n",
                series.size(), states.get(State.CONVERTED_IN_MEMORY.name()), states.get(State.HELD.name()),
                states.get(State.UNREADABLE.name()), violations.values().stream().mapToInt(Integer::intValue).sum());
    }

    private static ReservedSlotProblem reservedSlotProblem(RecurrenceTemplate template, List<ReservedSlot> slots) {
        if (slots == null || slots.isEmpty()) {
            return null;
        }
        long total = slots.stream()
                .filter(slot -> slot != null && slot.getSlots() != null && slot.getSlots() > 0)
                .filter(slot -> slot.getEmail() != null && !slot.getEmail().trim().isEmpty())
                .filter(slot -> slot.getName() != null && !slot.getName().trim().isEmpty())
                .mapToLong(ReservedSlot::getSlots)
                .sum();
        if (total == 0) {
            return null;
        }
        Map<String, EventTicketType> ticketTypes = template.getEventData() == null
                ? null : template.getEventData().getEventTicketTypes();
        if (ticketTypes == null || ticketTypes.isEmpty()) {
            return ReservedSlotProblem.NO_TICKET_TYPE;
        }
        EventTicketType ticket;
        if (ticketTypes.size() == 1) {
            ticket = ticketTypes.values().iterator().next();
        } else {
            List<EventTicketType> general = ticketTypes.values().stream()
                    .filter(type -> type != null && EventTicketTypeService.isGeneralAdmissionName(type.getName()))
                    .toList();
            if (general.size() != 1) {
                return ReservedSlotProblem.AMBIGUOUS_TICKET_TYPE;
            }
            ticket = general.get(0);
        }
        if (ticket == null || ticket.getVacancy() == null) {
            return ReservedSlotProblem.NO_VACANCY;
        }
        String id = ticket.getId();
        if (id == null || id.isBlank() || ticketTypes.get(id) != ticket
                || id.chars().anyMatch(character -> ".~*/[]".indexOf(character) >= 0)) {
            return ReservedSlotProblem.INVALID_TICKET_TYPE_ID;
        }
        if (ticket.getCapacity() == null || ticket.getVacancy() > ticket.getCapacity()) {
            return ReservedSlotProblem.INVALID_CAPACITY;
        }
        return total > ticket.getVacancy() ? ReservedSlotProblem.EXCEEDS_VACANCY : null;
    }

    private static String safeHoldDetail(HoldReason reason, String detail, RecurrenceTemplate template) {
        return switch (reason) {
            case NO_DAYLIGHT_SAVING -> {
                String location = template.getEventData().getLocation();
                Matcher match = STATE_CODE.matcher(location == null ? "" : location);
                yield match.find() ? match.group(1) : "unknown";
            }
            case INVALID_DATA -> {
                if (detail.startsWith("pastRecurrences key:")) {
                    yield "pastRecurrences contains an invalid timestamp key";
                }
                yield detail.startsWith("event ") ? "pastRecurrences contains more than one key for an event" : detail;
            }
            case MISSING_SESSION -> "A pastRecurrences entry points to an event that could not be found.";
            case TWO_SESSIONS_ON_ONE_DATE -> detail.substring(0, detail.indexOf(':'));
            default -> detail;
        };
    }

    private static Violation safeViolation(Violation violation) {
        String detail = violation.reportDetail() != null ? violation.reportDetail() : switch (violation.rule()) {
            case SCHEDULE_VALID -> "The series schedule is invalid";
            case ONE_LIVE_SESSION_PER_DATE -> "More than one live session is on the same date";
            case CREATED_DATE_HAS_SESSION -> "A session and its date entry do not match";
            case NO_DUE_DATE_LEFT -> "A due date has no session after the cron run";
            case SESSION_STARTS_AT_DATE_AND_TIME -> "A session start does not match the schedule at creation";
            case OLD_FIELDS_MATCH -> "The old fields do not match the date map";
            case CUSTOM_LINK_TARGET -> "A custom link points to a missing series or the wrong session";
            case ONE_PATH_OR_HELD -> "The series storage paths do not match its state";
        };
        return new Violation(violation.rule(), safeDate(violation.date()), detail);
    }

    private static String safeDate(String date) {
        if (date == null || !DATE_KEY.matcher(date).matches()) {
            return null;
        }
        try {
            return LocalDate.parse(date).toString();
        } catch (DateTimeException e) {
            return null;
        }
    }

    private static String safeId(String id) {
        return REPORT_ID.matcher(id).matches() ? id : hashedId(id);
    }

    private static String hashedId(String id) {
        return "id-" + RecurrenceSnapshotLoader.hashId(id);
    }

    private static String safeTime(String time) {
        try {
            return time == null ? null : LocalTime.parse(time).toString();
        } catch (DateTimeException e) {
            return null;
        }
    }

    private static String safeZone(String zone) {
        try {
            return zone == null ? null : ZoneId.of(zone).getId();
        } catch (DateTimeException e) {
            return null;
        }
    }

    private static String text(Instant instant) {
        return instant == null ? null : instant.toString();
    }

    private static Map<String, Integer> counts(Enum<?>[] values) {
        Map<String, Integer> counts = new TreeMap<>();
        for (Enum<?> value : values) {
            counts.put(value.name(), 0);
        }
        return counts;
    }
}
