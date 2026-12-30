import { Timestamp } from "firebase/firestore";
import { Branded } from "@/interfaces";
import { EmptyEventData, EventId, NewEventData } from "@/interfaces/EventTypes";

export type RecurrenceTemplateId = Branded<string, "RecurrenceTemplateId">;

export enum Frequency {
  WEEKLY = "WEEKLY",
  FORTNIGHTLY = "FORTNIGHTLY",
  MONTHLY = "MONTHLY",
}

/**
 * A reserved slot entry for recurring events.
 * Allows organisers to pre-reserve spots for specific email addresses.
 * These will be added as actual attendees in the manage attendees list.
 */
export interface ReservedSlot {
  email: string;
  name: string; // Attendee name
  slots: number; // Number of tickets reserved for this email
}

export interface RecurrenceData {
  frequency: Frequency;
  recurrenceAmount: number;
  createDaysBefore: number;
  recurrenceEnabled: boolean;
  allRecurrences: Timestamp[];
  pastRecurrences: Record<string, EventId>;
  reservedSlots?: ReservedSlot[];
}

export interface RecurrenceTemplate {
  recurrenceTemplateId: RecurrenceTemplateId;
  eventData: NewEventData;
  recurrenceData: RecurrenceData;
  schedule?: RecurrenceSchedule;
}

export interface NewRecurrenceData extends RecurrenceData {}

export enum RecurrenceDateStatus {
  SCHEDULED = "SCHEDULED",
  CREATED = "CREATED",
  CANCELLED = "CANCELLED",
}

/**
 * A local date in the series time zone, formatted as YYYY-MM-DD.
 */
export type RecurrenceDateKey = string;

export interface RecurrenceDate {
  status: RecurrenceDateStatus;
  /**
   * Set for a created date. A cancelled date keeps the event ID of its deleted session, if it had one.
   */
  eventId?: EventId | null;
}

/**
 * The pattern the organiser last used to fill in dates. Only the editor reads it; the backend never
 * creates dates from it.
 */
export interface RecurrencePattern {
  frequency: Frequency;
  startDate: RecurrenceDateKey;
  endDate: RecurrenceDateKey;
}

/**
 * The dates of a series. Each session starts at `startTime` on its date in `timeZone`.
 */
export interface RecurrenceSchedule {
  dates: Record<RecurrenceDateKey, RecurrenceDate>;
  /** Local time in HH:mm or HH:mm:ss. New edits use HH:mm. */
  startTime: string;
  /**
   * IANA time zone ID, for example Australia/Sydney.
   */
  timeZone: string;
  createDaysBefore: number;
  reservedSlots: ReservedSlot[];
  /**
   * Increases on every write, so a save based on an older read can be rejected.
   */
  version: number;
  lastPattern?: RecurrencePattern | null;
}

export interface RecurringEventsData {
  eventDataTemplate: NewEventData;
  recurrenceData: NewRecurrenceData;
}

/**
 * The dates that the organiser added to, or removed from, the pattern of a new series.
 */
export interface SeriesDateChanges {
  added: RecurrenceDateKey[];
  removed: RecurrenceDateKey[];
}

export interface NewRecurrenceFormData {
  /**
   * The frequency at which the event will recur.
   */
  frequency: Frequency;
  /**
   * The amount of times the recurrence should be performed. Should be upper-bounded by MAX_RECURRENCE_AMOUNT.
   */
  recurrenceAmount: number;
  /**
   * The number of days the event should be created before scheduled recurrence date.
   */
  createDaysBefore: number;
  /**
   * If recurrence is enabled for this event.
   */
  recurrenceEnabled: boolean;
  /**
   * List of reserved slots for specific email addresses.
   * These emails will have spots automatically reserved in each recurring event.
   * Optional - defaults to empty array for backward compatibility.
   */
  reservedSlots?: ReservedSlot[];
  dateChanges?: SeriesDateChanges;
}

export const DEFAULT_RECURRENCE_FORM_DATA: NewRecurrenceFormData = {
  frequency: Frequency.WEEKLY,
  recurrenceAmount: 1,
  createDaysBefore: 1,
  recurrenceEnabled: false,
  reservedSlots: [],
};

export const EMPTY_RECURRENCE_TEMPLATE: RecurrenceTemplate = {
  recurrenceTemplateId: "" as RecurrenceTemplateId,
  eventData: EmptyEventData,
  recurrenceData: {
    ...DEFAULT_RECURRENCE_FORM_DATA,
    allRecurrences: [],
    pastRecurrences: {},
    reservedSlots: [],
  },
};
