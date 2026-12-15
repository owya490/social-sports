import { mockWrappedData, SportshubWrapped } from "@/interfaces/WrappedTypes";
import { renderToStaticMarkup } from "react-dom/server";
import { buildWrappedSlides } from "./wrappedSlides";
import { WrappedSlideshow } from "./WrappedSlideshow";
import { WrappedSlideView } from "./WrappedSlideViews";

describe("buildWrappedSlides", () => {
  it("builds the full 12-slide 2026 deck when all metrics are present", () => {
    const slides = buildWrappedSlides(mockWrappedData);

    expect(slides.map((slide) => slide.id)).toEqual([
      "intro",
      "events",
      "crowd",
      "rhythm",
      "sports",
      "biggest-hit",
      "top-events",
      "mvps",
      "box-office",
      "fees-saved",
      "time-saved",
      "summary",
    ]);

    expect(slides.map((slide) => slide.kicker)).toEqual([
      "Wrapped",
      "Sessions",
      "Attendance",
      "Event Views",
      "Top Sport",
      "Event of the Year",
      "Top 5 Events",
      "Top Regulars",
      "Revenue",
      "Fees Saved",
      "Bookkeeping",
      "Summary",
    ]);
  });

  it("includes fees-saved and time-saved independently", () => {
    const feesOnlySlides = buildWrappedSlides({
      ...mockWrappedData,
      feesSavedVsEventbrite: 25000,
      minutesSavedBookkeeping: 0,
    });
    expect(feesOnlySlides.map((slide) => slide.id)).toContain("fees-saved");
    expect(feesOnlySlides.map((slide) => slide.id)).not.toContain("time-saved");

    const timeOnlySlides = buildWrappedSlides({
      ...mockWrappedData,
      feesSavedVsEventbrite: 0,
      minutesSavedBookkeeping: 120,
    });
    expect(timeOnlySlides.map((slide) => slide.id)).not.toContain("fees-saved");
    expect(timeOnlySlides.map((slide) => slide.id)).toContain("time-saved");
  });

  it("omits empty metric slides and ignores longestStreakWeeks for rhythm", () => {
    const minimalData: SportshubWrapped = {
      ...mockWrappedData,
      eventsCreated: 0,
      ticketsSold: 0,
      totalSales: 0,
      totalEventViews: 0,
      topRegularAttendees: [],
      mostPopularEvent: {
        eventId: "" as SportshubWrapped["mostPopularEvent"]["eventId"],
        eventImage: "",
        name: "",
        attendance: 0,
        revenue: 0,
      },
      minutesSavedBookkeeping: 0,
      feesSavedVsEventbrite: 0,
      uniqueAttendees: null,
      repeatAttendeeRate: null,
      soldOutEvents: null,
      totalHoursHosted: null,
      busiestMonth: null,
      busiestMonthEvents: null,
      favoriteDayOfWeek: null,
      favoriteTimeSlot: null,
      longestStreakWeeks: 14,
      sportsBreakdown: null,
      topEvents: null,
    };

    const slides = buildWrappedSlides(minimalData);

    expect(slides.map((slide) => slide.id)).toEqual(["intro", "summary"]);
  });
});

describe("WrappedSlideshow", () => {
  it("renders the full rally in scroll order", () => {
    const markup = renderToStaticMarkup(<WrappedSlideshow data={mockWrappedData} year={2026} mode="private" />);

    expect(markup).toContain("SPORTSHUB WRAPPED 2026");
    expect(markup).toContain("Sydney Social Sports");
    expect(markup).toContain("Scroll to serve");
    expect(markup.match(/<section/g)).toHaveLength(12);
    expect(markup).toContain("Total Event Hours");
    expect(markup).not.toContain("Pause slideshow");
    expect(markup).not.toContain("Your biggest rallies");
  });

  it("renders straightforward copy across metric, admin, and summary slides", () => {
    const eventsMarkup = renderToStaticMarkup(
      <WrappedSlideView
        slideId="events"
        data={mockWrappedData}
        year={2026}
        mode="private"
        onNext={() => {}}
        onReplay={() => {}}
      />
    );
    expect(eventsMarkup).toContain("You organised");
    expect(eventsMarkup).toContain("sessions in 2026");
    expect(eventsMarkup).toContain("Total Event Hours");
    expect(eventsMarkup).toContain("312 hours");
    expect(eventsMarkup).toContain("Sold-Out Sessions");
    expect(eventsMarkup).not.toContain("Court Time");
    expect(eventsMarkup).not.toContain("soccer matches");
    expect(eventsMarkup).not.toContain("Hot Streak");

    const crowdMarkup = renderToStaticMarkup(
      <WrappedSlideView
        slideId="crowd"
        data={mockWrappedData}
        year={2026}
        mode="private"
        onNext={() => {}}
        onReplay={() => {}}
      />
    );
    expect(crowdMarkup).toContain("Tickets booked in 2026");
    expect(crowdMarkup).toContain("Unique Players");
    expect(crowdMarkup).toContain("Average Turnout");
    expect(crowdMarkup).not.toContain("Stand Up");
    expect(crowdMarkup).not.toContain("full teams");
    expect(crowdMarkup).not.toContain("Came Back For More");

    const rhythmMarkup = renderToStaticMarkup(
      <WrappedSlideView
        slideId="rhythm"
        data={mockWrappedData}
        year={2026}
        mode="private"
        onNext={() => {}}
        onReplay={() => {}}
      />
    );
    expect(rhythmMarkup).toContain("Total Event Views");
    expect(rhythmMarkup).toContain("28,450");
    expect(rhythmMarkup).toContain("Peak Month");
    expect(rhythmMarkup).not.toContain("Your Busiest Time");
    expect(rhythmMarkup).not.toContain("group chat");
    expect(rhythmMarkup).not.toContain("UNBROKEN STREAK");

    const sportsMarkup = renderToStaticMarkup(
      <WrappedSlideView
        slideId="sports"
        data={mockWrappedData}
        year={2026}
        mode="private"
        onNext={() => {}}
        onReplay={() => {}}
      />
    );
    expect(sportsMarkup).toContain("#1 Sport");
    expect(sportsMarkup).toContain("Volleyball");
    expect(sportsMarkup).not.toContain("locked in");
    expect(sportsMarkup).not.toContain("Your top pick");

    const biggestHitMarkup = renderToStaticMarkup(
      <WrappedSlideView
        slideId="biggest-hit"
        data={mockWrappedData}
        year={2026}
        mode="private"
        onNext={() => {}}
        onReplay={() => {}}
      />
    );
    expect(biggestHitMarkup).toContain("Event of the Year");
    expect(biggestHitMarkup).toContain("Summer Beach Volleyball Championship");
    expect(biggestHitMarkup).not.toContain("Match of the Year");
    expect(biggestHitMarkup).not.toContain("#1 Hit");

    const topEventsMarkup = renderToStaticMarkup(
      <WrappedSlideView
        slideId="top-events"
        data={mockWrappedData}
        year={2026}
        mode="private"
        onNext={() => {}}
        onReplay={() => {}}
      />
    );
    expect(topEventsMarkup).toContain("Top 5 Events");
    expect(topEventsMarkup).toContain("Summer Beach Volleyball Championship");
    expect(topEventsMarkup).toContain("Event of the Year");
    expect(topEventsMarkup).toContain("Harbourside Mixed 6s Classic");

    const boxOfficeMarkup = renderToStaticMarkup(
      <WrappedSlideView
        slideId="box-office"
        data={mockWrappedData}
        year={2026}
        mode="private"
        onNext={() => {}}
        onReplay={() => {}}
      />
    );
    expect(boxOfficeMarkup).toContain("collected with instant payouts");
    expect(boxOfficeMarkup).toContain("Total Tickets Sold");
    expect(boxOfficeMarkup).toContain("3,842");
    expect(boxOfficeMarkup).toContain("Average Ticket Price");
    expect(boxOfficeMarkup).not.toContain("Event Page Views");
    expect(boxOfficeMarkup).not.toContain("Box Office");

    const feesSavedMarkup = renderToStaticMarkup(
      <WrappedSlideView
        slideId="fees-saved"
        data={mockWrappedData}
        year={2026}
        mode="private"
        onNext={() => {}}
        onReplay={() => {}}
      />
    );
    expect(feesSavedMarkup).toContain("Fees Saved");
    expect(feesSavedMarkup).toContain("$4,843");
    expect(feesSavedMarkup).toContain("saved in platform fees");

    const timeSavedMarkup = renderToStaticMarkup(
      <WrappedSlideView
        slideId="time-saved"
        data={mockWrappedData}
        year={2026}
        mode="private"
        onNext={() => {}}
        onReplay={() => {}}
      />
    );
    expect(timeSavedMarkup).toContain("Bookkeeping Skipped");
    expect(timeSavedMarkup).toContain("72 hours");
    expect(timeSavedMarkup).toContain("of manual bookkeeping skipped");

    const summaryMarkup = renderToStaticMarkup(
      <WrappedSlideView
        slideId="summary"
        data={{ ...mockWrappedData, sportsBreakdown: null }}
        year={2026}
        mode="private"
        onNext={() => {}}
        onReplay={() => {}}
      />
    );
    expect(summaryMarkup).toContain("Total Event Hours");
    expect(summaryMarkup).not.toContain("Court Hours");
    expect(summaryMarkup).not.toContain("Sellout Captain");
    expect(summaryMarkup).not.toContain("Best-effort stats");
  });

  it("renders top 10 regulars and hides attendee emails on public slides while showing them on private slides", () => {
    const dataWithExtraAttendee: SportshubWrapped = {
      ...mockWrappedData,
      topRegularAttendees: [
        ...mockWrappedData.topRegularAttendees,
        { name: "Extra Eleventh", email: "eleventh@example.com", attendanceCount: 10 },
      ],
    };

    const publicMarkup = renderToStaticMarkup(
      <WrappedSlideView
        slideId="mvps"
        data={dataWithExtraAttendee}
        year={2026}
        mode="public"
        username="sydneysocial"
        onNext={() => {}}
        onReplay={() => {}}
      />
    );
    const privateMarkup = renderToStaticMarkup(
      <WrappedSlideView
        slideId="mvps"
        data={dataWithExtraAttendee}
        year={2026}
        mode="private"
        onNext={() => {}}
        onReplay={() => {}}
      />
    );

    expect(publicMarkup).toContain("Top Regulars");
    expect(publicMarkup).not.toContain("Clubhouse Podium");

    for (let rank = 1; rank <= 10; rank += 1) {
      expect(publicMarkup).toContain(`#${rank}`);
    }
    for (const attendee of mockWrappedData.topRegularAttendees) {
      expect(publicMarkup).toContain(attendee.name);
      expect(publicMarkup).not.toContain(attendee.email);
      expect(privateMarkup).toContain(attendee.name);
      expect(privateMarkup).toContain(attendee.email);
    }

    expect(publicMarkup).not.toContain("Extra Eleventh");
    expect(privateMarkup).not.toContain("eleventh@example.com");
  });
});
