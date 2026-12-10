import { SportshubWrapped } from "@/interfaces/WrappedTypes";

/**
 * Format cents to AUD currency string
 */
export function formatCurrency(cents: number): string {
  const dollars = cents / 100;
  return new Intl.NumberFormat("en-AU", {
    style: "currency",
    currency: "AUD",
    minimumFractionDigits: 0,
    maximumFractionDigits: 0,
  }).format(dollars);
}

/**
 * Format cents to AUD with decimals
 */
export function formatCurrencyWithCents(cents: number): string {
  const dollars = cents / 100;
  return new Intl.NumberFormat("en-AU", {
    style: "currency",
    currency: "AUD",
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  }).format(dollars);
}

/**
 * Format ISO date to readable string without local-timezone date drift
 */
export function formatDate(isoDate: string): string {
  const date = new Date(isoDate);
  return new Intl.DateTimeFormat("en-AU", {
    day: "numeric",
    month: "short",
    year: "numeric",
    timeZone: "UTC",
  }).format(date);
}

/**
 * Format minutes to hours and minutes
 */
export function formatMinutesToTime(minutes: number): string {
  if (minutes < 60) {
    return `${minutes} minutes`;
  }
  const hours = Math.floor(minutes / 60);
  const remainingMinutes = minutes % 60;
  if (remainingMinutes === 0) {
    return `${hours} hour${hours > 1 ? "s" : ""}`;
  }
  return `${hours}h ${remainingMinutes}m`;
}

/**
 * Format large numbers with commas
 */
export function formatNumber(num: number): string {
  return new Intl.NumberFormat("en-AU").format(num);
}

export const MIN_WRAPPED_YEAR = 2020;
export const WRAPPED_SLIDESHOW_MIN_YEAR = 2026;

export function usesWrappedSlideshow(year: number): boolean {
  return year >= WRAPPED_SLIDESHOW_MIN_YEAR;
}

export function getCurrentSydneyYear(now: Date = new Date()): number {
  return Number(
    new Intl.DateTimeFormat("en-AU", {
      timeZone: "Australia/Sydney",
      year: "numeric",
    }).format(now)
  );
}

export function parseWrappedYear(
  rawYear: string | undefined,
  maxYear: number = getCurrentSydneyYear()
): number | null {
  if (!rawYear || !/^\d{4}$/.test(rawYear)) {
    return null;
  }

  const year = Number(rawYear);
  if (year < MIN_WRAPPED_YEAR || year > maxYear) {
    return null;
  }

  return year;
}

export function getDefaultWrappedDateRange(year: number): { from: string; to: string } {
  return {
    from: `${year}-01-01`,
    to: `${year}-12-31`,
  };
}

const SPORT_LABELS: Record<string, string> = {
  volleyball: "Volleyball",
  badminton: "Badminton",
  "pickle-ball": "Pickleball",
  pickleball: "Pickleball",
  cricket: "Cricket",
  baseball: "Baseball",
  basketball: "Basketball",
  soccer: "Soccer",
  football: "Football",
  tennis: "Tennis",
  oztag: "Oztag",
  netball: "Netball",
  futsal: "Futsal",
  running: "Running",
};

export function formatSportLabel(sport: string): string {
  const normalized = sport.trim().toLowerCase();
  if (!normalized) {
    return "Social Sport";
  }
  if (SPORT_LABELS[normalized]) {
    return SPORT_LABELS[normalized];
  }
  return normalized
    .split(/[-_\s]+/)
    .filter(Boolean)
    .map((part) => part.charAt(0).toUpperCase() + part.slice(1))
    .join(" ");
}

export type OrganiserArchetype = {
  code: string;
  title: string;
  subtitle: string;
};

export function getOrganiserArchetype(data: SportshubWrapped): OrganiserArchetype {
  const soldOut = data.soldOutEvents ?? 0;
  const streak = data.longestStreakWeeks ?? 0;
  const repeatRate = data.repeatAttendeeRate ?? 0;
  const uniquePlayers = data.uniqueAttendees ?? 0;
  const slot = data.favoriteTimeSlot ?? "";
  const day = data.favoriteDayOfWeek ?? "";

  if (soldOut >= 5) {
    return {
      code: "FULL HOUSE",
      title: "Sellout Captain",
      subtitle: "Full courts, high demand, zero spare spots.",
    };
  }
  if (streak >= 10) {
    return {
      code: "ALL SEASON",
      title: "Iron Streak",
      subtitle: "Week after week, you kept the clubhouse open.",
    };
  }
  if (repeatRate >= 50 && uniquePlayers >= 10) {
    return {
      code: "REGULARS",
      title: "Clubhouse Magnet",
      subtitle: "Players came once and made your sessions a habit.",
    };
  }
  if (slot === "Morning") {
    return {
      code: "EARLY WHISTLE",
      title: "Dawn Patrol",
      subtitle: "First on court while the rest of the city slept.",
    };
  }
  if (slot === "Night") {
    return {
      code: "FLOODLIGHTS",
      title: "Night Owl Host",
      subtitle: "Your best rallies happened under the lights.",
    };
  }
  if (day === "Saturday" || day === "Sunday") {
    return {
      code: "MATCH DAY",
      title: "Weekend Anchor",
      subtitle: "You turned weekends into reliable game days.",
    };
  }
  if (data.eventsCreated >= 20) {
    return {
      code: "FIXTURE PRO",
      title: "Season Architect",
      subtitle: "A full calendar built from the ground up.",
    };
  }
  return {
    code: "CLUBHOUSE",
    title: "Community Starter",
    subtitle: "Every strong local club starts with the first whistle.",
  };
}
