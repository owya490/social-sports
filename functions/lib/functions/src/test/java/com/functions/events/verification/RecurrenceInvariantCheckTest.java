package com.functions.events.verification;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import org.junit.Test;

import com.functions.events.models.NewEventData;
import com.functions.events.models.RecurrenceData;
import com.functions.events.models.RecurrenceDate;
import com.functions.events.models.RecurrenceDateStatus;
import com.functions.events.models.RecurrenceSchedule;
import com.functions.events.models.RecurrenceTemplate;
import com.functions.events.services.OldFieldProjection;
import com.functions.events.services.RecurrenceScheduleConversion.HoldReason;
import com.functions.events.verification.RecurrenceInvariantCheck.Context;
import com.functions.events.verification.RecurrenceInvariantCheck.Report;
import com.functions.events.verification.RecurrenceInvariantCheck.Rule;
import com.functions.events.verification.RecurrenceInvariantCheck.SeriesResult;
import com.functions.events.verification.RecurrenceInvariantCheck.SeriesState;
import com.functions.events.verification.RecurrenceInvariantCheck.Violation;
import com.functions.events.verification.RecurrenceSnapshot.CreationRecord;
import com.functions.events.verification.RecurrenceSnapshot.CustomLink;
import com.functions.events.verification.RecurrenceSnapshot.LiveEvent;
import com.functions.events.verification.RecurrenceSnapshot.SeriesCopy;
import com.functions.events.verification.RecurrenceSnapshot.StoragePath;
import com.google.cloud.Timestamp;

public class RecurrenceInvariantCheckTest {
    private static final String SERIES = "series-1";
    private static final String SYDNEY_LOCATION = "Olympic Park, Sydney Olympic Park NSW 2127, Australia";
    // Sat 19 Dec 2026, 00:05 Sydney time: just after the cron run.
    private static final Instant NOW = Instant.parse("2026-12-18T13:05:00Z");
    private static final LocalDate CUTOVER_DATE = NOW.atZone(RecurrenceInvariantCheck.SYDNEY).toLocalDate();

    @Test
    public void reportsNoViolationForAConvertedSeriesWhoseSessionsAndOldFieldsMatch() {
        Fixture fixture = new Fixture()
                .created("2026-12-21", "event-1")
                .scheduled("2026-12-28", "2027-01-04", "2027-04-12")
                .cancelled("2026-12-14", null)
                .live("event-1", "2026-12-21T08:00:00Z")
                .link("link-1", "event-1");

        RecurrenceSnapshot snapshot = fixture.snapshot();
        Report report = RecurrenceInvariantCheck.check(snapshot, Context.afterCronRun(NOW, CUTOVER_DATE, List.of()));

        assertEquals(List.of(), violations(report));
        assertEquals(SeriesState.CONVERTED, report.series().get(SERIES).state());
        assertTrue(report.isClean());
        RecurrenceData stored = snapshot.series().get(SERIES).get(0).template().getRecurrenceData();
        assertTrue(stored.getAllRecurrences().contains(Timestamp.parseTimestamp("2027-04-12T09:00:00Z")));
        assertEquals(Map.of("2026-12-21 19:00:00 GMT+11", "event-1"), stored.getPastRecurrences());
    }

    @Test
    public void reportsTwoLiveSessionsOnOneDate() {
        Fixture fixture = new Fixture()
                .created("2026-12-21", "event-1")
                .live("event-1", "2026-12-21T08:00:00Z")
                .backlinked("event-2", "2026-12-21T08:00:00Z", "2026-12-21");

        List<Violation> violations = violations(check(fixture));

        assertTrue(violations.contains(new Violation(Rule.ONE_LIVE_SESSION_PER_DATE, "2026-12-21",
                "2 live sessions: event-1, event-2")));
    }

    @Test
    public void reportsSessionThatOnlyTheOldFieldsKnow() {
        // After a rollback, the old cron creates a session and records it in pastRecurrences only.
        Fixture fixture = new Fixture()
                .created("2026-12-21", "event-1")
                .live("event-1", "2026-12-21T08:00:00Z")
                .live("event-2", "2026-12-21T08:00:00Z");
        fixture.extraPastRecurrences.put("2026-12-21 18:00:00 GMT+11", "event-2");

        List<Violation> violations = violations(check(fixture));

        assertTrue(violations.contains(new Violation(Rule.ONE_LIVE_SESSION_PER_DATE, "2026-12-21",
                "2 live sessions: event-1, event-2")));
    }

    @Test
    public void ignoresImpossibleDateWhenGroupingLiveSessionsFromOldFields() {
        Fixture fixture = new Fixture()
                .created("2027-02-28", "event-1")
                .live("event-1", "2027-02-28T08:00:00Z")
                .live("event-2", "2027-02-28T08:00:00Z");
        fixture.extraPastRecurrences.put("2027-02-29 19:00:00 GMT+11", "event-2");

        assertEquals(List.of(new Violation(Rule.OLD_FIELDS_MATCH, null,
                "pastRecurrences[2027-02-29 19:00:00 GMT+11] is event-2, expected absent",
                "Legacy pastRecurrences differs from the date map")),
                violations(check(fixture)));
    }

    @Test
    public void reportsCreatedDateWhoseSessionIsDeletedOrMissing() {
        Fixture fixture = new Fixture()
                .created("2026-12-21", "deleted-event")
                .created("2026-12-28", "missing-event")
                .created("2027-01-04", "event-without-metadata")
                .deleted("deleted-event")
                .live("event-without-metadata", "2027-01-04T08:00:00Z");
        fixture.metadata.remove("event-without-metadata");

        List<Violation> violations = ruleViolations(RecurrenceInvariantCheck.check(fixture.snapshot(),
                Context.afterCronRun(NOW, CUTOVER_DATE, List.of())), Rule.CREATED_DATE_HAS_SESSION);

        assertEquals(List.of(
                new Violation(Rule.CREATED_DATE_HAS_SESSION, "2026-12-21",
                        "event deleted-event is in DeletedEvents, so the date must be cancelled",
                        "Created date points to a deleted session"),
                new Violation(Rule.CREATED_DATE_HAS_SESSION, "2026-12-28",
                        "event missing-event is in neither Events nor DeletedEvents", "Session is missing"),
                new Violation(Rule.CREATED_DATE_HAS_SESSION, "2027-01-04",
                        "event event-without-metadata has no EventsMetadata", "Session metadata is missing")), violations);
    }

    @Test
    public void acceptsCreatedDateOfADeletedSessionUntilTheNextCronRun() {
        // An old browser tab deleted the session; the next cron run marks the date cancelled.
        Fixture fixture = new Fixture().created("2026-12-21", "event-1").deleted("event-1");

        assertEquals(List.of(), violations(check(fixture)));
    }

    @Test
    public void acceptsCancelledDateOfADeletedSession() {
        Fixture fixture = new Fixture().cancelled("2026-12-21", "event-1").deleted("event-1");

        assertEquals(List.of(), violations(check(fixture)));
    }

    @Test
    public void reportsCancelledDateWhoseSessionIsStillLive() {
        Fixture fixture = new Fixture().cancelled("2026-12-21", "event-1").live("event-1", "2026-12-21T08:00:00Z");

        assertEquals(List.of(new Violation(Rule.CREATED_DATE_HAS_SESSION, "2026-12-21",
                "cancelled date still has live event event-1", "Cancelled date points to a live session")),
                violations(check(fixture)));
    }

    @Test
    public void reportsSessionOfTheSeriesThatIsNotInItsMap() {
        Fixture fixture = new Fixture()
                .scheduled("2026-12-28")
                .backlinked("event-9", "2026-12-28T08:00:00Z", "2026-12-28");

        assertTrue(violations(check(fixture)).contains(new Violation(Rule.CREATED_DATE_HAS_SESSION, "2026-12-28",
                "session event-9 of this series is not in its map", "Date map is missing the session")));
    }

    @Test
    public void reportsSharedEventIdsAndForeignBacklinks() {
        Fixture fixture = new Fixture().created("2026-12-21", "shared").live("shared", "2026-12-21T08:00:00Z");
        fixture.liveEvents.put("foreign", new LiveEvent("foreign", StoragePath.ACTIVE_PUBLIC,
                Instant.parse("2026-12-28T08:00:00Z"), "series-3", "2026-12-28"));
        fixture.metadata.add("foreign");
        RecurrenceSnapshot first = fixture.snapshot();
        RecurrenceSnapshot second = new Fixture().created("2026-12-21", "shared")
                .created("2026-12-28", "foreign").snapshot();
        RecurrenceSnapshot snapshot = new RecurrenceSnapshot(
                Map.of(SERIES, first.series().get(SERIES), "series-2", second.series().get(SERIES)),
                first.liveEvents(), Set.of(), first.eventsMetadataIds(), List.of());

        Report report = RecurrenceInvariantCheck.check(snapshot, Context.anyTime(NOW, CUTOVER_DATE));

        Violation shared = new Violation(Rule.CREATED_DATE_HAS_SESSION, "2026-12-21",
                "event shared is named by multiple series: [series-1, series-2]", "More than one series claims the session");
        assertEquals(List.of(shared), report.series().get(SERIES).violations());
        assertEquals(List.of(shared, new Violation(Rule.CREATED_DATE_HAS_SESSION, "2026-12-28",
                "event foreign links back to series series-3", "Session points to a different series")),
                report.series().get("series-2").violations());
    }

    @Test
    public void reportsDueDateOnlyAfterACronRun() {
        // Create date 18 Dec (21 Dec minus 3 days) is before today, and the session has not ended.
        Fixture fixture = new Fixture().createDaysBefore(3).scheduled("2026-12-21");

        assertEquals(List.of(new Violation(Rule.NO_DUE_DATE_LEFT, "2026-12-21",
                        "date is due after the cron run but is not created")),
                violations(RecurrenceInvariantCheck.check(fixture.snapshot(),
                        Context.afterCronRun(NOW, CUTOVER_DATE, List.of()))));
        assertEquals(List.of(), violations(RecurrenceInvariantCheck.check(fixture.snapshot(),
                Context.anyTime(NOW, CUTOVER_DATE))));
    }

    @Test
    public void reportsDateThatWasDueAtCronButExpiredBeforeTheCheck() {
        Fixture fixture = new Fixture().createDaysBefore(0).scheduled("2026-12-19");
        fixture.startTime = "00:00";
        fixture.duration = Duration.ofMinutes(1);

        assertEquals(List.of(new Violation(Rule.NO_DUE_DATE_LEFT, "2026-12-19",
                        "date is due after the cron run but is not created")),
                violations(RecurrenceInvariantCheck.check(fixture.snapshot(),
                        Context.afterCronRun(NOW, CUTOVER_DATE, List.of()))));
    }

    @Test
    public void acceptsDueDateWhenGenerationIsOff() {
        Fixture fixture = new Fixture().createDaysBefore(3).recurrenceEnabled(false).scheduled("2026-12-21");

        assertEquals(List.of(),
                violations(RecurrenceInvariantCheck.check(fixture.snapshot(),
                        Context.afterCronRun(NOW, CUTOVER_DATE, List.of()))));
    }

    @Test
    public void reportsSessionCreatedAtTheWrongTime() {
        Fixture fixture = new Fixture()
                .created("2027-04-12", "event-1")
                .backlinked("event-1", "2027-04-12T08:00:00Z", "2027-04-12");
        // 08:00Z is 18:00 AEST: the old UTC stepping, not 19:00 on 12 April.
        CreationRecord drifted = new CreationRecord(SERIES, "2027-04-12", "event-1", "19:00", "Australia/Sydney",
                Instant.parse("2027-04-12T08:00:00Z"));
        CreationRecord correct = new CreationRecord(SERIES, "2027-04-12", "event-1", "19:00", "Australia/Sydney",
                Instant.parse("2027-04-12T09:00:00Z"));

        assertEquals(List.of(new Violation(Rule.SESSION_STARTS_AT_DATE_AND_TIME, "2027-04-12",
                        "event event-1 was created at 2027-04-12T08:00:00Z, expected 2027-04-12T09:00:00Z "
                                + "(19:00 Australia/Sydney)")),
                violations(RecurrenceInvariantCheck.check(fixture.snapshot(), Context.afterCronRun(NOW, CUTOVER_DATE,
                        List.of(drifted)))));
        assertEquals(List.of(), violations(RecurrenceInvariantCheck.check(fixture.snapshot(),
                Context.afterCronRun(NOW, CUTOVER_DATE, List.of(correct)))));
    }

    @Test
    public void reportsWrongCreationTimeForAMissingSeries() {
        RecurrenceSnapshot snapshot = new RecurrenceSnapshot(Map.of(), Map.of(), Set.of(), Set.of(), List.of());
        CreationRecord record = new CreationRecord(SERIES, "2027-04-12", "event-1", "19:00", "Australia/Sydney",
                Instant.parse("2027-04-12T08:00:00Z"));

        Report report = RecurrenceInvariantCheck.check(snapshot, Context.afterCronRun(NOW, CUTOVER_DATE, List.of(record)));

        assertEquals(SeriesState.MISSING, report.series().get(SERIES).state());
        assertEquals(List.of(new Violation(Rule.SESSION_STARTS_AT_DATE_AND_TIME, "2027-04-12",
                "event event-1 was created at 2027-04-12T08:00:00Z, expected 2027-04-12T09:00:00Z "
                        + "(19:00 Australia/Sydney)")), violations(report));
    }

    @Test
    public void reportsNewSessionWithoutABacklink() {
        Fixture fixture = new Fixture().created("2027-04-12", "event-1").live("event-1", "2027-04-12T09:00:00Z");
        CreationRecord record = new CreationRecord(SERIES, "2027-04-12", "event-1", "19:00", "Australia/Sydney",
                Instant.parse("2027-04-12T09:00:00Z"));

        assertEquals(List.of(new Violation(Rule.CREATED_DATE_HAS_SESSION, "2027-04-12",
                        "event event-1 is missing its recurrence backlink", "Session has no recurrence backlink")),
                violations(RecurrenceInvariantCheck.check(fixture.snapshot(),
                        Context.afterCronRun(NOW, CUTOVER_DATE, List.of(record)))));
    }

    @Test
    public void reportsOldFieldsThatWouldRecreateACancelledDate() {
        Fixture fixture = new Fixture().scheduled("2026-12-28").cancelled("2027-01-04", null);
        fixture.extraAllRecurrences.add(Timestamp.parseTimestamp("2027-01-04T08:00:00Z"));

        assertEquals(List.of(new Violation(Rule.OLD_FIELDS_MATCH, null,
                        "allRecurrences has 2027-01-04T08:00:00Z, which the date map does not allow",
                        "Legacy allRecurrences has an extra session start")),
                violations(check(fixture)));
    }

    @Test
    public void reportsMissingAndMismatchedLegacyCronFields() {
        Fixture fixture = new Fixture();
        fixture.missingAllRecurrences = true;
        fixture.recurrenceEnabled = null;
        fixture.oldCreateDaysBefore = 7;

        assertEquals(List.of(
                new Violation(Rule.OLD_FIELDS_MATCH, null, "recurrenceData.recurrenceEnabled is missing",
                        "Legacy recurrenceEnabled is missing"),
                new Violation(Rule.OLD_FIELDS_MATCH, null, "recurrenceData.createDaysBefore is 7, expected 6",
                        "Legacy createDaysBefore differs from the schedule"),
                new Violation(Rule.OLD_FIELDS_MATCH, null, "allRecurrences is missing", "Legacy allRecurrences is missing")),
                violations(check(fixture)));

        fixture.missingAllRecurrences = false;
        fixture.extraAllRecurrences.add(null);
        fixture.extraAllRecurrences.add(null);
        fixture.recurrenceEnabled = true;
        fixture.oldCreateDaysBefore = null;
        Violation nullEntry = new Violation(Rule.OLD_FIELDS_MATCH, null, "allRecurrences has a null entry",
                "Legacy allRecurrences has a null entry");
        assertEquals(List.of(
                new Violation(Rule.OLD_FIELDS_MATCH, null, "recurrenceData.createDaysBefore is null, expected 6",
                        "Legacy createDaysBefore differs from the schedule"),
                nullEntry, nullEntry), violations(check(fixture)));
    }

    @Test
    public void reportsOldFieldsThatMissACreatedDate() {
        Fixture fixture = new Fixture().created("2026-12-21", "event-1").live("event-1", "2026-12-21T08:00:00Z");
        fixture.dropProjectedPastRecurrences = true;

        assertEquals(List.of(new Violation(Rule.OLD_FIELDS_MATCH, null,
                        "pastRecurrences[2026-12-21 19:00:00 GMT+11] is absent, expected event-1",
                        "Legacy pastRecurrences differs from the date map")),
                violations(check(fixture)));
    }

    @Test
    public void reportsPastRecurrenceKeyWithNoEventId() {
        // The old cron skips a present key, so after a rollback it would never create 28 Dec.
        Fixture fixture = new Fixture().scheduled("2026-12-28");
        fixture.extraPastRecurrences.put("2026-12-28 19:00:00 GMT+11", null);

        assertEquals(List.of(new Violation(Rule.OLD_FIELDS_MATCH, null,
                        "pastRecurrences[2026-12-28 19:00:00 GMT+11] is null, expected absent",
                        "Legacy pastRecurrences differs from the date map")),
                violations(check(fixture)));
    }

    @Test
    public void acceptsOldFieldsThatStillHoldADateThatExpiredSinceTheLastWrite() {
        // 18 Dec 19:00 Sydney: the session ended before NOW, so a projection now leaves it out.
        Fixture fixture = new Fixture().createDaysBefore(0).scheduled("2026-12-18");
        fixture.extraAllRecurrences.add(Timestamp.parseTimestamp("2026-12-18T08:00:00Z"));

        assertEquals(List.of(), violations(RecurrenceInvariantCheck.check(fixture.snapshot(),
                Context.anyTime(NOW, CUTOVER_DATE))));
    }

    @Test
    public void reportsExpiredOldFieldOnItsCreateDayBeforeCron() {
        Fixture fixture = new Fixture().createDaysBefore(0).scheduled("2026-12-19");
        fixture.startTime = "00:00";
        fixture.duration = Duration.ZERO;
        fixture.extraAllRecurrences.add(Timestamp.parseTimestamp("2026-12-18T13:00:00Z"));

        assertEquals(List.of(new Violation(Rule.OLD_FIELDS_MATCH, null,
                "allRecurrences has 2026-12-18T13:00:00Z, which the date map does not allow",
                "Legacy allRecurrences has an extra session start")),
                violations(check(fixture)));
        assertEquals(List.of(), violations(RecurrenceInvariantCheck.check(fixture.snapshot(),
                Context.afterCronRun(NOW, CUTOVER_DATE, List.of()))));
    }

    @Test
    public void reportsLinkThatOpensTheNewestSessionInsteadOfTheNextOne() {
        Fixture fixture = new Fixture()
                .created("2026-12-21", "event-1")
                .created("2026-12-28", "event-2")
                .live("event-1", "2026-12-21T08:00:00Z")
                .live("event-2", "2026-12-28T08:00:00Z")
                .link("link-1", "event-2");

        assertEquals(List.of(new Violation(Rule.CUSTOM_LINK_TARGET, null,
                "link link-1 opens event-2, expected one of [event-1]", "Link points to the wrong session")),
                violations(check(fixture)));
    }

    @Test
    public void breaksTiesBetweenMovedSessionsByTheirScheduleDates() {
        Fixture fixture = new Fixture()
                .created("2026-12-21", "event-z")
                .created("2026-12-28", "event-a")
                .live("event-z", "2026-12-21T08:00:00Z")
                .live("event-a", "2026-12-21T08:00:00Z")
                .link("link-1", "event-z");

        assertTrue(check(fixture).isClean());
        fixture.links.clear();
        fixture.link("link-1", "event-a");
        assertEquals(Map.of(Rule.CUSTOM_LINK_TARGET, 1), check(fixture).violationCounts());
        Instant nextDay = Instant.parse("2026-12-22T08:00:00Z");
        assertTrue(RecurrenceInvariantCheck.check(fixture.snapshot(), Context.anyTime(nextDay, CUTOVER_DATE)).isClean());
    }

    @Test
    public void reportsLinkInAnotherOrganisersCollection() {
        Fixture fixture = new Fixture()
                .created("2026-12-21", "event-1")
                .live("event-1", "2026-12-21T08:00:00Z");
        fixture.links.add(new CustomLink("organiser-2", "link-1", SERIES, "event-1"));

        assertEquals(List.of(new Violation(Rule.CUSTOM_LINK_TARGET, null,
                "link link-1 belongs to a different organiser", "Link belongs to a different organiser")),
                violations(check(fixture)));
    }

    @Test
    public void reportsMissingStartOfACreatedSessionWhenCheckingLinks() {
        Fixture fixture = new Fixture()
                .created("2026-12-21", "event-1")
                .created("2026-12-28", "event-2")
                .live("event-2", "2026-12-28T08:00:00Z")
                .link("link-1", null)
                .link("link-2", "event-1");
        fixture.liveEvents.put("event-1", new LiveEvent("event-1", StoragePath.ACTIVE_PUBLIC, null, null, null));
        fixture.metadata.add("event-1");

        assertEquals(List.of(
                new Violation(Rule.CUSTOM_LINK_TARGET, "2026-12-21", "session start is missing", "Session start is missing"),
                new Violation(Rule.CUSTOM_LINK_TARGET, null, "link link-1 opens null, expected one of [event-1, event-2]",
                        "Link points to the wrong session")),
                violations(check(fixture)));
    }

    @Test
    public void acceptsLinkToASessionThatStartedSinceTheLastCronRun() {
        // At 21:00 the 19:00 session has started, but the link moves only at the next midnight.
        Instant evening = Instant.parse("2026-12-21T10:00:00Z");
        Fixture fixture = new Fixture()
                .created("2026-12-21", "event-1")
                .created("2026-12-28", "event-2")
                .live("event-1", "2026-12-21T08:00:00Z")
                .live("event-2", "2026-12-28T08:00:00Z")
                .link("link-1", "event-1")
                .link("link-2", "event-2");

        assertEquals(List.of(), violations(RecurrenceInvariantCheck.check(fixture.snapshot(),
                Context.anyTime(evening, CUTOVER_DATE))));
    }

    @Test
    public void acceptsLinkThatMovedPastASessionStartingExactlyAtTheCronRun() {
        // event-1 starts at 00:00 Sydney on 19 Dec, the moment of the cron run, so the run moves on.
        Fixture fixture = new Fixture()
                .created("2026-12-19", "event-1")
                .created("2026-12-26", "event-2")
                .live("event-1", "2026-12-18T13:00:00Z")
                .live("event-2", "2026-12-26T08:00:00Z")
                .link("link-1", "event-2")
                .link("link-2", "event-1");

        assertEquals(List.of(new Violation(Rule.CUSTOM_LINK_TARGET, null,
                "link link-2 opens event-1, expected one of [event-2]", "Link points to the wrong session")),
                violations(check(fixture)));
    }

    @Test
    public void linkRuleFallsBackToTheLatestSessionThenToNoTarget() {
        Fixture fixture = new Fixture()
                .created("2026-12-14", "event-1")
                .created("2026-12-07", "event-2")
                .live("event-1", "2026-12-14T08:00:00Z")
                .live("event-2", "2026-12-07T08:00:00Z")
                .link("link-1", "event-1");

        assertTrue(check(fixture).isClean());
        assertTrue(check(new Fixture().link("link-1", null)).isClean());
        assertEquals(Map.of(Rule.CUSTOM_LINK_TARGET, 1),
                check(new Fixture().link("link-1", "event-1")).violationCounts());
    }

    @Test
    public void putsUnconvertedSeriesWithTwoCopiesOnTheHoldList() {
        Fixture fixture = new Fixture().unconverted().secondCopy(StoragePath.ACTIVE_PRIVATE);

        Report report = RecurrenceInvariantCheck.check(fixture.snapshot(), Context.afterCronRun(NOW, CUTOVER_DATE, List.of()));

        SeriesResult result = report.series().get(SERIES);
        assertEquals(SeriesState.HELD, result.state());
        assertEquals(HoldReason.MULTIPLE_COPIES, result.holdReason());
        assertEquals(List.of(StoragePath.ACTIVE_PUBLIC, StoragePath.ACTIVE_PRIVATE), result.paths());
        assertEquals(List.of(result), report.holdList());
        assertTrue(report.isClean());
    }

    @Test
    public void reportsSeriesThatIsNeitherConvertedNorHeldAfterACronRun() {
        Fixture fixture = new Fixture().unconverted();

        Report afterCron = RecurrenceInvariantCheck.check(fixture.snapshot(), Context.afterCronRun(NOW, CUTOVER_DATE, List.of()));
        Report beforeRelease = RecurrenceInvariantCheck.check(fixture.snapshot(), Context.anyTime(NOW, CUTOVER_DATE));

        assertEquals(List.of(new Violation(Rule.ONE_PATH_OR_HELD, null,
                "series is neither converted nor held after a cron run",
                "Cron left the series unconverted and did not hold it")), violations(afterCron));
        assertEquals(SeriesState.NOT_CONVERTED, beforeRelease.series().get(SERIES).state());
        assertTrue(beforeRelease.isClean());
    }

    @Test
    public void reportsConvertedSeriesWithASecondCopy() {
        Fixture fixture = new Fixture().scheduled("2026-12-28").secondCopy(StoragePath.INACTIVE_PUBLIC);

        assertEquals(List.of(new Violation(Rule.ONE_PATH_OR_HELD, null,
                        "converted series has 2 copies: [ACTIVE_PUBLIC, INACTIVE_PUBLIC]",
                        "Converted series has more than one copy")),
                violations(check(fixture)));
    }

    @Test
    public void reportsLinkToASeriesThatDoesNotExist() {
        RecurrenceSnapshot snapshot = new RecurrenceSnapshot(Map.of(), Map.of(), Set.of(), Set.of(),
                List.of(new CustomLink("organiser-1", "link-1", "gone", "event-1")));

        Report report = RecurrenceInvariantCheck.check(snapshot, Context.anyTime(NOW, CUTOVER_DATE));

        assertEquals(SeriesState.MISSING, report.series().get("gone").state());
        assertEquals(List.of(new Violation(Rule.CUSTOM_LINK_TARGET, null,
                "link link-1 names a series that does not exist", "Link names a missing series")),
                report.series().get("gone").violations());
    }

    @Test
    public void reportsUnreadableScheduleAndChecksRulesThatDoNotNeedIt() {
        Fixture fixture = new Fixture().timeZone("Sydney").scheduled("2026-12-28");
        fixture.missingAllRecurrences = true;
        fixture.links.add(new CustomLink("organiser-2", "link-1", SERIES, "event-1"));

        assertEquals(List.of(
                new Violation(Rule.SCHEDULE_VALID, null, "timeZone is not an IANA zone: Sydney",
                        "Schedule time zone is invalid"),
                new Violation(Rule.OLD_FIELDS_MATCH, null, "allRecurrences is missing", "Legacy allRecurrences is missing"),
                new Violation(Rule.CUSTOM_LINK_TARGET, null, "link link-1 belongs to a different organiser",
                        "Link belongs to a different organiser")),
                violations(check(fixture)));
    }

    @Test
    public void reportsMissingScheduleVersion() {
        Fixture fixture = new Fixture().scheduled("2026-12-28");
        fixture.version = null;

        assertEquals(List.of(new Violation(Rule.SCHEDULE_VALID, null,
                    "version is missing", "Schedule version is missing")),
                violations(check(fixture)));
    }

    @Test
    public void reportsScheduleStartOutsideTheTimestampRange() {
        RecurrenceSnapshot snapshot = new Fixture().snapshot();
        snapshot.series().get(SERIES).get(0).schedule().getDates().put("0000-01-01",
                RecurrenceDate.builder().status(RecurrenceDateStatus.SCHEDULED).build());

        assertEquals(List.of(new Violation(Rule.SCHEDULE_VALID, null,
                        "date 0000-01-01 starts outside the Firestore Timestamp range",
                        "Session start is outside the Firestore timestamp range")),
                violations(RecurrenceInvariantCheck.check(snapshot, Context.anyTime(NOW, CUTOVER_DATE))));
    }

    @Test
    public void rejectsInvalidStartTimesAndOffsetTimeZones() {
        for (String zone : List.of("+10:00", "UTC+10", "Z")) {
            Fixture fixture = new Fixture().timeZone(zone).scheduled("2026-12-28");
            fixture.startTime = "19:00:30";

            assertEquals(List.of(
                    new Violation(Rule.SCHEDULE_VALID, null, "timeZone is not an IANA zone: " + zone,
                            "Schedule time zone is invalid"),
                    new Violation(Rule.SCHEDULE_VALID, null, "startTime is not HH:mm: 19:00:30",
                            "Schedule start time is invalid")),
                    violations(check(fixture)));
        }
        Fixture fixture = new Fixture();
        fixture.startTime = "24:00";
        assertEquals(List.of(new Violation(Rule.SCHEDULE_VALID, null, "startTime is not HH:mm: 24:00",
                "Schedule start time is invalid")),
                violations(check(fixture)));
    }

    @Test
    public void countsViolationsPerRule() {
        Fixture fixture = new Fixture()
                .created("2026-12-21", "missing-1")
                .created("2026-12-28", "missing-2");

        assertEquals(Map.of(Rule.CREATED_DATE_HAS_SESSION, 2), check(fixture).violationCounts());
    }

    private static Report check(Fixture fixture) {
        return RecurrenceInvariantCheck.check(fixture.snapshot(), Context.anyTime(NOW, CUTOVER_DATE));
    }

    private static List<Violation> violations(Report report) {
        return report.series().values().stream().flatMap(result -> result.violations().stream()).toList();
    }

    private static List<Violation> ruleViolations(Report report, Rule rule) {
        return violations(report).stream().filter(violation -> violation.rule() == rule).toList();
    }

    /**
     * One weekly 19:00 Sydney series in Active/Public whose old fields are the projection of its map,
     * unless a test changes them.
     */
    private static final class Fixture {
        private final Map<String, RecurrenceDate> dates = new HashMap<>();
        private final Map<String, LiveEvent> liveEvents = new HashMap<>();
        private final Set<String> deleted = new HashSet<>();
        private final Set<String> metadata = new HashSet<>();
        private final List<CustomLink> links = new ArrayList<>();
        private final List<Timestamp> extraAllRecurrences = new ArrayList<>();
        private final Map<String, String> extraPastRecurrences = new HashMap<>();
        private final List<StoragePath> extraCopies = new ArrayList<>();
        private boolean dropProjectedPastRecurrences;
        private boolean missingAllRecurrences;
        private boolean converted = true;
        private Boolean recurrenceEnabled = true;
        private int createDaysBefore = 6;
        private Long version = 1L;
        private Integer oldCreateDaysBefore = 6;
        private Duration duration = Duration.ofHours(1);
        private String startTime = "19:00";
        private String timeZone = "Australia/Sydney";

        Fixture created(String date, String eventId) {
            dates.put(date, RecurrenceDate.builder().status(RecurrenceDateStatus.CREATED).eventId(eventId).build());
            return this;
        }

        Fixture scheduled(String... scheduledDates) {
            for (String date : scheduledDates) {
                dates.put(date, RecurrenceDate.builder().status(RecurrenceDateStatus.SCHEDULED).build());
            }
            return this;
        }

        Fixture cancelled(String date, String eventId) {
            dates.put(date, RecurrenceDate.builder().status(RecurrenceDateStatus.CANCELLED).eventId(eventId).build());
            return this;
        }

        Fixture live(String eventId, String startDate) {
            liveEvents.put(eventId, new LiveEvent(eventId, StoragePath.ACTIVE_PUBLIC, Instant.parse(startDate),
                    null, null));
            metadata.add(eventId);
            return this;
        }

        Fixture backlinked(String eventId, String startDate, String date) {
            liveEvents.put(eventId, new LiveEvent(eventId, StoragePath.ACTIVE_PUBLIC, Instant.parse(startDate),
                    SERIES, date));
            metadata.add(eventId);
            return this;
        }

        Fixture deleted(String eventId) {
            deleted.add(eventId);
            metadata.add(eventId);
            return this;
        }

        Fixture link(String linkId, String eventReference) {
            links.add(new CustomLink("organiser-1", linkId, SERIES, eventReference));
            return this;
        }

        Fixture createDaysBefore(int days) {
            createDaysBefore = days;
            oldCreateDaysBefore = days;
            return this;
        }

        Fixture recurrenceEnabled(boolean enabled) {
            recurrenceEnabled = enabled;
            return this;
        }

        Fixture timeZone(String zone) {
            timeZone = zone;
            return this;
        }

        Fixture unconverted() {
            converted = false;
            return this;
        }

        Fixture secondCopy(StoragePath path) {
            extraCopies.add(path);
            return this;
        }

        RecurrenceSnapshot snapshot() {
            RecurrenceSchedule schedule = RecurrenceSchedule.builder()
                    .dates(dates)
                    .startTime(startTime)
                    .timeZone(timeZone)
                    .createDaysBefore(createDaysBefore)
                    .version(version)
                    .build();
            NewEventData eventData = new NewEventData();
            eventData.setLocation(SYDNEY_LOCATION);
            eventData.setOrganiserId("organiser-1");
            Instant first = Instant.parse("2026-12-21T08:00:00Z");
            eventData.setStartDate(Timestamp.parseTimestamp(first.toString()));
            eventData.setEndDate(Timestamp.parseTimestamp(first.plus(duration).toString()));
            eventData.setRegistrationDeadline(Timestamp.parseTimestamp(first.toString()));

            List<Timestamp> allRecurrences = new ArrayList<>();
            Map<String, String> pastRecurrences = new HashMap<>();
            if (!converted) {
                allRecurrences.addAll(IntStream.range(0, 4)
                        .mapToObj(week -> Timestamp.parseTimestamp(first.plus(7L * week, ChronoUnit.DAYS).toString()))
                        .toList());
            } else if (timeZone.equals("Australia/Sydney")) {
                OldFieldProjection.OldFields projected = OldFieldProjection.project(schedule, duration, NOW);
                allRecurrences.addAll(projected.allRecurrences());
                if (!dropProjectedPastRecurrences) {
                    pastRecurrences.putAll(projected.pastRecurrences());
                }
            }
            allRecurrences.addAll(extraAllRecurrences);
            pastRecurrences.putAll(extraPastRecurrences);
            RecurrenceTemplate template = RecurrenceTemplate.builder()
                    .eventData(eventData)
                    .recurrenceData(RecurrenceData.builder()
                            .frequency(RecurrenceData.Frequency.WEEKLY)
                            .recurrenceAmount(allRecurrences.size())
                            .createDaysBefore(oldCreateDaysBefore)
                            .recurrenceEnabled(recurrenceEnabled)
                            .allRecurrences(missingAllRecurrences ? null : allRecurrences)
                            .pastRecurrences(pastRecurrences)
                            .build())
                    .build();

            List<SeriesCopy> copies = new ArrayList<>();
            copies.add(new SeriesCopy(StoragePath.ACTIVE_PUBLIC, template, converted ? schedule : null));
            for (StoragePath path : extraCopies) {
                copies.add(new SeriesCopy(path, template, null));
            }
            return new RecurrenceSnapshot(Map.of(SERIES, copies), liveEvents, deleted, metadata, links);
        }
    }
}
