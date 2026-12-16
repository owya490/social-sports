"use client";

import { SportshubWrapped } from "@/interfaces/WrappedTypes";
import { getCurrentSydneyYear, getDefaultWrappedDateRange } from "@/services/src/wrapped/wrappedUtils";
import { EventsCreatedSection } from "./sections/EventsCreatedSection";
import { EventViewsSection } from "./sections/EventViewsSection";
import { FeesSavedSection } from "./sections/FeesSavedSection";
import { HeroSection } from "./sections/HeroSection";
import { MostPopularEventSection } from "./sections/MostPopularEventSection";
import { TicketsSoldSection } from "./sections/TicketsSoldSection";
import { TimeSavedSection } from "./sections/TimeSavedSection";
import { TopAttendeesSection } from "./sections/TopAttendeesSection";
import { TotalSalesSection } from "./sections/TotalSalesSection";

/**
 * Helper to check if a value is present and non-zero
 */
export const hasValue = (value: number | null | undefined): value is number => {
  return value !== null && value !== undefined && value > 0;
};

interface WrappedContentProps {
  data: SportshubWrapped;
  year?: number;
  footerSection: React.ReactNode;
  headerElements?: React.ReactNode;
  className?: string;
}

/**
 * Shared component for rendering wrapped content sections.
 * Used by both the organiser's private view and the public share view.
 */
export function WrappedContent({ data, year, footerSection, headerElements, className = "" }: WrappedContentProps) {
  const { topRegularAttendees } = data;
  const hasMostPopularEvent = data.mostPopularEvent && data.mostPopularEvent.eventId;
  const resolvedYear = data.year || year || getCurrentSydneyYear();

  return (
    <main id="wrapped-container" className={`bg-white ${className}`}>
      {headerElements}

      <HeroSection
        organiserName={data.organiserName || "Organiser"}
        year={resolvedYear}
        dateRange={data.dateRange || getDefaultWrappedDateRange(resolvedYear)}
      />

      {hasValue(data.eventsCreated) && <EventsCreatedSection eventsCreated={data.eventsCreated} />}

      {hasValue(data.ticketsSold) && <TicketsSoldSection ticketsSold={data.ticketsSold} />}

      {hasValue(data.totalSales) && <TotalSalesSection totalSales={data.totalSales} />}

      {hasValue(data.totalEventViews) && <EventViewsSection totalEventViews={data.totalEventViews} />}

      {topRegularAttendees && topRegularAttendees.length > 0 && (
        <TopAttendeesSection topRegularAttendees={topRegularAttendees} />
      )}

      {hasMostPopularEvent && <MostPopularEventSection mostPopularEvent={data.mostPopularEvent} />}

      {hasValue(data.minutesSavedBookkeeping) && (
        <TimeSavedSection minutesSavedBookkeeping={data.minutesSavedBookkeeping} />
      )}

      {hasValue(data.feesSavedVsEventbrite) && <FeesSavedSection feesSavedVsEventbrite={data.feesSavedVsEventbrite} />}

      {footerSection}
    </main>
  );
}
