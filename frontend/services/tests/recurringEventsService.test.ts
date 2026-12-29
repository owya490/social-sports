import { EventId, NewEventData } from "@/interfaces/EventTypes";
import { EndpointType } from "@/interfaces/FunctionsTypes";
import {
  EMPTY_RECURRENCE_TEMPLATE,
  Frequency,
  NewRecurrenceFormData,
  RecurrenceDateStatus,
  RecurrenceSchedule,
  RecurrenceTemplateId,
} from "@/interfaces/RecurringEventTypes";
import { DocumentData, QueryDocumentSnapshot, Timestamp } from "firebase/firestore";
import { executeGlobalAppControllerFunction } from "../src/functions/functionsUtils";
import {
  calculateRecurrenceEnded,
  createRecurrenceTemplate,
  deleteRecurrenceTemplate,
  getRecurrenceOverview,
  getRecurrencePatternLabel,
  updateRecurrenceTemplate,
  updateRecurrenceTemplateEventData,
  updateRecurrenceTemplateRecurrenceData,
} from "../src/recurringEvents/recurringEventsService";
import { findRecurrenceTemplateDoc } from "../src/recurringEvents/recurringEventsUtils";

jest.mock("../src/functions/functionsUtils", () => ({
  executeGlobalAppControllerFunction: jest.fn(),
}));

jest.mock("../src/users/usersService", () => ({
  getPrivateUserById: jest.fn(),
}));

jest.mock("../src/recurringEvents/recurringEventsUtils", () => ({
  findRecurrenceTemplateDoc: jest.fn(),
}));

const executeGac = executeGlobalAppControllerFunction as jest.MockedFunction<
  typeof executeGlobalAppControllerFunction
>;
const findTemplate = findRecurrenceTemplateDoc as jest.MockedFunction<typeof findRecurrenceTemplateDoc>;

describe("calculateRecurrenceEnded", () => {
  it("treats an active series with no recurrences as ended", () => {
    expect(calculateRecurrenceEnded({
      ...EMPTY_RECURRENCE_TEMPLATE,
      eventData: { ...EMPTY_RECURRENCE_TEMPLATE.eventData, isActive: true },
    })).toBe(true);
  });
});

describe("recurrence schedule readers", () => {
  const now = Date.parse("2026-09-21T08:00:00Z");
  const template = {
    ...EMPTY_RECURRENCE_TEMPLATE,
    eventData: {
      ...EMPTY_RECURRENCE_TEMPLATE.eventData,
      startDate: Timestamp.fromDate(new Date("2026-09-21T09:00:00Z")),
      endDate: Timestamp.fromDate(new Date("2026-09-21T11:00:00Z")),
      registrationDeadline: Timestamp.fromMillis(now),
    },
    recurrenceData: { ...EMPTY_RECURRENCE_TEMPLATE.recurrenceData, recurrenceEnabled: true },
  };
  const schedule: RecurrenceSchedule = {
    timeZone: "Australia/Sydney",
    startTime: "19:00",
    createDaysBefore: 2,
    version: 1,
    reservedSlots: [],
    dates: {},
  };

  it("shows Updating and no dates for an unconverted series", () => {
    expect(getRecurrenceOverview(template, now)).toEqual({ status: "Updating", upcoming: [] });
  });

  it("keeps the series active after registration closes until the last scheduled session ends", () => {
    const scheduled = {
      ...template,
      schedule: { ...schedule, dates: { "2026-09-21": { status: RecurrenceDateStatus.SCHEDULED } } },
    };

    expect(getRecurrenceOverview(scheduled, now - 1).status).toBe("Active");
    expect(getRecurrenceOverview(scheduled, now).status).toBe("Active");
    expect(getRecurrenceOverview(scheduled, Date.parse("2026-09-21T11:00:00Z"))).toMatchObject({
      status: "Ended",
      upcoming: [],
    });
  });

  it("keeps a scheduled series active while registration is open after the start", () => {
    const lateDeadlineSeries = {
      ...template,
      eventData: { ...template.eventData, registrationDeadline: Timestamp.fromDate(new Date("2026-09-21T11:00:00Z")) },
      schedule: { ...schedule, dates: { "2026-09-21": { status: RecurrenceDateStatus.SCHEDULED } } },
    };

    expect(getRecurrenceOverview(lateDeadlineSeries, Date.parse("2026-09-21T10:00:00Z"))).toMatchObject({
      status: "Active",
      upcoming: [],
    });
  });

  it("lists upcoming scheduled and created sessions in order, even if a created session has closed bookings", () => {
    const series = {
      ...template,
      schedule: {
        ...schedule,
        dates: {
          "2026-09-23": { status: RecurrenceDateStatus.SCHEDULED },
          "2026-09-22": { status: RecurrenceDateStatus.CANCELLED },
          "2026-09-21": { status: RecurrenceDateStatus.CREATED, eventId: "event-1" as EventId },
        },
      },
    };
    const { status, upcoming } = getRecurrenceOverview(series, now);

    expect(upcoming.map((date) => date.toISOString())).toEqual([
      "2026-09-21T09:00:00.000Z",
      "2026-09-23T09:00:00.000Z",
    ]);
    expect(status).toBe("Active");
  });

  it("uses the actual start of a moved session for upcoming, status and the latest occurrence", () => {
    const eventId = "event-1" as EventId;
    const series = {
      ...template,
      schedule: { ...schedule, dates: { "2026-09-21": { status: RecurrenceDateStatus.CREATED, eventId } } },
    };
    const movedStart = new Date("2026-09-22T09:00:00Z");
    const sessionStarts = new Map([[eventId, movedStart]]);

    expect(getRecurrenceOverview(series, Date.parse("2026-09-21T10:00:00Z"), sessionStarts)).toEqual({
      status: "Active",
      upcoming: [movedStart],
      latest: movedStart,
    });
  });

  it("takes the label from the last pattern when available", () => {
    const lastPattern = { frequency: Frequency.FORTNIGHTLY, startDate: "2026-09-21", endDate: "2026-10-05" };
    expect(getRecurrencePatternLabel({ ...schedule, lastPattern })).toBe("Fortnightly");
    expect(getRecurrencePatternLabel(schedule)).toBe("Custom dates");
  });
});

describe("recurringEventsService GAC calls", () => {
  const date = Timestamp.fromDate(new Date("2026-09-21T10:00:00.000Z"));
  const eventData = {
    organiserId: "organiser-1",
    startDate: date,
    endDate: date,
    registrationDeadline: date,
  } as NewEventData;
  const recurrenceData: NewRecurrenceFormData = {
    frequency: Frequency.WEEKLY,
    recurrenceAmount: 2,
    createDaysBefore: 3,
    recurrenceEnabled: true,
  };

  beforeEach(() => {
    executeGac.mockReset();
    findTemplate.mockReset();
  });

  const mockExistingTemplate = () => {
    findTemplate.mockResolvedValue({
      data: () => ({
        eventData: { ...eventData, price: 10, capacity: 20, vacancy: 20 },
        recurrenceData: { ...recurrenceData, allRecurrences: [], pastRecurrences: {} },
      }),
    } as unknown as QueryDocumentSnapshot<DocumentData, DocumentData>);
  };

  it("creates a recurrence template through the authenticated GAC endpoint", async () => {
    executeGac.mockResolvedValue({
      eventId: "event-1" as EventId,
      recurrenceTemplateId: "template-1" as RecurrenceTemplateId,
    });

    await expect(createRecurrenceTemplate(eventData, recurrenceData)).resolves.toEqual(["event-1", "template-1"]);
    expect(executeGac).toHaveBeenCalledWith(
      EndpointType.CREATE_RECURRENCE_TEMPLATE,
      expect.objectContaining({ eventData: expect.objectContaining({ organiserId: "organiser-1" }), recurrenceData }),
      { attachAuth: true }
    );
  });

  it("updates a recurrence template through the authenticated GAC endpoint", async () => {
    executeGac.mockResolvedValue({ recurrenceTemplateId: "template-1" as RecurrenceTemplateId });

    await expect(
      updateRecurrenceTemplate("template-1" as RecurrenceTemplateId, { recurrenceData })
    ).resolves.toBe("template-1");
    expect(executeGac).toHaveBeenCalledWith(
      EndpointType.UPDATE_RECURRENCE_TEMPLATE,
      { recurrenceTemplateId: "template-1", eventData: null, recurrenceData },
      { attachAuth: true }
    );
  });

  it("deletes a recurrence template through the authenticated GAC endpoint", async () => {
    executeGac.mockResolvedValue({ recurrenceTemplateId: "template-1" as RecurrenceTemplateId });

    await expect(deleteRecurrenceTemplate("template-1" as RecurrenceTemplateId)).resolves.toBe("template-1");
    expect(executeGac).toHaveBeenCalledWith(
      EndpointType.DELETE_RECURRENCE_TEMPLATE,
      { recurrenceTemplateId: "template-1" },
      { attachAuth: true }
    );
  });

  it("propagates authenticated GAC failures from event-data updates", async () => {
    mockExistingTemplate();
    executeGac.mockRejectedValue(new Error("Forbidden"));

    await expect(
      updateRecurrenceTemplateEventData("template-1" as RecurrenceTemplateId, { paused: true })
    ).rejects.toThrow("Forbidden");
  });

  it("propagates authenticated GAC failures from recurrence-data updates", async () => {
    mockExistingTemplate();
    executeGac.mockRejectedValue(new Error("Forbidden"));

    await expect(
      updateRecurrenceTemplateRecurrenceData("template-1" as RecurrenceTemplateId, { recurrenceAmount: 4 })
    ).rejects.toThrow("Forbidden");
  });
});
