import { EventId, NewEventData } from "@/interfaces/EventTypes";
import { EndpointType } from "@/interfaces/FunctionsTypes";
import {
  Frequency,
  NewRecurrenceFormData,
  RecurrenceDateStatus,
  RecurrencePattern,
  ReservedSlot,
  RecurrenceSchedule,
  RecurrenceTemplate,
  RecurrenceTemplateId,
} from "@/interfaces/RecurringEventTypes";
import { UserId } from "@/interfaces/UserTypes";
import { Logger } from "@/observability/logger";
import { Timestamp } from "firebase/firestore";
import { getPrivateUserById } from "../users/usersService";
import { applyGeneralAdmissionInventoryFields } from "../events/eventsUtils/eventTicketTypesUtils";
import { executeGlobalAppControllerFunction } from "../functions/functionsUtils";
import { sessionStartInstant } from "./recurrenceDates";
import { findRecurrenceTemplateDoc } from "./recurringEventsUtils";

export const recurringEventsServiceLogger = new Logger("recurringEventsServiceLogger");

interface CreateRecurrenceTemplateResponse {
  eventId: EventId;
  recurrenceTemplateId: RecurrenceTemplateId;
}

interface UpdateRecurrenceTemplateResponse {
  recurrenceTemplateId: RecurrenceTemplateId;
  version: number;
  schedule: RecurrenceSchedule;
}

export type UpdateRecurrenceTemplateData = {
  eventData?: Partial<NewEventData>;
  scheduledDates?: string[];
  cancelDates?: string[];
  restoreDates?: string[];
  startTime?: string;
  createDaysBefore?: number;
  pattern?: RecurrencePattern;
  recurrenceEnabled?: boolean;
  reservedSlots?: ReservedSlot[];
};

export async function createRecurrenceTemplate(
  eventData: NewEventData,
  recurrenceData: NewRecurrenceFormData
): Promise<[EventId, RecurrenceTemplateId]> {
  recurringEventsServiceLogger.info("createRecurrenceTemplate");
  const content = {
    eventData: {
      ...eventData,
      startDate: eventData.startDate.toDate(),
      endDate: eventData.endDate.toDate(),
      registrationDeadline: eventData.registrationDeadline.toDate(),
    },
    recurrenceData: recurrenceData,
  };

  const response = await executeGlobalAppControllerFunction<typeof content, CreateRecurrenceTemplateResponse>(
    EndpointType.CREATE_RECURRENCE_TEMPLATE,
    content,
    { attachAuth: true }
  );
  return [response.eventId, response.recurrenceTemplateId];
}

export async function getOrganiserRecurrenceTemplates(userId: UserId): Promise<RecurrenceTemplate[]> {
  recurringEventsServiceLogger.info(`Getting organiser recurrence templates, organiserId=${userId}`);
  try {
    const privateDoc = await getPrivateUserById(userId);

    // TODO add recurrence templates
    const organiserEvents = privateDoc.recurrenceTemplates || [];
    const recurrenceTemplateList: RecurrenceTemplate[] = [];
    for (const recurrenceTemplateId of organiserEvents) {
      try {
        const recurrenceTemplate: RecurrenceTemplate = await getRecurrenceTemplate(recurrenceTemplateId);
        recurrenceTemplateList.push(recurrenceTemplate);
      } catch {
        recurringEventsServiceLogger.warn(
          `Organiser cannot find a recurrence template which is present in their personal template list. organiser=${userId} templateId=${recurrenceTemplateId}`
        );
      }
    }
    return recurrenceTemplateList;
  } catch (error) {
    throw error;
  }
}

export async function getRecurrenceTemplate(recurrenceTemplateId: RecurrenceTemplateId): Promise<RecurrenceTemplate> {
  recurringEventsServiceLogger.info(`Getting Recurrence Template by Id, id=${recurrenceTemplateId}`);
  try {
    const recurrenceTemplateDoc = await findRecurrenceTemplateDoc(recurrenceTemplateId);
    const recurrenceTemplate = { ...recurrenceTemplateDoc.data(), recurrenceTemplateId } as RecurrenceTemplate;
    return {
      ...recurrenceTemplate,
      eventData: applyGeneralAdmissionInventoryFields(recurrenceTemplate.eventData),
    };
  } catch (error) {
    recurringEventsServiceLogger.error(
      `Error getting Recurrence Template by Id, id=${recurrenceTemplateId}, error=${error}`
    );
    throw error;
  }
}

export async function updateRecurrenceTemplate(
  recurrenceTemplateId: RecurrenceTemplateId,
  version: number,
  { eventData, ...updatedData }: UpdateRecurrenceTemplateData
) {
  const content = {
    recurrenceTemplateId,
    version,
    ...updatedData,
    eventData: eventData && {
      ...eventData,
      startDate: eventData.startDate?.toDate(),
      endDate: eventData.endDate?.toDate(),
      registrationDeadline: eventData.registrationDeadline?.toDate(),
    },
  };
  return executeGlobalAppControllerFunction<typeof content, UpdateRecurrenceTemplateResponse>(
    EndpointType.UPDATE_RECURRENCE_TEMPLATE,
    content,
    { attachAuth: true }
  );
}

export async function deleteRecurrenceTemplate(
  recurrenceTemplateId: RecurrenceTemplateId
): Promise<RecurrenceTemplateId> {
  recurringEventsServiceLogger.info(`Deleting recurrence template ${recurrenceTemplateId}`);
  const response = await executeGlobalAppControllerFunction<
    { recurrenceTemplateId: RecurrenceTemplateId },
    { recurrenceTemplateId: RecurrenceTemplateId }
  >(EndpointType.DELETE_RECURRENCE_TEMPLATE, { recurrenceTemplateId }, { attachAuth: true });
  return response.recurrenceTemplateId;
}

export function updateRecurrenceTemplateEventData(
  recurrenceTemplateId: RecurrenceTemplateId,
  version: number,
  eventData: Partial<NewEventData>
) {
  return updateRecurrenceTemplate(recurrenceTemplateId, version, { eventData });
}

export function calculateRecurrenceDates(newRecurrenceFormData: NewRecurrenceFormData, startDate: Timestamp) {
  switch (newRecurrenceFormData.frequency) {
    case Frequency.WEEKLY:
      return [...Array(newRecurrenceFormData.recurrenceAmount).keys()].map((recurrence) => {
        recurrence += 1;
        const recurrenceDate = startDate.toDate();
        recurrenceDate.setDate(recurrenceDate.getDate() + 7 * recurrence);
        return Timestamp.fromDate(recurrenceDate);
      });
    case Frequency.FORTNIGHTLY:
      return [...Array(newRecurrenceFormData.recurrenceAmount).keys()].map((recurrence) => {
        recurrence += 1;
        const recurrenceDate = startDate.toDate();
        recurrenceDate.setDate(recurrenceDate.getDate() + 14 * recurrence);
        return Timestamp.fromDate(recurrenceDate);
      });
    case Frequency.MONTHLY:
      return [...Array(newRecurrenceFormData.recurrenceAmount).keys()].map((recurrence) => {
        recurrence += 1;
        const recurrenceDate = startDate.toDate();
        recurrenceDate.setMonth(recurrenceDate.getMonth() + 1 * recurrence);
        return Timestamp.fromDate(recurrenceDate);
      });
    default:
      return [];
  }
}

export function calculateRecurrenceEnded(recurrenceTemplate: RecurrenceTemplate) {
  if (recurrenceTemplate.recurrenceData.allRecurrences.length === 0) {
    return true;
  }
  const lastRecurrence =
    recurrenceTemplate.recurrenceData.allRecurrences[recurrenceTemplate.recurrenceData.allRecurrences.length - 1];
  const lastRecurrenceKey = lastRecurrence.toString();
  const lastPastRecurrenceCreated = recurrenceTemplate.recurrenceData.pastRecurrences[lastRecurrenceKey] !== undefined;

  const todaysDate = Date.now();
  const pastLastRecurrence = todaysDate > lastRecurrence.toMillis();

  return lastPastRecurrenceCreated || pastLastRecurrence || !recurrenceTemplate.eventData.isActive;
}

export function getRecurrenceOverview(
  template: RecurrenceTemplate,
  now = Date.now(),
  sessionStarts?: ReadonlyMap<EventId, Date>
): { status: "Updating" | "Ended" | "Active" | "Paused"; upcoming: Date[]; latest?: Date } {
  const { schedule, eventData } = template;
  if (!schedule) return { status: "Updating", upcoming: [] };

  const deadlineOffset = eventData.registrationDeadline.toMillis() - eventData.startDate.toMillis();
  let latest: Date | undefined;
  let hasAvailableDate = false;
  const upcoming: Date[] = [];
  for (const [date, { status, eventId }] of Object.entries(schedule.dates)) {
    if (status === RecurrenceDateStatus.CANCELLED) continue;
    const actualStart = status === RecurrenceDateStatus.CREATED && eventId ? sessionStarts?.get(eventId) : undefined;
    const start = actualStart ?? sessionStartInstant(date, schedule.startTime, schedule.timeZone);
    if (!latest || start > latest) latest = start;
    const endOfAvailability = start.getTime() + (status === RecurrenceDateStatus.SCHEDULED ? deadlineOffset : 0);
    if (endOfAvailability > now) {
      hasAvailableDate = true;
      if (start.getTime() > now) upcoming.push(start);
    }
  }
  upcoming.sort((a, b) => a.getTime() - b.getTime());
  const status = !hasAvailableDate ? "Ended" : template.recurrenceData.recurrenceEnabled ? "Active" : "Paused";
  return { status, upcoming, latest };
}

export function getRecurrencePatternLabel(schedule: RecurrenceSchedule): string {
  switch (schedule.lastPattern?.frequency) {
    case Frequency.WEEKLY:
      return "Weekly";
    case Frequency.FORTNIGHTLY:
      return "Fortnightly";
    case Frequency.MONTHLY:
      return "Monthly";
    default:
      return "Custom dates";
  }
}
