import { CustomEventLink, EMPTY_CUSTOM_EVENT_LINK } from "@/interfaces/CustomLinkTypes";
import { EventId } from "@/interfaces/EventTypes";
import { EndpointType } from "@/interfaces/FunctionsTypes";
import { UserId } from "@/interfaces/UserTypes";
import { Logger } from "@/observability/logger";
import { collection, deleteDoc, doc, getDoc, getDocs, setDoc } from "firebase/firestore";
import { db } from "../../firebase";
import { executeGlobalAppControllerFunction } from "../../functions/functionsUtils";

export const customEventLinksServiceLogger = new Logger("customEventLinksServiceLogger");

export async function getAllOrganiserCustomEventLinks(userId: UserId): Promise<CustomEventLink[]> {
  customEventLinksServiceLogger.info(`getAllOrganiserCustomEventLinks, ${userId}`);
  try {
    const customEventLinkDocs = await getDocs(collection(db, "CustomLinks", "Events", userId));
    const customEventLinks = customEventLinkDocs.docs.map((doc) => ({
      ...EMPTY_CUSTOM_EVENT_LINK,
      ...(doc.data() as CustomEventLink),
    }));
    return customEventLinks;
  } catch (error) {
    customEventLinksServiceLogger.error(`getAllOrganiserCustomEventLinks ${error}`);
    throw error;
  }
}

export async function saveCustomEventLink(userId: UserId, customEventLink: CustomEventLink): Promise<CustomEventLink> {
  customEventLinksServiceLogger.info(`saveCustomEventLink, ${customEventLink}`);
  if (customEventLink.type === "recurring") {
    return executeGlobalAppControllerFunction<CustomEventLink, CustomEventLink>(
      EndpointType.SAVE_RECURRENCE_CUSTOM_LINK,
      customEventLink,
      { attachAuth: true }
    );
  }
  try {
    const customEventLinkDocRef = doc(db, "CustomLinks", "Events", userId, customEventLink.customEventLink);
    await setDoc(customEventLinkDocRef, customEventLink);
    return customEventLink;
  } catch (error) {
    customEventLinksServiceLogger.error(`saveCustomEventLink ${error}`);
    throw error;
  }
}

export async function deleteCustomEventLink(userId: UserId, customEventLink: CustomEventLink): Promise<void> {
  customEventLinksServiceLogger.info(`deleteCustomEventLink, ${customEventLink}`);
  try {
    const customEventLinkDocRef = doc(db, "CustomLinks", "Events", userId, customEventLink.customEventLink);
    await deleteDoc(customEventLinkDocRef);
  } catch (error) {
    customEventLinksServiceLogger.error(`deleteCustomEventLink ${error}`);
    throw error;
  }
}

export async function getCustomEventLink(userId: UserId, customEventLink: string): Promise<CustomEventLink | null> {
  customEventLinksServiceLogger.info(`getCustomEventLink, ${customEventLink}`);
  try {
    const customEventLinkDocRef = doc(db, "CustomLinks", "Events", userId, customEventLink);
    const customEventLinkDoc = await getDoc(customEventLinkDocRef);
    if (!customEventLinkDoc.exists()) {
      return null;
    }
    const data = customEventLinkDoc.data() as CustomEventLink;
    return { ...EMPTY_CUSTOM_EVENT_LINK, ...data };
  } catch (error) {
    customEventLinksServiceLogger.error(`getCustomEventLink ${error}`);
    throw error;
  }
}

export async function getEventIdFromCustomEventLink(userId: UserId, customEventLink: string): Promise<EventId | null> {
  const link = await getCustomEventLink(userId, customEventLink);
  const eventId = link?.eventReference?.trim();
  return eventId ? (eventId as EventId) : null;
}
