import { DEFAULT_RECURRENCE_FORM_DATA } from "@/interfaces/RecurringEventTypes";
import { Children, ComponentProps, EffectCallback, isValidElement, ReactElement, ReactNode } from "react";
import { CreateEventRecurrenceModal } from "./CreateEventRecurrenceModal";
import { RecurringEventsForm } from "./forms/RecurringEventsForm";

jest.mock("./forms/RecurringEventsForm", () => ({ RecurringEventsForm: () => null }));

type AnyElement = ReactElement<{
  children?: ReactNode;
  role?: string;
  hasUnsavedChanges?: boolean;
  onClick: () => void;
}>;

function findAll(node: ReactNode, type: unknown): AnyElement[] {
  return Children.toArray(node).flatMap((child) => {
    if (!isValidElement(child)) return [];
    const element = child as AnyElement;
    return [...(element.type === type ? [element] : []), ...findAll(element.props.children, type)];
  });
}

describe("CreateEventRecurrenceModal", () => {
  // Calls the panel and its body as functions, with state that lasts between calls.
  function mount() {
    const state: unknown[] = [];
    let index = 0;
    const react = jest.requireActual<typeof import("react")>("react");
    jest.spyOn(react, "useState").mockImplementation((initial?: unknown) => {
      const slot = index++;
      if (!(slot in state)) state[slot] = initial;
      return [state[slot], (next: unknown) => {
        state[slot] = next;
      }];
    });
    jest.spyOn(react, "useEffect").mockImplementation((effect: EffectCallback) => {
      effect();
    });
    const onSave = jest.fn();
    const render = () => {
      index = 0;
      const panel = CreateEventRecurrenceModal({
        open: true,
        onClose: jest.fn(),
        startDate: "2027-03-01",
        value: DEFAULT_RECURRENCE_FORM_DATA,
        onSave,
        onCancelEnable: jest.fn(),
      }) as AnyElement;
      const body = panel.props.children as AnyElement;
      const content = (body.type as (props: unknown) => AnyElement)(body.props);
      return { panel, content };
    };
    const form = () => findAll(render().content, RecurringEventsForm)[0].props as unknown as
      ComponentProps<typeof RecurringEventsForm> & { onPendingDateChange: (date: string) => void };
    return {
      onSave,
      form,
      unsaved: () => {
        render();
        return render().panel.props.hasUnsavedChanges;
      },
      save: () => findAll(render().content, "button")
        .find((button) => button.props.children === "Save recurrence")!.props.onClick(),
      message: () => findAll(render().content, "p").find((p) => p.props.role === "status")!.props.children,
    };
  }

  afterEach(() => jest.restoreAllMocks());

  it("does not save while a date is in the field and not added", () => {
    const panel = mount();
    panel.form().onPendingDateChange("2027-03-03");
    panel.save();
    expect(panel.onSave).not.toHaveBeenCalled();
    expect(panel.message()).toBe('Select "Add date", or clear the date.');

    panel.form().onPendingDateChange("");
    panel.save();
    expect(panel.onSave).toHaveBeenCalledTimes(1);
  });

  it("asks before it closes only after the dates change", () => {
    const panel = mount();
    expect(panel.unsaved()).toBe(false);
    panel.form().setRecurrenceData({ ...panel.form().newRecurrenceData, createDaysBefore: 3 });
    expect(panel.unsaved()).toBe(false);
    panel.form().setRecurrenceData({ ...panel.form().newRecurrenceData, dates: ["2027-03-01"] });
    expect(panel.unsaved()).toBe(true);
  });
});
