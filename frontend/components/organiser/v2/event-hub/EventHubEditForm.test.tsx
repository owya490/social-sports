import { EventId } from "@/interfaces/EventTypes";
import { RecurrenceTemplateId } from "@/interfaces/RecurringEventTypes";
import { UserId } from "@/interfaces/UserTypes";
import { findSeriesDateClash } from "@/services/src/recurringEvents/recurringEventsService";
import { Timestamp } from "firebase/firestore";
import { Children, isValidElement, ReactElement, ReactNode } from "react";
import { EventHubEditForm } from "./EventHubEditForm";
import { EventHubScheduleFields } from "./EventHubScheduleFields";
import { EventHubGhostButton } from "./EventHubStage";

jest.mock("@/config/SportsConfig", () => ({ SPORTS_CONFIG: {} }));
jest.mock("@/services/src/maps/mapsService", () => ({ useGoogleMapsScript: () => undefined }));
jest.mock("@/services/src/recurringEvents/recurringEventsService", () => ({ findSeriesDateClash: jest.fn() }));
jest.mock("./EventHubDescriptionEditor", () => ({ EventHubDescriptionEditor: () => null }));

const findClash = jest.mocked(findSeriesDateClash);

function findAll(node: ReactNode, type: unknown): ReactElement<any>[] {
  return Children.toArray(node).flatMap((child) =>
    isValidElement<{ children?: ReactNode }>(child)
      ? [...(child.type === type ? [child] : []), ...findAll(child.props.children, type)]
      : []
  );
}

describe("EventHubEditForm start date", () => {
  const at = (date: string) => Timestamp.fromDate(new Date(`${date}T08:00:00Z`));
  const clash = { recurrenceTemplateId: "series" as RecurrenceTemplateId, date: "2099-03-09" };
  const updateData = jest.fn();
  const onStateChange = jest.fn();

  // Calls the component as a function, with state that lasts between calls.
  function mount(series = false) {
    const react = jest.requireActual<typeof import("react")>("react");
    const state: unknown[] = [];
    let index = 0;
    jest.spyOn(react, "useEffect").mockImplementation((effect) => void effect());
    jest.spyOn(react, "useRef").mockImplementation(() => ({ current: null }));
    jest.spyOn(react, "useState").mockImplementation((initial?: unknown) => {
      const slot = index++;
      if (!(slot in state)) state[slot] = initial;
      return [state[slot], (next: unknown) => (state[slot] = next)];
    });
    const render = () => {
      index = 0;
      return EventHubEditForm({
        eventId: "event-1" as EventId, organiserId: "user" as UserId, eventName: "Badminton", eventDescription: "",
        eventStartDate: at("2099-03-02"), eventEndDate: at("2099-03-03"), eventLocation: "Hall", eventSport: "badminton",
        eventRegistrationDeadline: at("2099-03-02"), eventEventLink: "", isActive: true, series,
        updateData, onSaved: jest.fn(), onStateChange,
      });
    };
    return {
      moveTo: (startDate: Timestamp) => findAll(render(), EventHubScheduleFields)[0].props.onChange({
        startDate, endDate: at("2099-03-20"), registrationDeadline: at("2099-03-02"), hasBlockingWarning: false,
      }),
      save: async () => {
        findAll(render(), "form")[0].props.onSubmit({ preventDefault: () => {} });
        await new Promise(setImmediate);
      },
      saveAnyway: () => findAll(render(), EventHubGhostButton)[0],
    };
  }

  beforeEach(() => {
    findClash.mockReset().mockResolvedValue(undefined);
    updateData.mockReset().mockResolvedValue(undefined);
  });
  afterEach(() => jest.restoreAllMocks());

  it("warns before it saves a session on a scheduled day of its series, and checks again on each save", async () => {
    const form = mount();
    findClash.mockResolvedValueOnce(clash);
    form.moveTo(at("2099-03-09"));
    await form.save();
    expect(updateData).not.toHaveBeenCalled();
    expect(form.saveAnyway()).toBeDefined();
    expect(onStateChange).toHaveBeenLastCalledWith({ dirty: true, saving: false, canSave: true });

    await form.save();
    expect(findClash).toHaveBeenCalledTimes(2);
    expect(updateData).toHaveBeenCalledTimes(1);
  });

  it("saves without another check after Save anyway", async () => {
    const form = mount();
    findClash.mockResolvedValue(clash);
    form.moveTo(at("2099-03-09"));
    await form.save();
    form.saveAnyway().props.onClick();
    await new Promise(setImmediate);

    expect(findClash).toHaveBeenCalledTimes(1);
    expect(updateData).toHaveBeenCalledWith("event-1", expect.objectContaining({ startDate: at("2099-03-09") }));
  });

  // A date input that is empty gives an invalid date.
  it.each([at("2099-03-10"), Timestamp.fromMillis(NaN)])("removes the warning when the start changes", async (start) => {
    const form = mount();
    findClash.mockResolvedValueOnce(clash);
    form.moveTo(at("2099-03-09"));
    await form.save();
    form.moveTo(start);

    expect(form.saveAnyway()).toBeUndefined();
  });

  it("saves when the series cannot be read", async () => {
    const form = mount();
    findClash.mockRejectedValueOnce(new Error("offline"));
    form.moveTo(at("2099-03-09"));
    await form.save();

    expect(updateData).toHaveBeenCalledTimes(1);
  });

  it("does not check the dates of a series when the series itself is edited", async () => {
    const form = mount(true);
    form.moveTo(at("2099-03-09"));
    await form.save();

    expect(findClash).not.toHaveBeenCalled();
    expect(updateData).toHaveBeenCalledTimes(1);
  });
});
