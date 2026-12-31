import { EmptyEventData } from "@/interfaces/EventTypes";
import { Timestamp } from "firebase/firestore";
import { getFeaturedEvent } from "./FeaturedEvent";

const next = { ...EmptyEventData, isActive: true, startDate: Timestamp.fromMillis(2000), accessCount: 10 };
const later = { ...next, startDate: Timestamp.fromMillis(3000), accessCount: 20 };

it("features the most viewed upcoming public event in the results", () => {
  const popular = { ...next, accessCount: 100 };
  const results = [
    next,
    later,
    { ...popular, isPrivate: true },
    { ...popular, isActive: false },
    { ...popular, startDate: Timestamp.fromMillis(500) },
  ];
  expect(getFeaturedEvent(results, 1000)).toBe(later);
  expect(getFeaturedEvent([next], 1000)).toBe(next);
  expect(getFeaturedEvent(results, 4000)).toBeUndefined();
  expect(getFeaturedEvent([], 1000)).toBeUndefined();
});

it("breaks ties by start date without reordering results", () => {
  const results = [{ ...later, accessCount: next.accessCount }, next];
  expect(getFeaturedEvent(results, 1000)).toBe(next);
  expect(results[1]).toBe(next);
});
