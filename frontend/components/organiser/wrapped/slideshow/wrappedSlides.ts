import { SportshubWrapped } from "@/interfaces/WrappedTypes";

export type WrappedSlideId =
  | "intro"
  | "events"
  | "crowd"
  | "rhythm"
  | "sports"
  | "biggest-hit"
  | "top-events"
  | "mvps"
  | "box-office"
  | "fees-saved"
  | "time-saved"
  | "summary";

export type WrappedSlideTheme = "stadium" | "chalk" | "yellow" | "hardcourt" | "white" | "coral" | "podium" | "sky" | "turf";

export interface WrappedSlideDefinition {
  id: WrappedSlideId;
  kicker: string;
  theme: WrappedSlideTheme;
}

export function hasPositiveValue(value: number | null | undefined): value is number {
  return typeof value === "number" && value > 0;
}

export function buildWrappedSlides(data: SportshubWrapped): WrappedSlideDefinition[] {
  const slides: WrappedSlideDefinition[] = [{ id: "intro", kicker: "Wrapped", theme: "stadium" }];

  if (hasPositiveValue(data.eventsCreated)) {
    slides.push({ id: "events", kicker: "Sessions", theme: "chalk" });
  }

  if (hasPositiveValue(data.ticketsSold)) {
    slides.push({ id: "crowd", kicker: "Attendance", theme: "yellow" });
  }

  const hasRhythm = hasPositiveValue(data.totalEventViews) || Boolean(data.busiestMonth);
  if (hasRhythm) {
    slides.push({
      id: "rhythm",
      kicker: hasPositiveValue(data.totalEventViews) ? "Event Views" : "Peak Month",
      theme: "hardcourt",
    });
  }

  if (data.sportsBreakdown && data.sportsBreakdown.length > 0) {
    slides.push({ id: "sports", kicker: "Top Sport", theme: "white" });
  }

  if (data.mostPopularEvent && data.mostPopularEvent.eventId) {
    slides.push({ id: "biggest-hit", kicker: "Event of the Year", theme: "coral" });
  }

  if (data.topEvents && data.topEvents.length > 1) {
    slides.push({ id: "top-events", kicker: "Top 5 Events", theme: "chalk" });
  }

  if (data.topRegularAttendees && data.topRegularAttendees.length > 0) {
    slides.push({ id: "mvps", kicker: "Top Regulars", theme: "podium" });
  }

  if (hasPositiveValue(data.totalSales)) {
    slides.push({
      id: "box-office",
      kicker: "Revenue",
      theme: "sky",
    });
  }

  if (hasPositiveValue(data.feesSavedVsEventbrite)) {
    slides.push({ id: "fees-saved", kicker: "Fees Saved", theme: "turf" });
  }

  if (hasPositiveValue(data.minutesSavedBookkeeping)) {
    slides.push({ id: "time-saved", kicker: "Bookkeeping", theme: "yellow" });
  }

  slides.push({ id: "summary", kicker: "Summary", theme: "stadium" });

  return slides;
}

export interface SlideThemePalette {
  stageBg: string;
  textPrimary: string;
}

export const SLIDE_THEME_PALETTES: Record<WrappedSlideTheme, SlideThemePalette> = {
  stadium: {
    stageBg: "bg-[#0B0D14]",
    textPrimary: "text-white",
  },
  chalk: {
    stageBg: "bg-[#FFF9EB]",
    textPrimary: "text-[#0A0A0A]",
  },
  yellow: {
    stageBg: "bg-[#F2B705]",
    textPrimary: "text-[#0A0A0A]",
  },
  hardcourt: {
    stageBg: "bg-[#0052E0]",
    textPrimary: "text-white",
  },
  white: {
    stageBg: "bg-[#FFFFFF]",
    textPrimary: "text-[#0A0A0A]",
  },
  coral: {
    stageBg: "bg-[#E84321]",
    textPrimary: "text-white",
  },
  podium: {
    stageBg: "bg-[#0E1320]",
    textPrimary: "text-white",
  },
  sky: {
    stageBg: "bg-[#0284C7]",
    textPrimary: "text-white",
  },
  turf: {
    stageBg: "bg-[#009952]",
    textPrimary: "text-white",
  },
};
