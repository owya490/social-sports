import { mockWrappedData as data } from "@/interfaces/WrappedTypes";
import { buildChapters } from "./chapters";

describe("Wrapped court", () => {
  it("keeps the story short and compares tickets, sessions and repeat bookings", () => {
    const story = buildChapters(data, "private");
    expect(story.map((c) => c.scene)).toEqual([
      "cover",
      "serve",
      "tickets",
      "regulars",
      "players",
      "hours",
      "event",
      "events",
      "finish",
    ]);
    expect(story[1].ranking?.[0]).toEqual({ name: "Volleyball", count: 84 });
    expect(story[2].facts).toContainEqual(["Tickets per session", "26.1"]);
    expect(story[3]).toMatchObject({ value: "42", label: "tickets" });
    expect(story[3].ranking).toHaveLength(10);
    expect(story[4].rate).toBe(64);
    expect(story[6].value).toBe("$12,800");
    expect(story[5]).toMatchObject({ value: "$4,843", label: "Estimated fees saved" });
    expect(story[5].facts).toContainEqual(["Estimated time saved", "72 hours"]);
    expect(story[7].events).toHaveLength(5);
    expect(story[7].events?.[0]).toMatchObject({ views: 256, sales: 1280000 });
    expect(story[8].facts).toContainEqual(["Share of sessions", "20%"]);
  });
  it("keeps names, email addresses and finances out of public chapters", () => {
    const story = buildChapters(data, "public");
    const output = JSON.stringify(story);
    expect(story.find((c) => c.scene === "event")).toMatchObject({ value: "256", detail: "Event page views" });
    expect(output).not.toContain("$");
    expect(story.find((c) => c.scene === "events")?.events?.[0]).toEqual({
      name: data.mostPopularEvent.name,
      views: 256,
    });
    expect(output).not.toContain("regulars");
    for (const row of data.topRegularAttendees) {
      expect(output).not.toContain(row.email);
      expect(output).not.toContain(row.name);
    }
  });
  it("skips absent metrics and always offers a finish", () => {
    const story = buildChapters(
      {
        ...data,
        eventsCreated: 0,
        ticketsSold: 0,
        topRegularAttendees: [],
        uniqueAttendees: null,
        totalHoursHosted: null,
        minutesSavedBookkeeping: 0,
        feesSavedVsEventbrite: 0,
        soldOutEvents: null,
        topEvents: null,
        mostPopularEvent: { ...data.mostPopularEvent, name: "" },
      },
      "private"
    );
    expect(story.map((c) => c.scene)).toEqual(["cover", "finish"]);
    expect(story[1].value).toBe("Thank you");
  });
  it("distinguishes a zero return rate from an unknown one", () => {
    for (const rate of [0, null, 105]) {
      const story = buildChapters({ ...data, repeatAttendeeRate: rate, eventsCreated: 0 }, "public");
      expect(story.find((c) => c.scene === "players")?.rate).toBe(rate === 0 ? 0 : undefined);
      expect(JSON.stringify(story)).not.toContain("Tickets per session");
    }
  });
});
