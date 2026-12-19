import {
  CreateEventResponse,
  EmptyEventData,
  EventData,
  EventDataWithoutOrganiser,
  EventId,
  EventMetadata,
  NewEventData,
  Purchaser,
} from "@/interfaces/EventTypes";
import { EndpointType } from "@/interfaces/FunctionsTypes";
import { RecurrenceTemplate, RecurrenceTemplateId } from "@/interfaces/RecurringEventTypes";
import {
  DocumentData,
  DocumentReference,
  arrayRemove,
  arrayUnion,
  collection,
  deleteDoc,
  doc,
  getDoc,
  getDocFromServer,
  getDocs,
  increment,
  query,
  runTransaction,
  updateDoc,
  where,
  writeBatch,
} from "firebase/firestore";
import { CollectionPaths, EventPrivacy, EventStatus, LocalStorageKeys, USER_EVENT_PATH } from "./eventsConstants";

import { EmptyPublicUserData, PrivateUserData, PublicUserData, UserId } from "@/interfaces/UserTypes";
import { Logger } from "@/observability/logger";
import { db } from "../firebase";
import { FIREBASE_FUNCTIONS_CREATE_EVENT, getFirebaseFunctionByName } from "../firebaseFunctionsService";
import { executeGlobalAppControllerFunction } from "../functions/functionsUtils";
import { sendEmailOnDeleteEventV2 } from "../loops/loopsService";
import { RECURRING_EVENT_PATHS } from "../recurringEvents/recurringEventsConstants";
import { getPrivateUserById, getPublicUserById } from "../users/usersService";
import { bustUserLocalStorageCache } from "../users/usersUtils/getUsersUtils";
import { findEventMetadataDocRefByEventId } from "./eventsMetadata/eventsMetadataUtils/getEventsMetadataUtils";
import {
  createEventCollectionRef,
  createEventDocRef,
  fetchEventTokenMatches,
  findEventDocRef,
  processEventData,
  tokenizeText,
} from "./eventsUtils/commonEventsUtils";
import { extractEventsMetadataFields, rateLimitCreateEvents } from "./eventsUtils/createEventsUtils";
import {
  applyGeneralAdmissionInventoryFields,
  buildGeneralAdmissionInventoryUpdates,
  resolveGeneralAdmissionInventory,
} from "./eventsUtils/eventTicketTypesUtils";
import {
  bustEventsLocalStorageCache,
  findEventDoc,
  getAllEventsFromCollectionRef,
  tryGetAllActivePublicEventsFromLocalStorage,
} from "./eventsUtils/getEventsUtils";

export const eventServiceLogger = new Logger("eventServiceLogger");

//Function to create a Event
export async function createEvent(data: NewEventData): Promise<EventId> {
  if (!rateLimitCreateEvents()) {
    eventServiceLogger.warn("Rate Limited!!!");
    throw "Rate Limited";
  }
  eventServiceLogger.info(`createEvent`);
  try {
    // Simplified object spreading with tokenized values
    const eventDataWithTokens = {
      ...data,
      nameTokens: tokenizeText(data.name),
      locationTokens: tokenizeText(data.location),
    };
    const isActive = data.isActive ? EventStatus.Active : EventStatus.Inactive;
    const isPrivate = data.isPrivate ? EventPrivacy.Private : EventPrivacy.Public;

    const docRef = doc(collection(db, CollectionPaths.Events, isActive, isPrivate));

    await runTransaction(db, async (transaction) => {
      transaction.set(docRef, eventDataWithTokens);
      const eventMetadataRef = doc(db, CollectionPaths.EventsMetadata, docRef.id);
      transaction.set(eventMetadataRef, extractEventsMetadataFields(data));
      eventServiceLogger.info(`createEventMetadata succedded for ${docRef.id}`);

      const privateUserRef = doc(db, "Users", "Active", "Private", data.organiserId);
      transaction.update(privateUserRef, {
        organiserEvents: arrayUnion(docRef.id),
      });

      if (!eventDataWithTokens.isPrivate) {
        const publicUserRef = doc(db, "Users", "Active", "Public", data.organiserId);
        transaction.update(publicUserRef, {
          publicUpcomingOrganiserEvents: arrayUnion(docRef.id),
        });
      }
    });

    // We want to bust all our caches when we create a new event.
    bustEventsLocalStorageCache();
    bustUserLocalStorageCache();

    eventServiceLogger.info(`createEvent succeeded for ${docRef.id}`);
    return docRef.id as EventId;
  } catch (error) {
    eventServiceLogger.error(`createEvent ${error}`);
    throw error;
  }
}

export async function createEventV2(data: NewEventData) {
  if (!rateLimitCreateEvents()) {
    eventServiceLogger.warn("Rate Limited!!!");
    throw "Rate Limited";
  }
  eventServiceLogger.info("createEventV2");
  const content = {
    eventData: data,
  };
  const createEventFunction = getFirebaseFunctionByName(FIREBASE_FUNCTIONS_CREATE_EVENT);
  return createEventFunction(content).then((result) => {
    const data = JSON.parse(result.data as string) as CreateEventResponse;
    return data.eventId;
  });
}

export async function getEventById(
  eventId: EventId,
  bypassCache: boolean = true,
  client: boolean = true
): Promise<EventData> {
  eventServiceLogger.info(`getEventById, ${eventId}`);
  try {
    const eventDoc = await findEventDoc(eventId);
    const eventWithoutOrganiser = eventDoc.data() as EventDataWithoutOrganiser;
    // Start with empty user but we will fetch the relevant data. If errors, nav to error page.
    let organiser: PublicUserData = EmptyPublicUserData;
    try {
      organiser = await getPublicUserById(eventWithoutOrganiser.organiserId, bypassCache, client);
    } catch (error) {
      eventServiceLogger.error(`getEventById ${error}`);
      throw error;
    }

    const event: EventData = applyGeneralAdmissionInventoryFields({
      ...EmptyEventData, // initiate default values
      ...eventWithoutOrganiser,
      organiser: organiser,
      eventId: eventId,
    });

    return event;
  } catch (error) {
    eventServiceLogger.error(`getEventById ${error}`);
    throw error;
  }
}

export async function searchEventsByKeyword(
  nameKeyword: string,
  locationKeyword: string
): Promise<EventData[]> {
  eventServiceLogger.info(`searchEventsByKeyword ${nameKeyword}`);
  try {
    if (!nameKeyword && !locationKeyword) {
      throw new Error("Both nameKeyword and locationKeyword are empty");
    }

    const eventCollectionRef = collection(db, CollectionPaths.Events, EventStatus.Active, EventPrivacy.Public);
    // only search by the first 8 tokens to avoid performance issues
    const searchKeywords = tokenizeText(nameKeyword).slice(0, 8);
    const eventTokenMatchCount: Map<string, number> = await fetchEventTokenMatches(eventCollectionRef, searchKeywords);

    const eventsData = await processEventData(eventCollectionRef, eventTokenMatchCount);
    eventsData.sort((a, b) => b.tokenMatchCount - a.tokenMatchCount);
    eventServiceLogger.info(`searchEventsByKeyword success`);
    return eventsData;
  } catch (error) {
    eventServiceLogger.error(`searchEventsByKeyword ${error}`);
    throw error;
  }
}

export async function getAllEvents(isActive?: boolean, isPrivate?: boolean) {
  eventServiceLogger.info(`getAllEvents`);
  try {
    // If isActive is present, keep its value, otherwise default to true
    isActive = isActive === undefined ? true : isActive;
    // Likewise, if isPrivate is present, keep its value, otherwise to false
    isPrivate = isPrivate === undefined ? false : isPrivate;

    if (isActive && !isPrivate) {
      const currentDate = new Date();
      const { success, events } = tryGetAllActivePublicEventsFromLocalStorage(currentDate);
      if (success) {
        return events;
      }
      const eventRef = createEventCollectionRef(isActive, isPrivate);
      const eventsData = await getAllEventsFromCollectionRef(eventRef);
      localStorage.setItem(LocalStorageKeys.EventsData, JSON.stringify(eventsData));
      const currentDateString = currentDate.toUTCString();
      localStorage.setItem(LocalStorageKeys.LastFetchedEventData, currentDateString);
      return eventsData;
    } else {
      const eventRef = createEventCollectionRef(isActive, isPrivate);
      return await getAllEventsFromCollectionRef(eventRef);
    }
  } catch (error) {
    eventServiceLogger.error(`Error getting all events ${error}`);
    throw error;
  }
}

export async function getOrganiserEvents(userId: UserId): Promise<EventData[]> {
  eventServiceLogger.info(`getOrganiserEvents`);
  try {
    const privateDoc = await getPrivateUserById(userId);

    const organiserEvents = privateDoc.organiserEvents || [];
    const promisesList: Promise<EventData | null>[] = [];
    const eventDataList: EventData[] = [];

    for (const eventId of organiserEvents) {
      promisesList.push(
        getEventById(eventId as EventId).catch((error) => {
          eventServiceLogger.warn(
            `Organiser cannot find an event which is present in their personal event list. organiser=${userId} eventId=${eventId}`
          );
          return null;
        })
      );
    }
    await Promise.all(promisesList).then((results: (EventData | null)[]) => {
      const filteredResults = results.filter((result): result is EventData => result !== null);
      for (const event of filteredResults) {
        eventDataList.push(event);
      }
    });

    // Return the organiserEvents array
    eventServiceLogger.info(`Fetching private user by ID:, ${userId}, ${eventDataList}`);
    return eventDataList;
  } catch (error) {
    throw error;
  }
}

export async function updateEventById(eventId: EventId, updatedData: Partial<EventData>) {
  eventServiceLogger.info(`updateEventByName ${eventId}`);
  try {
    const eventDocRef = await findEventDocRef(eventId); // Get document reference by ID

    // Check if document exists
    const eventDocSnapshot = await getDoc(eventDocRef);
    if (!eventDocSnapshot.exists()) {
      throw new Error(`Event with id '${eventId}' not found.`);
    }

    const eventDoc = eventDocSnapshot.data() as EventDataWithoutOrganiser;
    const { price, capacity, vacancy, eventTicketTypes, ...restUpdatedData } = updatedData;

    // Full ticket-type map writes own nested inventory; do not also patch GA nested fields.
    if (eventTicketTypes !== undefined) {
      await updateDoc(eventDocRef, {
        ...restUpdatedData,
        eventTicketTypes,
        ...(price !== undefined ? { price } : {}),
        ...(capacity !== undefined ? { capacity } : {}),
        ...(vacancy !== undefined ? { vacancy } : {}),
      });
    } else {
      const inventoryUpdates = buildGeneralAdmissionInventoryUpdates(eventDoc.eventTicketTypes, {
        price,
        capacity,
        vacancy,
      });
      await updateDoc(eventDocRef, { ...restUpdatedData, ...inventoryUpdates });
    }

    eventServiceLogger.info(`Event with Id '${eventId}' updated successfully.`);
  } catch (error) {
    eventServiceLogger.error(`updateEventById ${error}`);
    throw error;
  }
}

export const EVENT_DELETE_LOOKUP_ERROR = "Could not check this event. Try again.";

async function isRecurrenceSession(
  eventId: EventId,
  backlink: RecurrenceTemplateId | undefined,
  templateIds: RecurrenceTemplateId[]
): Promise<boolean> {
  const candidates = new Set(templateIds);
  if (backlink) {
    candidates.add(backlink);
  }

  const matches = await Promise.all(
    Array.from(candidates, async (templateId) => {
      const snapshots = await Promise.all(
        RECURRING_EVENT_PATHS.map((path) => getDocFromServer(doc(db, path, templateId)))
      );
      const copies = snapshots.flatMap((snapshot) => (snapshot.exists() ? [snapshot.data() as RecurrenceTemplate] : []));
      // Published sessions can keep their backlink after the series is deleted.
      if (copies.length === 0 && templateIds.includes(templateId)) {
        throw new Error(`Recurrence template ${templateId} not found`);
      }
      return copies.map(({ schedule, recurrenceData }) => {
        const dates = schedule?.dates;
        const pastRecurrences = recurrenceData?.pastRecurrences;
        const scheduledDates = Object.values(dates ?? {});
        const pastEventIds = Object.values(pastRecurrences ?? {});
        if (
          [schedule, recurrenceData, dates, pastRecurrences].some((field) =>
            field != null && Object.getPrototypeOf(field) !== Object.prototype
          ) ||
          scheduledDates.some((date) =>
            date == null || Object.getPrototypeOf(date) !== Object.prototype ||
            (date.eventId != null && typeof date.eventId !== "string")
          ) ||
          pastEventIds.some((id) => typeof id !== "string")
        ) {
          throw new Error(`Recurrence template ${templateId} has invalid membership data`);
        }
        return backlink === templateId ||
          scheduledDates.some((date) => date.eventId === eventId) ||
          pastEventIds.includes(eventId);
      }).includes(true);
    })
  );
  return matches.includes(true);
}

export async function archiveAndDeleteEvent(eventId: EventId, userId: UserId, email: string): Promise<boolean | void> {
  eventServiceLogger.info(`Starting process to archive and delete event: ${eventId}`);

  try {
    const eventRef = await findEventDocRef(eventId);
    const eventSnapshot = await getDocFromServer(eventRef);

    if (!eventSnapshot.exists()) {
      eventServiceLogger.error(`archiveAndDeleteEvent ${eventId} not found`);
      throw new Error(`Event with ID ${eventId} not found.`);
    }

    const eventData = eventSnapshot.data() as EventData;
    const userEventsRef = doc(db, `${USER_EVENT_PATH}/${userId}`);

    let userData: PrivateUserData;
    let seriesSession: boolean;
    try {
      const userEventsSnapshot = await getDocFromServer(userEventsRef);
      if (!userEventsSnapshot.exists()) {
        throw new Error("Organiser profile not found");
      }
      userData = userEventsSnapshot.data() as PrivateUserData;
      seriesSession = await isRecurrenceSession(eventId, eventData.recurrenceTemplateId, userData.recurrenceTemplates ?? []);
    } catch (error) {
      eventServiceLogger.error(`Error checking recurrence membership for event ${eventId}: ${error}`);
      throw new Error(EVENT_DELETE_LOOKUP_ERROR);
    }

    if (seriesSession) {
      const emailSent = await executeGlobalAppControllerFunction<{ eventId: EventId }, boolean>(
        EndpointType.DELETE_RECURRENCE_SESSION,
        { eventId },
        { attachAuth: true }
      );
      if (!emailSent) {
        eventServiceLogger.error(`Loops failed for event ${eventId}`);
      }
      return emailSent;
    }

    const deletedEventRef = doc(db, CollectionPaths.DeletedEvents, eventId);
    const userEmail = userData.contactInformation?.email || email;
    const publicUser = await getPublicUserById(userId);
    const upcomingOrganiserEvents = publicUser.publicUpcomingOrganiserEvents;
    const batch = writeBatch(db);

    // Add all event fields to the deleted document, with additional deletion metadata
    batch.set(deletedEventRef, {
      ...eventData, // Copy all fields from the original event
      userEmail, // Add user email
      deletedAt: new Date().toISOString(), // Record deletion time
    });

    batch.delete(eventRef);

    batch.update(userEventsRef, {
      organiserEvents: arrayRemove(eventId),
      deletedEvents: arrayUnion(eventId),
    });

    if (upcomingOrganiserEvents.includes(eventId)) {
      batch.update(doc(db, "Users/Active/Public/" + userId), {
        publicUpcomingOrganiserEvents: arrayRemove(eventId),
      });
    }

    await batch.commit();

    eventServiceLogger.info(`Successfully archived and deleted event: ${eventId}`);
    await sendEmailOnDeleteEventV2(eventId);
  } catch (error) {
    eventServiceLogger.error(`Error archiving and deleting event ${eventId}: ${error}`);
    throw error;
  }
}

export async function deleteEvent(eventId: EventId): Promise<void> {
  eventServiceLogger.info(`deleteEvent ${eventId}`);
  try {
    eventServiceLogger.info(`Deleting Event ${eventId}`);
    const eventRef = await findEventDocRef(eventId);
    await deleteDoc(eventRef);
    eventServiceLogger.info(`deleteEvent Succesfull ${eventId}`);
  } catch (error) {
    eventServiceLogger.error(`deleteEvent ${error}`);
  }
}

export async function deleteEventByName(eventName: string): Promise<void> {
  try {
    eventServiceLogger.info(`Deleting Event ${eventName}`);
    const eventCollectionRef = collection(db, CollectionPaths.Events);
    const q = query(eventCollectionRef, where("name", "==", eventName)); // Query by event name

    const querySnapshot = await getDocs(q);

    if (querySnapshot.size === 0) {
      throw new Error(`Event with name '${eventName}' not found.`);
    }
    querySnapshot.forEach(async (eventDoc) => {
      await deleteDoc(eventDoc.ref);
    });
    eventServiceLogger.info(`Deleting Event by name successfully ${eventName}`);
  } catch (error) {
    eventServiceLogger.error(`deleteEventbyName ${error}`);
  }
}

export async function incrementEventAccessCountById(
  eventId: EventId,
  count: number = 1,
  isActive: boolean,
  isPrivate: boolean
) {
  try {
    eventServiceLogger.info(`Incrementing ${eventId} by ${count}`);
    await updateDoc(createEventDocRef(eventId, isActive, isPrivate), {
      accessCount: increment(count),
    });
  } catch (error) {
    eventServiceLogger.error(`incrementEventAccessCountById ${error}`);
    // You can handle the error here, such as logging it or throwing it further.
    throw error;
  }
}

export async function updateEventFromDocRef(
  eventRef: DocumentReference<DocumentData, DocumentData>,
  updatedData: Partial<EventData>
): Promise<void> {
  try {
    const eventDocSnapshot = await getDoc(eventRef);
    if (!eventDocSnapshot.exists()) {
      throw new Error(`Event not found at ${eventRef.path}`);
    }

    const eventDoc = eventDocSnapshot.data() as EventDataWithoutOrganiser;
    const { price, capacity, vacancy, ...restUpdatedData } = updatedData;
    const inventoryUpdates = buildGeneralAdmissionInventoryUpdates(eventDoc.eventTicketTypes, {
      price,
      capacity,
      vacancy,
    });

    await updateDoc(eventRef, { ...restUpdatedData, ...inventoryUpdates });
    eventServiceLogger.info("Event updated successfully.");
  } catch (error) {
    eventServiceLogger.error(`Error updating event from document reference: ${error}`);
    throw error;
  }
}

export async function updateEventMetadataFromEventId(eventId: EventId, updatedData: Partial<EventMetadata>) {
  try {
    const eventMetadataDocRef = doc(db, CollectionPaths.EventsMetadata, eventId); // Get document reference by ID

    await updateDoc(eventMetadataDocRef, updatedData);

    eventServiceLogger.info(`EventMetadata with eventId '${eventId}' updated successfully.`);
  } catch (error) {
    eventServiceLogger.error(`updateEventMetadataFromEventId ${error}`);
  }
}

function validatePurchaserDetails(purchaser: Purchaser): void {
  const validateEmail = (email: string) => {
    return String(email)
      .toLowerCase()
      .match(
        /^(([^<>()[\]\\.,;:\s@"]+(\.[^<>()[\]\\.,;:\s@"]+)*)|.(".+"))@((\[[0-9]{1,3}\.[0-9]{1,3}\.[0-9]{1,3}\.[0-9]{1,3}\])|(([a-zA-Z\-0-9]+\.)+[a-zA-Z]{2,}))$/
      );
  };

  // TODO: Currently, phone number is not compulsory. We may or may not make it compulsory in the future.
  // const isValidAustralianMobileNumber = (phoneNumber: string): boolean => {
  //   // Define the regular expression for an Australian mobile number
  //   const australianMobileNumberRegex = /^04\d{8}$/;

  //   // Test the phone number against the regex
  //   return australianMobileNumberRegex.test(phoneNumber);
  // };

  if (purchaser.email === "" || !validateEmail(purchaser.email)) {
    throw new Error("Invalid or empty email!");
  }

  for (const [name, attendeeObj] of Object.entries(purchaser.attendees)) {
    if (name === "") {
      throw new Error("Attendee name cannot be empty!");
    }
    if (attendeeObj.ticketCount <= 0) {
      throw new Error("Attendee ticket count must be greater than 0!");
    }

    // TODO: Currently, phone number is not compulsory. We may or may not make it compulsory in the future.
    // if (!isValidAustralianMobileNumber(attendeeObj.phone)) {
    //   throw new Error(`Attendee phone number is invalid - ${attendeeObj.phone}`);
    // }
  }
}

export async function updateEventCapacityById(eventId: EventId, capacity: number): Promise<boolean> {
  eventServiceLogger.info(`Updating event capacity for ${eventId} to ${capacity}`);
  let valid = false;
  try {
    await runTransaction(db, async (transaction) => {
      const eventDocRef = await findEventDocRef(eventId);
      const eventDoc: EventDataWithoutOrganiser = (
        await transaction.get(eventDocRef)
      ).data() as EventDataWithoutOrganiser;
      const { capacity: currentCapacity, vacancy: currentVacancy } =
        resolveGeneralAdmissionInventory(eventDoc);

      if (capacity >= currentCapacity - currentVacancy) {
        const changeAmount = currentCapacity - capacity;
        const newVacancy = currentVacancy - changeAmount;
        transaction.update(
          eventDocRef,
          buildGeneralAdmissionInventoryUpdates(eventDoc.eventTicketTypes, {
            capacity,
            vacancy: newVacancy,
          })
        );
        valid = true;
      }
    });
  } catch (error) {
    eventServiceLogger.error(`Error updating event capacity for ${eventId}: ${error}`);
  }
  return valid;
}
