export const RECURRING_HUB_SECTIONS = ["Details", "Sessions", "Recurrence", "Settings"] as const;

export type RecurringHubSection = (typeof RECURRING_HUB_SECTIONS)[number];

export type RecurringSeriesStatus = "active" | "inactive" | "unavailable";
