import { EventId, NewEventData } from "@/interfaces/EventTypes";
import { EndpointType } from "@/interfaces/FunctionsTypes";
import { ConflictError } from "@/interfaces/exceptions/ConflictError";
import {
  EMPTY_RECURRENCE_TEMPLATE,
  Frequency,
  NewRecurrenceFormData,
  RecurrenceDateStatus,
  RecurrenceSchedule,
  RecurrenceTemplateId,
} from "@/interfaces/RecurringEventTypes";
import { UserId } from "@/interfaces/UserTypes";
import { Timestamp } from "firebase/firestore";
import { executeGlobalAppControllerFunction } from "../src/functions/functionsUtils";
import {
  createRecurrenceSession,
  createRecurrenceTemplate,
  deleteRecurrenceTemplate,
  getOrganiserRecurrenceTemplates,
  getRecurrenceOverview,
  getRecurrencePatternLabel,
  findSeriesDateClash,
  updateRecurrenceTemplate,
} from "../src/recurringEvents/recurringEventsService";
import { findRecurrenceTemplateDoc } from "../src/recurringEvents/recurringEventsUtils";
import { getPrivateUserById } from "../src/users/usersService";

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

describe("recurrence schedule readers", () => {
  const now = Date.parse("2026-09-21T08:00:00Z");
  const template = {
    ...EMPTY_RECURRENCE_TEMPLATE,
    eventData: {
      ...EMPTY_RECURRENCE_TEMPLATE.eventData,
      startDate: Timestamp.fromDate(new Date("2026-09-21T09:00:00Z")),
      endDate: Timestamp.fromDate(new Date("2026-09-21T11:00:00Z")),
      registrationDeadline: Timestamp.fromMillis(now),
      isActive: true,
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

  it("does not call a deactivated series paused", () => {
    const published = {
      ...template,
      eventData: { ...template.eventData, isActive: false },
      recurrenceData: { ...template.recurrenceData, recurrenceEnabled: false },
      schedule: {
        ...schedule,
        dates: { "2026-09-28": { status: RecurrenceDateStatus.CREATED, eventId: "event-1" as EventId } },
      },
    };

    expect(getRecurrenceOverview(published, now).status).toBe("All sessions created");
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

  it.each([
    ["a scheduled date", "2026-09-28T09:00:00Z", true, true],
    // 23:30 on 27 September in UTC is 28 September in Sydney.
    ["a scheduled date in the time zone of the series", "2026-09-27T23:30:00Z", true, true],
    ["a cancelled date", "2026-09-29T09:00:00Z", true, false],
    ["a day with no date", "2026-09-30T09:00:00Z", true, false],
    ["another time on the same day", "2026-09-21T10:00:00Z", true, false],
    ["a scheduled date of a paused series", "2026-09-28T09:00:00Z", false, false],
    ["a scheduled date that ended", "2026-09-14T09:00:00Z", true, false],
  ])("finds a clash when a session moves to %s", async (_, to, recurrenceEnabled, clashes) => {
    jest.useFakeTimers({ now });
    const eventId = "event-1" as EventId;
    const series = {
      ...template,
      recurrenceData: { ...template.recurrenceData, recurrenceEnabled },
      schedule: {
        ...schedule,
        dates: {
          "2026-09-14": { status: RecurrenceDateStatus.SCHEDULED },
          "2026-09-21": { status: RecurrenceDateStatus.CREATED, eventId },
          "2026-09-28": { status: RecurrenceDateStatus.SCHEDULED },
          "2026-09-29": { status: RecurrenceDateStatus.CANCELLED },
        },
      },
    };
    const other = { ...series, schedule: { ...schedule, dates: { "2026-09-30": { status: RecurrenceDateStatus.SCHEDULED } } } };
    (getPrivateUserById as jest.Mock).mockResolvedValue({ recurrenceTemplates: ["missing", "other", "series"] });
    findTemplate.mockImplementation(async (id) => {
      if ((id as string) === "missing") throw new Error("Not found");
      return { data: () => ((id as string) === "series" ? series : other) } as unknown as Awaited<ReturnType<typeof findTemplate>>;
    });

    const clash = await findSeriesDateClash("user" as UserId, eventId, new Date("2026-09-21T09:00:00Z"), new Date(to));

    expect(clash).toEqual(clashes
      ? { recurrenceTemplateId: "series", date: "2026-09-28" }
      : undefined);
    jest.useRealTimers();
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

  it("creates a recurrence template through the authenticated GAC endpoint", async () => {
    const id = "template-1" as RecurrenceTemplateId;
    const response = { recurrenceTemplateId: id, version: 1 };
    const startDate = Timestamp.fromDate(new Date(2027, 0, 31, 9, 5));
    executeGac.mockResolvedValue(response);

    await expect(
      createRecurrenceTemplate(
        id,
        { ...eventData, startDate },
        { ...recurrenceData, frequency: Frequency.MONTHLY },
        "09:05"
      )
    ).resolves.toEqual(response);
    expect(executeGac).toHaveBeenCalledWith(
      EndpointType.CREATE_RECURRENCE_TEMPLATE,
      {
        recurrenceTemplateId: id,
        eventData: {
          organiserId: "organiser-1",
          startDate: startDate.toDate(),
          endDate: date.toDate(),
          registrationDeadline: date.toDate(),
        },
        dates: ["2027-01-31", "2027-02-28", "2027-03-31"],
        startTime: "09:05",
        timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone,
        createDaysBefore: 3,
        recurrenceEnabled: true,
        reservedSlots: undefined,
        pattern: { frequency: Frequency.MONTHLY, startDate: "2027-01-31", endDate: "2027-03-31" },
      },
      { attachAuth: true }
    );
  });

  it("sends the chosen dates in place of the pattern dates, and always the pattern", async () => {
    const startDate = Timestamp.fromDate(new Date(2027, 2, 1, 19, 0));
    const id = "template-1" as RecurrenceTemplateId;
    const create = (dates?: string[]) =>
      createRecurrenceTemplate(id, { ...eventData, startDate }, { ...recurrenceData, dates }, "19:00");
    const pattern = { frequency: Frequency.WEEKLY, startDate: "2027-03-01", endDate: "2027-03-15" };

    await create();
    await create(["2027-03-01", "2027-03-03", "2027-03-18"]);
    await create(["2027-03-01", "2027-03-03", "2027-03-18"]);

    const [unchanged, custom, retry] = executeGac.mock.calls.map((call) => JSON.stringify(call[1]));
    // The server hashes the full request, so an untouched series must send the same text as before.
    expect(unchanged).toBe(JSON.stringify({
      recurrenceTemplateId: id,
      eventData: {
        ...eventData,
        startDate: startDate.toDate(),
        endDate: eventData.endDate.toDate(),
        registrationDeadline: eventData.registrationDeadline.toDate(),
      },
      dates: ["2027-03-01", "2027-03-08", "2027-03-15"],
      startTime: "19:00",
      timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone,
      createDaysBefore: 3,
      recurrenceEnabled: true,
      pattern,
    }));
    expect(JSON.parse(custom)).toMatchObject({ dates: ["2027-03-01", "2027-03-03", "2027-03-18"], pattern });
    expect(retry).toBe(custom);
  });

  it("keeps the entered time for later weeks when daylight saving moves the first start forward", async () => {
    const startDate = Timestamp.fromDate(new Date(2027, 9, 3, 3, 30));
    const id = "template-1" as RecurrenceTemplateId;
    await createRecurrenceTemplate(id, { ...eventData, startDate }, recurrenceData, "02:30");

    expect(executeGac.mock.calls[0][1]).toMatchObject({
      startTime: "02:30",
      dates: ["2027-10-03", "2027-10-10", "2027-10-17"],
      eventData: { startDate: startDate.toDate() },
    });
  });

  it("repeats the same create once after a lost response and keeps the publication warning", async () => {
    const id = "template-1" as RecurrenceTemplateId;
    const response = { recurrenceTemplateId: id, schedule: { dates: {}, version: 2 }, warning: "PUBLICATION_INCOMPLETE" };
    executeGac.mockRejectedValueOnce(new TypeError("Failed to fetch")).mockResolvedValueOnce(response);

    await expect(createRecurrenceTemplate(id, eventData, recurrenceData, "10:00")).resolves.toEqual(response);
    expect(executeGac).toHaveBeenCalledTimes(2);
    expect(executeGac.mock.calls[1]).toEqual(executeGac.mock.calls[0]);
    expect(findTemplate).not.toHaveBeenCalled();
  });

  it("propagates a changed request conflict without retrying or reading Firestore", async () => {
    const id = "template-1" as RecurrenceTemplateId;
    const error = new ConflictError("This series already exists.");
    executeGac.mockRejectedValue(error);

    await expect(createRecurrenceTemplate(id, eventData, recurrenceData, "10:00")).rejects.toBe(error);
    expect(executeGac).toHaveBeenCalledTimes(1);
    expect(findTemplate).not.toHaveBeenCalled();
  });

  it("stops after one retry if both responses are lost", async () => {
    const error = new TypeError("Failed to fetch");
    executeGac.mockRejectedValue(error);

    await expect(createRecurrenceTemplate("template-1" as RecurrenceTemplateId, eventData, recurrenceData, "10:00"))
      .rejects.toBe(error);
    expect(executeGac).toHaveBeenCalledTimes(2);
  });

  it("sends the loaded version with schedule edits and returns the published version", async () => {
    const id = "template-1" as RecurrenceTemplateId;
    const changes = { startTime: "19:00", scheduledDates: ["2026-09-21"], cancelDates: ["2026-09-28"] };
    const response = { recurrenceTemplateId: id, version: 8 };
    executeGac.mockResolvedValue(response);

    await expect(updateRecurrenceTemplate(id, 6, changes)).resolves.toEqual(response);
    expect(executeGac).toHaveBeenCalledWith(
      EndpointType.UPDATE_RECURRENCE_TEMPLATE,
      expect.objectContaining({ recurrenceTemplateId: id, version: 6, ...changes }),
      { attachAuth: true }
    );
  });

  it("creates the session of one date through the authenticated GAC endpoint", async () => {
    const id = "template-1" as RecurrenceTemplateId;
    const response = { recurrenceTemplateId: id, eventId: "event-1", version: 7 };
    executeGac.mockResolvedValue(response);

    await expect(createRecurrenceSession(id, "2026-09-21", 6)).resolves.toEqual(response);
    expect(executeGac).toHaveBeenCalledWith(
      EndpointType.CREATE_RECURRENCE_SESSION,
      { recurrenceTemplateId: id, date: "2026-09-21", version: 6 },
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

  it("sends event and schedule edits together without re-reading the series", async () => {
    const id = "template-1" as RecurrenceTemplateId;
    const error = new Error("Conflict");
    executeGac.mockRejectedValue(error);

    await expect(updateRecurrenceTemplate(id, 6, {
      eventData: { paused: true, endDate: date },
      createDaysBefore: 4,
    })).rejects.toBe(error);
    expect(findTemplate).not.toHaveBeenCalled();
    expect(executeGac).toHaveBeenCalledWith(
      EndpointType.UPDATE_RECURRENCE_TEMPLATE,
      { recurrenceTemplateId: id, version: 6, createDaysBefore: 4, eventData: { paused: true, endDate: date.toDate() } },
      { attachAuth: true }
    );
  });
});

describe("getOrganiserRecurrenceTemplates", () => {
  it("loads all series at the same time, keeps their order and skips a missing series", async () => {
    (getPrivateUserById as jest.Mock).mockResolvedValue({ recurrenceTemplates: ["first", "missing", "last"] });
    const finish = new Map<string, () => void>();
    findTemplate.mockReset();
    findTemplate.mockImplementation(
      (id) =>
        new Promise((resolve, reject) => {
          finish.set(id, () =>
            id === "missing"
              ? reject(new Error("No Recurrence Template found in any subcollection"))
              : resolve({ data: () => EMPTY_RECURRENCE_TEMPLATE } as never)
          );
        })
    );

    const loading = getOrganiserRecurrenceTemplates("organiser" as UserId);
    await Promise.resolve();
    await Promise.resolve();
    expect([...finish.keys()]).toEqual(["first", "missing", "last"]);
    ["last", "missing", "first"].forEach((id) => finish.get(id)?.());

    expect((await loading).map(({ recurrenceTemplateId }) => recurrenceTemplateId)).toEqual(["first", "last"]);
  });
});
