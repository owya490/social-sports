import { mockWrappedData } from "@/interfaces/WrappedTypes";
import {
  formatDate,
  formatSportLabel,
  getCurrentSydneyYear,
  getDefaultWrappedDateRange,
  getOrganiserArchetype,
  MIN_WRAPPED_YEAR,
  parseWrappedYear,
  usesWrappedSlideshow,
} from "../src/wrapped/wrappedUtils";

describe("wrappedUtils year helpers", () => {
  it("parses valid wrapped years from MIN_WRAPPED_YEAR through maxYear", () => {
    expect(parseWrappedYear(String(MIN_WRAPPED_YEAR), 2026)).toBe(MIN_WRAPPED_YEAR);
    expect(parseWrappedYear("2025", 2026)).toBe(2025);
    expect(parseWrappedYear("2026", 2026)).toBe(2026);
  });

  it("rejects malformed, out-of-range, and missing years", () => {
    expect(parseWrappedYear(undefined, 2026)).toBeNull();
    expect(parseWrappedYear("", 2026)).toBeNull();
    expect(parseWrappedYear("abc", 2026)).toBeNull();
    expect(parseWrappedYear("2026a", 2026)).toBeNull();
    expect(parseWrappedYear("2019", 2026)).toBeNull();
    expect(parseWrappedYear("2027", 2026)).toBeNull();
  });

  it("enables slideshow layout starting in 2026", () => {
    expect(usesWrappedSlideshow(2025)).toBe(false);
    expect(usesWrappedSlideshow(2026)).toBe(true);
    expect(usesWrappedSlideshow(2027)).toBe(true);
  });

  it("computes the year in Australia/Sydney timezone", () => {
    // 2026-12-31T13:30:00Z is 2027-01-01T00:30:00+11:00 in Sydney (AEDT).
    expect(getCurrentSydneyYear(new Date("2026-12-31T13:30:00Z"))).toBe(2027);
    // 2026-12-31T12:30:00Z is 2026-12-31T23:30:00+11:00 in Sydney (AEDT).
    expect(getCurrentSydneyYear(new Date("2026-12-31T12:30:00Z"))).toBe(2026);
  });

  it("returns the full-year ISO fallback date range", () => {
    expect(getDefaultWrappedDateRange(2026)).toEqual({
      from: "2026-01-01",
      to: "2026-12-31",
    });
  });

  it("formats ISO dates in UTC without timezone shift", () => {
    expect(formatDate("2026-01-01")).toBe("1 Jan 2026");
  });

  it("formats sport keys into readable clubhouse labels", () => {
    expect(formatSportLabel("pickle-ball")).toBe("Pickleball");
    expect(formatSportLabel("volleyball")).toBe("Volleyball");
    expect(formatSportLabel("touch-rugby")).toBe("Touch Rugby");
    expect(formatSportLabel("   ")).toBe("Social Sport");
  });

  it("assigns organiser archetypes from clubhouse stats", () => {
    expect(getOrganiserArchetype(mockWrappedData).title).toBe("Sellout Captain");
    expect(
      getOrganiserArchetype({
        ...mockWrappedData,
        soldOutEvents: 0,
        longestStreakWeeks: 12,
      }).title
    ).toBe("Iron Streak");
    expect(
      getOrganiserArchetype({
        ...mockWrappedData,
        soldOutEvents: 0,
        longestStreakWeeks: 2,
        repeatAttendeeRate: 20,
        favoriteTimeSlot: "Morning",
      }).title
    ).toBe("Dawn Patrol");
  });
});
