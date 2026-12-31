import { EventId, NewEventData } from "@/interfaces/EventTypes";
import { EndpointType } from "@/interfaces/FunctionsTypes";
import {
  Frequency,
  NewRecurrenceFormData,
  RecurrenceDateKey,
  RecurrenceDateStatus,
  RecurrencePattern,
  ReservedSlot,
  RecurrenceSchedule,
  RecurrenceTemplate,
  RecurrenceTemplateId,
} from "@/interfaces/RecurringEventTypes";
import { UserId } from "@/interfaces/UserTypes";
import { Logger } from "@/observability/logger";
import { getPrivateUserById } from "../users/usersService";
import { applyGeneralAdmissionInventoryFields } from "../events/eventsUtils/eventTicketTypesUtils";
import { executeGlobalAppControllerFunction } from "../functions/functionsUtils";
import { formatDateInLocalYmd } from "../datetimeUtils";
import { dateKeyInTimeZone, generatePatternDates, newSeriesPattern, sessionStartInstant } from "./recurrenceDates";
import { findRecurrenceTemplateDoc } from "./recurringEventsUtils";

export const recurringEventsServiceLogger = new Logger("recurringEventsServiceLogger");

interface SavedRecurrenceTemplate {
  recurrenceTemplateId: RecurrenceTemplateId;
  version: number;
  schedule: RecurrenceSchedule;
  warning?: "PUBLICATION_INCOMPLETE" | "SERIES_HELD" | "REFRESH_REQUIRED";
}

// The write is saved even when the server cannot read the series again; version and schedule are then null.
type UpdatedRecurrenceTemplate =
  | SavedRecurrenceTemplate
  | (Omit<SavedRecurrenceTemplate, "version" | "schedule"> & { version: null; schedule: null });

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

/** Only an identical request can resume publication after a lost response. */
export async function createRecurrenceTemplate(
  recurrenceTemplateId: RecurrenceTemplateId,
  eventData: NewEventData,
  { frequency, recurrenceAmount, createDaysBefore, recurrenceEnabled, reservedSlots, dates }: NewRecurrenceFormData,
  startTime: string
): Promise<SavedRecurrenceTemplate> {
  recurringEventsServiceLogger.info(`Creating recurrence template ${recurrenceTemplateId}`);
  const start = eventData.startDate.toDate();
  const pattern = newSeriesPattern(frequency, formatDateInLocalYmd(start), recurrenceAmount);
  const content = {
    recurrenceTemplateId,
    eventData: {
      ...eventData,
      startDate: start,
      endDate: eventData.endDate.toDate(),
      registrationDeadline: eventData.registrationDeadline.toDate(),
    },
    dates: dates ?? generatePatternDates(pattern),
    // Daylight saving can move the first start past the time entered for the series.
    startTime,
    timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone,
    createDaysBefore,
    recurrenceEnabled,
    reservedSlots,
    // Sent with chosen dates too: the Recurrence tab compares the saved dates with it.
    pattern,
  };

  const create = () =>
    executeGlobalAppControllerFunction<typeof content, SavedRecurrenceTemplate>(
      EndpointType.CREATE_RECURRENCE_TEMPLATE,
      content,
      { attachAuth: true }
    );
  try {
    return await create();
  } catch (error) {
    // A failed fetch or truncated response can hide a commit. Only the server can resume publication.
    if (!(error instanceof TypeError || error instanceof SyntaxError)) throw error;
    return create();
  }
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

export type SeriesDateClash = { recurrenceTemplateId: RecurrenceTemplateId; date: RecurrenceDateKey; timeZone: string };

/** The scheduled date that also gets a session on the day that this session moves to. */
export async function findSeriesDateClash(
  organiserId: UserId,
  eventId: EventId,
  from: Date,
  to: Date
): Promise<SeriesDateClash | undefined> {
  // An event does not name its series, so only the series can tell.
  const template = (await getOrganiserRecurrenceTemplates(organiserId)).find(({ schedule }) =>
    Object.values(schedule?.dates ?? {}).some((value) => value.eventId === eventId)
  );
  if (!template?.schedule || !template.recurrenceData.recurrenceEnabled) return;
  const { recurrenceTemplateId, eventData, schedule: { dates, startTime, timeZone } } = template;
  const date = dateKeyInTimeZone(to, timeZone);
  if (date === dateKeyInTimeZone(from, timeZone) || dates[date]?.status !== RecurrenceDateStatus.SCHEDULED) return;
  const durationMs = eventData.endDate.toMillis() - eventData.startDate.toMillis();
  if (sessionStartInstant(date, startTime, timeZone).getTime() + durationMs <= Date.now()) return;
  return { recurrenceTemplateId, date, timeZone };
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
  return executeGlobalAppControllerFunction<typeof content, UpdatedRecurrenceTemplate>(
    EndpointType.UPDATE_RECURRENCE_TEMPLATE,
    content,
    { attachAuth: true }
  );
}

export async function createRecurrenceSession(
  recurrenceTemplateId: RecurrenceTemplateId,
  date: RecurrenceDateKey,
  version: number
) {
  recurringEventsServiceLogger.info(`Creating the session on ${date} of series ${recurrenceTemplateId}`);
  const content = { recurrenceTemplateId, date, version };
  return executeGlobalAppControllerFunction<typeof content, UpdatedRecurrenceTemplate>(
    EndpointType.CREATE_RECURRENCE_SESSION,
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


export function getRecurrenceOverview(
  template: RecurrenceTemplate,
  now = Date.now(),
  sessionStarts?: ReadonlyMap<EventId, Date>
): { status: "Updating" | "Ended" | "All sessions created" | "Active" | "Paused"; upcoming: Date[]; latest?: Date } {
  const { schedule, eventData } = template;
  if (!schedule) return { status: "Updating", upcoming: [] };

  const sessionDurationMs = eventData.endDate.toMillis() - eventData.startDate.toMillis();
  let latest: Date | undefined;
  let hasAvailableDate = false;
  const upcoming: Date[] = [];
  for (const [date, { status, eventId }] of Object.entries(schedule.dates)) {
    if (status === RecurrenceDateStatus.CANCELLED) continue;
    const actualStart = status === RecurrenceDateStatus.CREATED && eventId ? sessionStarts?.get(eventId) : undefined;
    const start = actualStart ?? sessionStartInstant(date, schedule.startTime, schedule.timeZone);
    if (!latest || start > latest) latest = start;
    const endOfAvailability = start.getTime() + (status === RecurrenceDateStatus.SCHEDULED ? sessionDurationMs : 0);
    if (endOfAvailability > now) {
      hasAvailableDate = true;
      if (start.getTime() > now) upcoming.push(start);
    }
  }
  upcoming.sort((a, b) => a.getTime() - b.getTime());
  // The backend deactivates a series, and turns creation off, when no date is left to create.
  const status = !hasAvailableDate ? "Ended"
    : !eventData.isActive ? "All sessions created"
    : template.recurrenceData.recurrenceEnabled ? "Active" : "Paused";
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
