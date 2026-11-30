import type { Metadata } from "next";
import { EmptyEventData, EventData, EventId } from "@/interfaces/EventTypes";
import { UserId } from "@/interfaces/UserTypes";
import { DEFAULT_OG_IMAGE, SITE_URL } from "@/utilities/seoMetadata";

import {
  CollectionReference,
  DocumentData,
  DocumentReference,
  Firestore,
  Query,
  collection,
  doc,
  getDoc,
  getDocs,
  query,
  where,
} from "firebase/firestore";

import { db } from "../../firebase";
import { getPublicUserById } from "../../users/usersService";
import { CollectionPaths, EVENT_PATHS, EventPrivacy, EventStatus } from "../eventsConstants";
import { eventServiceLogger } from "../eventsService";
import { applyGeneralAdmissionInventoryFields } from "./eventTicketTypesUtils";

export function tokenizeText(text: string): string[] {
  // Split the text into words, convert to lowercase, and filter out empty strings
  return text.toLowerCase().split(/\s+/).filter(Boolean);
}

export async function findEventDocRef(eventId: EventId): Promise<DocumentReference<DocumentData, DocumentData>> {
  try {
    const lookups = await Promise.all(
      EVENT_PATHS.map(async (path) => {
        try {
          const eventDocRef = doc(db, path, eventId);
          const eventDoc = await getDoc(eventDocRef);
          return { eventDocRef, exists: eventDoc.exists() };
        } catch (error) {
          eventServiceLogger.error(`Error probing event path ${path} for eventId: ${eventId}, ${error}`);
          return { eventDocRef: null, exists: false };
        }
      })
    );
    const found = lookups.find((lookup) => lookup.exists && lookup.eventDocRef);
    if (found?.eventDocRef) {
      eventServiceLogger.debug(`Found event document reference for eventId: ${eventId}`);
      return found.eventDocRef;
    }

    console.log(`Event not found in any subcollection for eventId: ${eventId}`);
    eventServiceLogger.error(`No event found in any subcollection for eventId: ${eventId}`);
    throw new Error(`No event found in any subcollection for eventId: ${eventId}`);
  } catch (error) {
    console.error(`Error finding event document reference for eventId: ${eventId}, ${error}`);
    eventServiceLogger.error(`Error finding event document reference for eventId: ${eventId}, ${error}`);
    throw error;
  }
}

export async function fetchEventTokenMatches(
  eventCollectionRef: Query<unknown, DocumentData>,
  searchKeywords: string[]
): Promise<Map<string, number>> {
  try {
    const eventTokenMatchCount: Map<string, number> = new Map();

    const tokenSnapshots = await Promise.all(
      searchKeywords.map(async (token) => {
        try {
          return await getDocs(query(eventCollectionRef, where("nameTokens", "array-contains", token)));
        } catch (error) {
          eventServiceLogger.error(`Error fetching event token matches for token "${token}": ${error}`);
          return null;
        }
      })
    );
    for (const querySnapshot of tokenSnapshots) {
      if (!querySnapshot) {
        continue;
      }
      querySnapshot.forEach((eventDoc) => {
        const eventId = eventDoc.id;
        eventTokenMatchCount.set(eventId, (eventTokenMatchCount.get(eventId) || 0) + 1);
      });
    }

    eventServiceLogger.info("Event token matches fetched successfully.");
    return eventTokenMatchCount;
  } catch (error) {
    console.error("Error fetching event token matches:", error);
    eventServiceLogger.error(`Error fetching event token matches:", ${error}`);
    throw error;
  }
}

export async function processEventData(
  eventCollectionRef: CollectionReference<DocumentData, DocumentData> | Firestore,
  eventTokenMatchCount: Map<string, number>
): Promise<(EventData & { tokenMatchCount: number })[]> {
  const eventEntries = [...eventTokenMatchCount.entries()];
  const eventDocs = await Promise.all(
    eventEntries.map(async ([eventId, count]) => {
      try {
        const eventDocRef =
          eventCollectionRef instanceof Firestore
            ? doc(eventCollectionRef, CollectionPaths.Events, eventId)
            : doc(eventCollectionRef, eventId);
        const eventDoc = await getDoc(eventDocRef);
        return { eventId, count, eventDoc };
      } catch (error) {
        eventServiceLogger.error(`Failed to fetch event document for eventId: ${eventId}, ${error}`);
        return { eventId, count, eventDoc: null };
      }
    })
  );

  const uniqueOrganiserIds = [
    ...new Set(
      eventDocs
        .filter(({ eventDoc }) => eventDoc?.exists())
        .map(({ eventDoc }) => eventDoc?.data()?.organiserId)
        .filter((organiserId): organiserId is UserId => Boolean(organiserId))
    ),
  ];
  const organiserEntries = await Promise.all(
    uniqueOrganiserIds.map(async (organiserId) => {
      try {
        const organiser = await getPublicUserById(organiserId);
        return [organiserId, organiser] as const;
      } catch {
        return [organiserId, null] as const;
      }
    })
  );
  const organiserById = new Map(organiserEntries);

  const eventsData = [];
  for (const { eventId, count, eventDoc } of eventDocs) {
    if (!eventDoc?.exists()) {
      continue;
    }
    const eventData = eventDoc.data();
    const organiser = organiserById.get(eventData.organiserId);
    if (!organiser) {
      continue;
    }
    eventsData.push(
      applyGeneralAdmissionInventoryFields({
        ...EmptyEventData,
        ...eventData,
        eventId: eventId as EventId,
        tokenMatchCount: count,
        organiser,
      })
    );
    eventServiceLogger.debug(`Processed event data for eventId: ${eventId}`);
  }
  eventServiceLogger.debug(`Processed event data: ${JSON.stringify(eventsData)}`);
  return eventsData;
}

export function createEventCollectionRef(isActive: boolean, isPrivate: boolean) {
  const activeStatus = isActive ? EventStatus.Active : EventStatus.Inactive;
  const privateStatus = isPrivate ? EventPrivacy.Private : EventPrivacy.Public;
  const collectionRef = collection(db, CollectionPaths.Events, activeStatus, privateStatus);
  eventServiceLogger.debug(`Created collection reference: ${collectionRef.path}`);
  return collectionRef;
}

export function createEventDocRef(eventId: EventId, isActive: boolean, isPrivate: boolean) {
  const activeStatus = isActive ? EventStatus.Active : EventStatus.Inactive;
  const privateStatus = isPrivate ? EventPrivacy.Private : EventPrivacy.Public;
  const docRef = doc(db, CollectionPaths.Events, activeStatus, privateStatus, eventId);
  eventServiceLogger.debug(`Created document reference: ${docRef.path}`);
  return docRef;
}

export function stripHtmlTags(html: string): string {
  // First, convert HTML line break tags to spaces
  const withSpaces = html
    .replace(/<br\s*\/?>/gi, " ") // <br> and <br/>
    .replace(/<\/?(p|div|h[1-6]|li|ul|ol|blockquote)[^>]*>/gi, " ") // Block elements
    .replace(/<\/?(tr|td|th)[^>]*>/gi, " "); // Table elements

  // Remove all remaining HTML tags
  const withoutTags = withSpaces.replace(/<[^>]*>/g, "");

  // Decode common HTML entities
  const withoutEntities = withoutTags
    .replace(/&amp;/g, "&")
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .replace(/&quot;/g, '"')
    .replace(/&#x27;/g, "'")
    .replace(/&nbsp;/g, " ");

  // Clean up extra whitespace and newlines
  return withoutEntities.replace(/\s+/g, " ").trim();
}

export function generateEventPageMetadata(event: EventData): Metadata {
  const plainDescription = stripHtmlTags(event.description || "").slice(0, 160);
  const title = event.name ? `${event.name} | SPORTSHUB` : "Book Sports Session | SPORTSHUB";
  const description =
    plainDescription ||
    "Find and book local social sports sessions on SPORTSHUB. Join volleyball, badminton, and pickleball games near you.";
  const ogImage = event.image
    ? {
        url: event.image,
        width: 1200,
        height: 630,
        alt: event.name || "Event Image",
      }
    : DEFAULT_OG_IMAGE;

  return {
    title,
    description,
    alternates: event.eventId ? { canonical: `/event/${event.eventId}` } : undefined,
    robots: event.isPrivate ? { index: false, follow: false } : undefined,
    openGraph: {
      title: event.name || "SPORTSHUB Event",
      description,
      url: event.eventId ? `${SITE_URL}/event/${event.eventId}` : undefined,
      siteName: "SPORTSHUB",
      images: [ogImage],
      type: "website",
    },
    twitter: {
      card: "summary_large_image",
      title: event.name || "SPORTSHUB Event",
      description,
      images: [ogImage.url],
    },
  };
}
