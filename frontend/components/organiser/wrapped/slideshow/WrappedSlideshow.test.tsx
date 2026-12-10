import { mockWrappedData, SportshubWrapped } from "@/interfaces/WrappedTypes";
import { renderToStaticMarkup } from "react-dom/server";
import { buildWrappedSlides } from "./wrappedSlides";
import { WrappedSlideshow } from "./WrappedSlideshow";
import { WrappedSlideView } from "./WrappedSlideViews";

describe("buildWrappedSlides", () => {
  it("builds the full 11-slide 2026 deck when all metrics are present", () => {
    const slides = buildWrappedSlides(mockWrappedData);

    expect(slides.map((slide) => slide.id)).toEqual([
      "intro",
      "events",
      "crowd",
      "rhythm",
      "sports",
      "biggest-hit",
      "mvps",
      "persona",
      "box-office",
      "savings",
      "summary",
    ]);
  });

  it("omits empty metric slides and keeps intro and summary", () => {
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
      longestStreakWeeks: null,
      sportsBreakdown: null,
    };

    const slides = buildWrappedSlides(minimalData);

    expect(slides.map((slide) => slide.id)).toEqual(["intro", "summary"]);
  });
});

describe("WrappedSlideshow", () => {
  it("renders the 2026 intro slide and story progress bar", () => {
    const markup = renderToStaticMarkup(<WrappedSlideshow data={mockWrappedData} year={2026} mode="private" />);

    expect(markup).toContain("SPORTSHUB · SEASON 2026");
    expect(markup).toContain("Sydney Social Sports");
    expect(markup).toContain("WRAPPED 2026");
    expect(markup).toContain("Let&#x27;s play");
  });

  it("renders the dedicated persona reveal slide", () => {
    const markup = renderToStaticMarkup(
      <WrappedSlideView
        slideId="persona"
        data={mockWrappedData}
        year={2026}
        mode="private"
        onNext={() => {}}
        onReplay={() => {}}
      />
    );

    expect(markup).toContain("Sellout Captain");
    expect(markup).toContain("FULL HOUSE");
  });

  it("hides attendee emails on the public podium slide and shows them on the private slide", () => {
    const publicMarkup = renderToStaticMarkup(
      <WrappedSlideView
        slideId="mvps"
        data={mockWrappedData}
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
        data={mockWrappedData}
        year={2026}
        mode="private"
        onNext={() => {}}
        onReplay={() => {}}
      />
    );

    expect(publicMarkup).toContain("Michael Chen");
    expect(publicMarkup).not.toContain("michael.chen@example.com");
    expect(privateMarkup).toContain("michael.chen@example.com");
  });
});
