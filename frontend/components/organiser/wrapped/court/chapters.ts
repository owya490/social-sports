import type { SportshubWrapped } from "@/interfaces/WrappedTypes";
import {
  formatCurrency,
  formatMinutesToTime,
  formatNumber,
  formatSportLabel,
} from "@/services/src/wrapped/wrappedUtils";

export type Mode = "private" | "public";
export type Scene = "cover" | "serve" | "tickets" | "regulars" | "players" | "hours" | "event" | "events" | "finish";
export interface Chapter {
  scene: Scene;
  title: string;
  value?: string;
  label?: string;
  detail?: string;
  facts?: [string, string][];
  ranking?: { name: string; count: number }[];
  events?: { name: string; views: number; sales?: number }[];
  rate?: number;
  image?: string;
}

const positive = (value?: number | null): value is number =>
  typeof value === "number" && Number.isFinite(value) && value > 0;
const amount = (n: number, unit: string) => formatNumber(n) + " " + unit + (n === 1 ? "" : "s");

export function buildChapters(d: SportshubWrapped, mode: Mode): Chapter[] {
  const personal = mode === "private";
  const chapters: Chapter[] = [{ scene: "cover", title: "Wrapped" }];
  const {
    eventsCreated: events,
    ticketsSold: tickets,
    totalHoursHosted: hours,
    soldOutEvents: sold,
    uniqueAttendees: people,
    repeatAttendeeRate: rate,
  } = d;
  if (positive(events)) {
    const peak = d.busiestMonthEvents;
    const sports = (d.sportsBreakdown ?? [])
      .filter((row) => positive(row.eventCount))
      .slice(0, 3)
      .map((row) => ({ name: formatSportLabel(row.sport), count: row.eventCount }));
    const sport = sports[0];
    chapters.push({
      scene: "serve",
      title: "Your events",
      value: formatNumber(events),
      label: events === 1 ? "session hosted" : "sessions hosted",
      ranking: sports.length > 1 ? sports : undefined,
      detail:
        d.busiestMonth && positive(peak)
          ? `${d.busiestMonth} was your busiest month, with ${amount(peak, "session")}.`
          : sport && sports.length === 1
            ? `You hosted ${amount(sport.count, "session")} of ${sport.name}.`
            : undefined,
    });
  }
  if (positive(tickets)) {
    const facts: [string, string][] = [];
    if (positive(events)) facts.push(["Tickets per session", formatNumber(Math.round((10 * tickets) / events) / 10)]);
    if (positive(d.totalEventViews)) facts.push(["Event page views", formatNumber(d.totalEventViews)]);
    chapters.push({
      scene: "tickets",
      title: "Bookings",
      value: formatNumber(tickets),
      label: tickets === 1 ? "ticket booked" : "tickets booked",
      facts,
    });
  }
  // The service counts tickets per booking email. A group order can include several people.
  const ranking = personal
    ? (d.topRegularAttendees ?? [])
        .filter((row) => positive(row.attendanceCount))
        .slice(0, 10)
        .map((row) => ({ name: row.name || "Guest", count: row.attendanceCount }))
    : [];
  if (ranking.length) {
    const leader = ranking[0];
    chapters.push({
      scene: "regulars",
      title: "Top attendees",
      value: formatNumber(leader.count),
      label: leader.count === 1 ? "ticket" : "tickets",
      ranking,
      detail:
        ranking[1]?.count === leader.count
          ? "A tie for the most tickets booked."
          : `${leader.name} booked the most tickets this year.`,
    });
  }
  if (positive(people)) {
    const hasRate = typeof rate === "number" && rate >= 0 && rate <= 100;
    chapters.push({
      scene: "players",
      title: "Your crowd",
      value: formatNumber(people),
      label: people === 1 ? "person made a booking" : "people made bookings",
      rate: hasRate ? rate : undefined,
      detail: hasRate ? undefined : "Each booking email counts once, even if it appears at several events.",
    });
  }
  const savings: [string, string][] = [];
  if (personal && positive(d.feesSavedVsEventbrite))
    savings.push(["Estimated fees saved", formatCurrency(d.feesSavedVsEventbrite)]);
  if (personal && positive(d.minutesSavedBookkeeping))
    savings.push(["Estimated time saved", formatMinutesToTime(d.minutesSavedBookkeeping)]);
  if (positive(hours)) savings.push([hours === 1 ? "Hour of play" : "Hours of play", formatNumber(hours)]);
  if (savings.length) {
    const [[label, value], ...facts] = savings;
    chapters.push({
      scene: "hours",
      title: personal && positive(d.feesSavedVsEventbrite) ? "Compared with Eventbrite" : "Behind the scenes",
      value,
      label,
      facts,
    });
  }
  // The service ranks events by net sales and stores page views in the attendance field.
  const event = d.mostPopularEvent;
  if (event?.eventId && event.name) {
    const revenue = event.revenue;
    const showSales = personal && positive(revenue);
    const views = positive(event.attendance);
    chapters.push({
      scene: "event",
      title: "Event of the year",
      value: showSales ? formatCurrency(revenue) : views ? formatNumber(event.attendance) : undefined,
      label: event.name,
      detail: showSales
        ? "Your highest sales for a single event."
        : views
          ? "Event page views"
          : "A highlight of your year.",
      image: event.eventImage,
    });
  }
  const topEvents = (d.topEvents ?? [])
    .filter((row) => row.eventId && row.name)
    .slice(0, 5)
    .map((row) => ({
      name: row.name,
      views: row.attendance,
      ...(personal ? { sales: row.revenue } : {}),
    }));
  if (topEvents.length) {
    chapters.push({ scene: "events", title: "Top events", events: topEvents });
  }
  const facts: [string, string][] = [];
  if (positive(sold) && positive(events) && sold <= events)
    facts.push(["Share of sessions", Math.round((sold / events) * 100) + "%"]);
  if (personal && positive(d.totalSales)) facts.push(["Total sales", formatCurrency(d.totalSales)]);
  chapters.push({
    scene: "finish",
    title: "Year in review",
    value: positive(sold) ? formatNumber(sold) : "Thank you",
    label: positive(sold) ? (sold === 1 ? "sold-out session" : "sold-out sessions") : undefined,
    detail: positive(sold)
      ? `Thanks for organising${d.organiserName ? ", " + d.organiserName : ""}.`
      : "Thanks for organising this year’s events.",
    facts,
  });
  return chapters;
}
