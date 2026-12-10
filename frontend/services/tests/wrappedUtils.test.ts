import {
  getCurrentSydneyYear,
  getDefaultWrappedDateRange,
  MIN_WRAPPED_YEAR,
  parseWrappedYear,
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
});
