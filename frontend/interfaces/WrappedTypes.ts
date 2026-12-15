import { EventId } from "@/interfaces/EventTypes";
import { UserId } from "@/interfaces/UserTypes";

/**
 * Request to get Sportshub Wrapped data for an organiser.
 *
 * If wrappedId is provided, it will be verified against the stored data.
 * This is used for public share links where verification is required.
 * If wrappedId is null/undefined, no verification is performed (for organiser's own view).
 */
export type GetWrappedRequest = {
  organiserId: UserId;
  year: number;
  wrappedId?: string; // Optional - if provided, verifies the share link
};

/**
 * Response containing the Sportshub Wrapped data for an organiser.
 */
export type GetWrappedResponse = {
  sportshubWrappedData: SportshubWrapped;
};

export type SportBreakdown = {
  sport: string;
  eventCount: number;
};

export type WrappedEventSummary = {
  eventId: EventId;
  eventImage: string;
  name: string;
  attendance: number;
  revenue?: number; // in cents
};

// Shared responses omit organiser IDs, attendee lists, savings and financial fields.
export type SportshubWrapped = {
  organiserName: string;
  organiserId?: UserId;
  year: number;
  dateRange: {
    from: string; // ISO date
    to: string; // ISO date
  };

  eventsCreated: number;
  ticketsSold: number;
  totalSales?: number; // in cents
  totalEventViews: number;

  topRegularAttendees?: {
    name: string;
    email: string;
    attendanceCount: number;
  }[];

  mostPopularEvent: WrappedEventSummary;

  minutesSavedBookkeeping?: number;
  feesSavedVsEventbrite?: number; // in cents

  wrappedId?: string;

  // 2026+ clubhouse metrics (optional for compatibility with older cached documents)
  uniqueAttendees?: number | null;
  repeatAttendeeRate?: number | null; // 0-100 percentage of unique attendees who attended 2+ events
  soldOutEvents?: number | null;
  totalHoursHosted?: number | null;
  busiestMonth?: string | null;
  busiestMonthEvents?: number | null;
  favoriteDayOfWeek?: string | null;
  favoriteTimeSlot?: string | null;
  longestStreakWeeks?: number | null;
  sportsBreakdown?: SportBreakdown[] | null;
  topEvents?: WrappedEventSummary[] | null;
};

export const mockWrappedData = {
  organiserName: "Sydney Social Sports",
  organiserId: "1234567890" as UserId,
  year: 2026,
  dateRange: {
    from: "2026-01-01",
    to: "2026-12-10",
  },

  eventsCreated: 147,
  ticketsSold: 3842,
  totalSales: 9685000, // $96,850.00
  totalEventViews: 28450,

  topRegularAttendees: [
    { name: "Michael Chen", email: "michael.chen@example.com", attendanceCount: 42 },
    { name: "Sarah Williams", email: "sarah.williams@example.com", attendanceCount: 38 },
    { name: "James Park", email: "james.park@example.com", attendanceCount: 35 },
    { name: "Emily Rodriguez", email: "emily.rodriguez@example.com", attendanceCount: 31 },
    { name: "David Kim", email: "david.kim@example.com", attendanceCount: 28 },
    { name: "Priya Patel", email: "priya.patel@example.com", attendanceCount: 25 },
    { name: "Liam Taylor", email: "liam.taylor@example.com", attendanceCount: 23 },
    { name: "Chloe Nguyen", email: "chloe.nguyen@example.com", attendanceCount: 20 },
    { name: "Noah Thompson", email: "noah.thompson@example.com", attendanceCount: 18 },
    { name: "Hannah Lee", email: "hannah.lee@example.com", attendanceCount: 16 },
  ],

  mostPopularEvent: {
    eventImage:
      "https://firebasestorage.googleapis.com/v0/b/socialsports-44162.appspot.com/o/users%2Fc5vFAZ3NlSXVuHGrwlkCjJr3RXX2%2FeventThumbnails%2F0e4265ae-9387-4455-a757-c14cddd41454_1757329424559?alt=media&token=41987621-2527-4cc0-bd4b-65647530788b",
    eventId: "cr52yV7whtZnyAzVjTCF" as EventId,
    name: "Summer Beach Volleyball Championship",
    attendance: 256,
    revenue: 1280000, // $12,800.00
  },

  minutesSavedBookkeeping: 4320, // 72 hours
  feesSavedVsEventbrite: 484250, // $4,842.50

  wrappedId: "1234567890",

  uniqueAttendees: 412,
  repeatAttendeeRate: 64,
  soldOutEvents: 29,
  totalHoursHosted: 312,
  busiestMonth: "October",
  busiestMonthEvents: 19,
  favoriteDayOfWeek: "Thursday",
  favoriteTimeSlot: "Evening",
  longestStreakWeeks: 18,
  sportsBreakdown: [
    { sport: "volleyball", eventCount: 84 },
    { sport: "badminton", eventCount: 41 },
    { sport: "pickle-ball", eventCount: 22 },
  ],
  topEvents: [
    {
      eventImage:
        "https://firebasestorage.googleapis.com/v0/b/socialsports-44162.appspot.com/o/users%2Fc5vFAZ3NlSXVuHGrwlkCjJr3RXX2%2FeventThumbnails%2F0e4265ae-9387-4455-a757-c14cddd41454_1757329424559?alt=media&token=41987621-2527-4cc0-bd4b-65647530788b",
      eventId: "cr52yV7whtZnyAzVjTCF" as EventId,
      name: "Summer Beach Volleyball Championship",
      attendance: 256,
      revenue: 1280000,
    },
    {
      eventImage: "",
      eventId: "evt-top-2" as EventId,
      name: "Thursday Night Indoor Volleyball",
      attendance: 214,
      revenue: 960000,
    },
    {
      eventImage: "",
      eventId: "evt-top-3" as EventId,
      name: "Sunday Social Badminton Open",
      attendance: 189,
      revenue: 745000,
    },
    {
      eventImage: "",
      eventId: "evt-top-4" as EventId,
      name: "Spring Pickleball Mixers",
      attendance: 162,
      revenue: 580000,
    },
    {
      eventImage: "",
      eventId: "evt-top-5" as EventId,
      name: "Harbourside Mixed 6s Classic",
      attendance: 141,
      revenue: 490000,
    },
  ],
} satisfies SportshubWrapped;
