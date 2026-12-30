import { Children, isValidElement, ReactElement, ReactNode } from "react";
import { ConflictError } from "@/interfaces/exceptions/ConflictError";
import { RecurrenceTemplateId } from "@/interfaces/RecurringEventTypes";
import { deleteRecurrenceTemplate } from "@/services/src/recurringEvents/recurringEventsService";
import { RecurringTemplateDeleteButton } from "./RecurringTemplateDeleteButton";

jest.mock("next/navigation", () => ({ useRouter: () => ({ push: jest.fn() }) }));
jest.mock("@/observability/logger", () => ({ Logger: jest.fn(() => ({ error: jest.fn() })) }));
jest.mock("@/services/src/recurringEvents/recurringEventsService", () => ({ deleteRecurrenceTemplate: jest.fn() }));

type ButtonElement = ReactElement<{ children?: ReactNode; onClick: () => void }>;

function buttons(node: ReactNode): ButtonElement[] {
  return Children.toArray(node).flatMap((child) => {
    if (!isValidElement(child)) return [];
    const element = child as ButtonElement;
    return [...(element.type === "button" ? [element] : []), ...buttons(element.props.children)];
  });
}

it.each([
  [new ConflictError("The series is held. Contact support"), "The series is held. Contact support"],
  [new Error("Server detail"), "Could not delete this series. Try again."],
])("explains a failed template delete: %s", async (failure, shown) => {
  const setState = jest.fn();
  const useState = jest.spyOn(jest.requireActual<typeof import("react")>("react"), "useState")
    .mockImplementation((initial?: unknown) => [initial, setState]);
  jest.mocked(deleteRecurrenceTemplate).mockRejectedValue(failure);

  const view = RecurringTemplateDeleteButton({
    recurrenceTemplateId: "series-1" as RecurrenceTemplateId,
    templateName: "Social tennis",
  });
  useState.mockRestore();
  buttons(view).find((button) => button.props.children === "Delete series")!.props.onClick();
  await new Promise(setImmediate);

  expect(setState).toHaveBeenLastCalledWith(shown);
});
