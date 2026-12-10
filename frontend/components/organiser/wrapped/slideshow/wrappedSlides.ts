import { SportshubWrapped } from "@/interfaces/WrappedTypes";

export type WrappedSlideId =
  | "intro"
  | "events"
  | "crowd"
  | "rhythm"
  | "sports"
  | "biggest-hit"
  | "mvps"
  | "persona"
  | "box-office"
  | "savings"
  | "summary";

export type WrappedSlideTheme = "stadium" | "chalk" | "yellow" | "hardcourt" | "white" | "coral" | "podium" | "sky" | "turf";

export interface WrappedSlideDefinition {
  id: WrappedSlideId;
  kicker: string;
  theme: WrappedSlideTheme;
}

export const SLIDE_DURATION_MS = 8000;

export function hasPositiveValue(value: number | null | undefined): value is number {
  return typeof value === "number" && value > 0;
}

export function buildWrappedSlides(data: SportshubWrapped): WrappedSlideDefinition[] {
  const slides: WrappedSlideDefinition[] = [{ id: "intro", kicker: "Season Pass", theme: "stadium" }];

  if (hasPositiveValue(data.eventsCreated)) {
    slides.push({ id: "events", kicker: "On Court", theme: "chalk" });
  }

  if (hasPositiveValue(data.ticketsSold)) {
    slides.push({ id: "crowd", kicker: "The Crowd", theme: "yellow" });
  }

  const hasRhythm =
    Boolean(data.busiestMonth) ||
    Boolean(data.favoriteDayOfWeek) ||
    Boolean(data.favoriteTimeSlot) ||
    (hasPositiveValue(data.longestStreakWeeks) && data.longestStreakWeeks >= 2);
  if (hasRhythm) {
    slides.push({ id: "rhythm", kicker: "Prime Time", theme: "hardcourt" });
  }

  if (data.sportsBreakdown && data.sportsBreakdown.length > 0) {
    slides.push({ id: "sports", kicker: "Sports Mix", theme: "white" });
  }

  if (data.mostPopularEvent && data.mostPopularEvent.eventId) {
    slides.push({ id: "biggest-hit", kicker: "Match of the Year", theme: "coral" });
  }

  if (data.topRegularAttendees && data.topRegularAttendees.length > 0) {
    slides.push({ id: "mvps", kicker: "The Podium", theme: "podium" });
  }

  if (hasPositiveValue(data.eventsCreated) || hasPositiveValue(data.ticketsSold)) {
    slides.push({ id: "persona", kicker: "Your Persona", theme: "yellow" });
  }

  if (hasPositiveValue(data.totalSales) || hasPositiveValue(data.totalEventViews)) {
    slides.push({
      id: "box-office",
      kicker: hasPositiveValue(data.totalSales) ? "Box Office" : "Total Reach",
      theme: "sky",
    });
  }

  if (hasPositiveValue(data.minutesSavedBookkeeping) || hasPositiveValue(data.feesSavedVsEventbrite)) {
    slides.push({ id: "savings", kicker: "Smart Savings", theme: "turf" });
  }

  slides.push({ id: "summary", kicker: "Season Ticket", theme: "stadium" });

  return slides;
}

export interface SlideThemePalette {
  stageBg: string;
  textPrimary: string;
  textSecondary: string;
  textMuted: string;
  chromeText: string;
  chromeBg: string;
  chromeBorder: string;
  progressTrack: string;
  progressFill: string;
  lineStroke: string;
  accentGlow: string;
}

export const SLIDE_THEME_PALETTES: Record<WrappedSlideTheme, SlideThemePalette> = {
  stadium: {
    stageBg: "bg-[#0B0D14]",
    textPrimary: "text-white",
    textSecondary: "text-white/80",
    textMuted: "text-white/55",
    chromeText: "text-white",
    chromeBg: "bg-white/10 hover:bg-white/20",
    chromeBorder: "border-white/20",
    progressTrack: "bg-white/20",
    progressFill: "bg-[#F2B705]",
    lineStroke: "rgba(255, 255, 255, 0.14)",
    accentGlow: "rgba(0, 87, 255, 0.28)",
  },
  chalk: {
    stageBg: "bg-[#FFF9EB]",
    textPrimary: "text-[#0A0A0A]",
    textSecondary: "text-[#3F3A30]",
    textMuted: "text-[#787163]",
    chromeText: "text-[#0A0A0A]",
    chromeBg: "bg-[#0A0A0A]/5 hover:bg-[#0A0A0A]/10",
    chromeBorder: "border-[#0A0A0A]/15",
    progressTrack: "bg-[#0A0A0A]/15",
    progressFill: "bg-[#FF4D2A]",
    lineStroke: "rgba(255, 77, 42, 0.16)",
    accentGlow: "rgba(242, 183, 5, 0.25)",
  },
  yellow: {
    stageBg: "bg-[#F2B705]",
    textPrimary: "text-[#0A0A0A]",
    textSecondary: "text-[#0A0A0A]/85",
    textMuted: "text-[#0A0A0A]/60",
    chromeText: "text-[#0A0A0A]",
    chromeBg: "bg-[#0A0A0A]/10 hover:bg-[#0A0A0A]/20",
    chromeBorder: "border-[#0A0A0A]/20",
    progressTrack: "bg-[#0A0A0A]/20",
    progressFill: "bg-[#0A0A0A]",
    lineStroke: "rgba(10, 10, 10, 0.16)",
    accentGlow: "rgba(255, 255, 255, 0.35)",
  },
  hardcourt: {
    stageBg: "bg-[#0052E0]",
    textPrimary: "text-white",
    textSecondary: "text-white/85",
    textMuted: "text-white/60",
    chromeText: "text-white",
    chromeBg: "bg-white/15 hover:bg-white/25",
    chromeBorder: "border-white/25",
    progressTrack: "bg-white/25",
    progressFill: "bg-[#F2B705]",
    lineStroke: "rgba(255, 255, 255, 0.2)",
    accentGlow: "rgba(14, 165, 233, 0.35)",
  },
  white: {
    stageBg: "bg-[#FFFFFF]",
    textPrimary: "text-[#0A0A0A]",
    textSecondary: "text-[#404040]",
    textMuted: "text-[#737373]",
    chromeText: "text-[#0A0A0A]",
    chromeBg: "bg-[#0A0A0A]/5 hover:bg-[#0A0A0A]/10",
    chromeBorder: "border-[#E0E0E0]",
    progressTrack: "bg-[#0A0A0A]/15",
    progressFill: "bg-[#0052E0]",
    lineStroke: "rgba(0, 82, 224, 0.12)",
    accentGlow: "rgba(242, 183, 5, 0.18)",
  },
  coral: {
    stageBg: "bg-[#E84321]",
    textPrimary: "text-white",
    textSecondary: "text-white/85",
    textMuted: "text-white/65",
    chromeText: "text-white",
    chromeBg: "bg-black/15 hover:bg-black/25",
    chromeBorder: "border-white/25",
    progressTrack: "bg-white/30",
    progressFill: "bg-[#FFF9EB]",
    lineStroke: "rgba(255, 249, 235, 0.22)",
    accentGlow: "rgba(242, 183, 5, 0.3)",
  },
  podium: {
    stageBg: "bg-[#0E1320]",
    textPrimary: "text-white",
    textSecondary: "text-white/80",
    textMuted: "text-white/55",
    chromeText: "text-white",
    chromeBg: "bg-white/10 hover:bg-white/20",
    chromeBorder: "border-white/20",
    progressTrack: "bg-white/20",
    progressFill: "bg-[#F2B705]",
    lineStroke: "rgba(242, 183, 5, 0.18)",
    accentGlow: "rgba(242, 183, 5, 0.22)",
  },
  sky: {
    stageBg: "bg-[#0284C7]",
    textPrimary: "text-white",
    textSecondary: "text-white/85",
    textMuted: "text-white/65",
    chromeText: "text-white",
    chromeBg: "bg-white/15 hover:bg-white/25",
    chromeBorder: "border-white/25",
    progressTrack: "bg-white/25",
    progressFill: "bg-[#F2B705]",
    lineStroke: "rgba(255, 255, 255, 0.2)",
    accentGlow: "rgba(242, 183, 5, 0.24)",
  },
  turf: {
    stageBg: "bg-[#009952]",
    textPrimary: "text-white",
    textSecondary: "text-white/85",
    textMuted: "text-white/65",
    chromeText: "text-white",
    chromeBg: "bg-black/15 hover:bg-black/25",
    chromeBorder: "border-white/25",
    progressTrack: "bg-white/30",
    progressFill: "bg-[#F2B705]",
    lineStroke: "rgba(255, 255, 255, 0.2)",
    accentGlow: "rgba(242, 183, 5, 0.22)",
  },
};
