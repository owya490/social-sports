export enum CollectionPaths {
  RecurrenceTemplates = "RecurringEvents",
}

export const RECURRING_EVENT_PATHS = [
  "RecurringEvents/Active/Public",
  "RecurringEvents/Active/Private",
  "RecurringEvents/InActive/Public",
  "RecurringEvents/InActive/Private",
];

export enum recurringEventsStatus {
  Active = "Active",
  Inactive = "InActive",
}

// The backend accepts up to 365. Four weeks keeps the list short enough to pick from on a phone.
export const MAX_CREATE_DAYS_BEFORE = 28;
