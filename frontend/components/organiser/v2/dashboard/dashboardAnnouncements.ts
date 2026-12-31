/**
 * SPORTSHUB → organiser announcements for the v2 dashboard.
 * Edit this list to ship Wrapped, release posts, or campaign highlights without touching layout code.
 */
export type DashboardAnnouncement = {
  id: string;
  label: string;
  href: string;
  /** Optional supporting line under the label */
  description?: string;
  /** Open in a new tab (external release posts, docs, etc.) */
  external?: boolean;
  /** Compact mono tag: Feature, Wrapped, Release, etc. */
  tag: string;
};

export const DASHBOARD_ANNOUNCEMENTS: DashboardAnnouncement[] = [
  {
    id: "wrapped-2026",
    tag: "Wrapped",
    label: "Your 2026 Wrapped",
    description: "Year in review from SPORTSHUB",
    href: "/organiser/wrapped/2026",
  },
  {
    id: "recurring-events",
    tag: "Feature",
    label: "Recurring events",
    description: "Choose your own dates, and add, move or cancel one date",
    href: "/organiser/v2/event/recurring-events",
  },
  {
    id: "promotions",
    tag: "Feature",
    label: "Promotions",
    description: "Add group deals and early bird discounts to ticket types",
    href: "https://www.sportshub.net.au/blogs/features/promotions",
    external: true,
  },
  {
    id: "booking-approval",
    tag: "Feature",
    label: "Booking approval",
    description: "Review and approve bookings before tickets are issued",
    href: "https://www.sportshub.net.au/blogs/features/booking-approval",
    external: true,
  },
];
