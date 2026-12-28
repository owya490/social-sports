"use client";

import {
  DEFAULT_SEARCH,
  DEFAULT_SORT_BY_CATEGORY,
  SortByCategory,
} from "@/components/Filter/OrganiserFilterDialog";
import { TimeSegment } from "@/components/organiser/v2/events/useOrganiserEventFilters";
import { EventId } from "@/interfaces/EventTypes";
import { RecurrenceTemplate } from "@/interfaces/RecurringEventTypes";
import { getRecurrenceOverview } from "@/services/src/recurringEvents/recurringEventsService";
import { useCallback, useMemo, useState } from "react";

function filterTemplatesBySearch(templates: RecurrenceTemplate[], searchValue: string): RecurrenceTemplate[] {
  if (searchValue === DEFAULT_SEARCH) {
    return templates;
  }
  const query = searchValue.toLowerCase();
  return templates.filter((template) => {
    const { name, location, sport } = template.eventData;
    return (
      name.toLowerCase().includes(query) ||
      location.toLowerCase().includes(query) ||
      sport.toLowerCase().includes(query)
    );
  });
}

export function filterAndSortRecurringTemplates(
  templates: RecurrenceTemplate[],
  search: string,
  timeSegment: TimeSegment,
  sortByCategory: SortByCategory,
  sessionStarts?: ReadonlyMap<EventId, Date>
): RecurrenceTemplate[] {
  const now = Date.now();
  const sortDates = new Map<RecurrenceTemplate, number | undefined>();
  const list = filterTemplatesBySearch(templates, search).filter((template) => {
    const { status, upcoming, latest } = getRecurrenceOverview(template, now, sessionStarts);
    sortDates.set(template, (timeSegment === "past" ? latest : upcoming[0])?.getTime());
    if (timeSegment === "upcoming") return status !== "Updating" && status !== "Ended";
    if (timeSegment === "past") return status === "Ended";
    return true;
  });
  switch (sortByCategory) {
    case SortByCategory.HOT:
      list.sort((a, b) => {
        const accessCountDiff = b.eventData.accessCount - a.eventData.accessCount;
        const ticketsSoldDiff =
          b.eventData.capacity -
          b.eventData.vacancy -
          (a.eventData.capacity - a.eventData.vacancy);
        const aPct = (a.eventData.capacity - a.eventData.vacancy) / a.eventData.capacity;
        const bPct = (b.eventData.capacity - b.eventData.vacancy) / b.eventData.capacity;
        return accessCountDiff + ticketsSoldDiff + (bPct - aPct);
      });
      break;
    case SortByCategory.TOP_RATED:
      return list.sort((a, b) => b.eventData.accessCount - a.eventData.accessCount);
    case SortByCategory.PRICE_ASCENDING:
      list.sort((a, b) => a.eventData.price - b.eventData.price);
      break;
    case SortByCategory.PRICE_DESCENDING:
      list.sort((a, b) => b.eventData.price - a.eventData.price);
      break;
    case SortByCategory.DATE_ASCENDING:
    case SortByCategory.DATE_DESCENDING: {
      const direction = sortByCategory === SortByCategory.DATE_ASCENDING ? 1 : -1;
      list.sort((a, b) => {
        const aDate = sortDates.get(a);
        const bDate = sortDates.get(b);
        if (aDate === bDate) return 0;
        if (aDate === undefined) return 1;
        if (bDate === undefined) return -1;
        return (aDate - bDate) * direction;
      });
      break;
    }
    default:
      break;
  }
  return list;
}

export function useOrganiserRecurringFilters(
  allTemplates: RecurrenceTemplate[],
  sessionStarts?: ReadonlyMap<EventId, Date>
) {
  const [sortBy, setSortBy] = useState<SortByCategory>(DEFAULT_SORT_BY_CATEGORY);
  const [search, setSearch] = useState(DEFAULT_SEARCH);
  const [timeSegment, setTimeSegment] = useState<TimeSegment>("all");

  const clearAll = useCallback(() => {
    setSortBy(DEFAULT_SORT_BY_CATEGORY);
    setSearch(DEFAULT_SEARCH);
    setTimeSegment("all");
  }, []);

  const filteredTemplates = useMemo(
    () => filterAndSortRecurringTemplates(allTemplates, search, timeSegment, sortBy, sessionStarts),
    [allTemplates, search, timeSegment, sortBy, sessionStarts]
  );

  const handleTimeSegmentChange = useCallback((segment: TimeSegment) => {
    setTimeSegment(segment);
  }, []);

  return {
    sortBy,
    setSortBy,
    search,
    setSearch,
    timeSegment,
    handleTimeSegmentChange,
    filteredTemplates,
    clearAll,
  };
}
