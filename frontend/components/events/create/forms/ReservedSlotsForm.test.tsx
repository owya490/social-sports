import { renderToStaticMarkup } from "react-dom/server";
import { Input } from "@material-tailwind/react";
import { ReservedSlotsForm } from "./ReservedSlotsForm";

jest.mock("@material-tailwind/react", () => ({ Input: jest.fn(() => null) }));

describe("ReservedSlotsForm", () => {
  const attendee = { email: "player@example.com", name: "Player", slots: 2 };

  function renderSlots(count: string, maxCapacity?: number, setState = jest.fn()) {
    const setReservedSlots = jest.fn();
    const react = jest.requireActual<typeof import("react")>("react");
    const state = jest.spyOn(react, "useState")
      .mockReturnValueOnce(["other@example.com", jest.fn()])
      .mockReturnValueOnce(["Other", jest.fn()])
      .mockReturnValueOnce([count, jest.fn()])
      .mockImplementation((initial?: unknown) => [initial === String(attendee.slots) ? count : initial, setState]);
    jest.mocked(Input).mockClear();
    try {
      renderToStaticMarkup(<ReservedSlotsForm
          reservedSlots={[attendee]}
          setReservedSlots={setReservedSlots}
          maxCapacity={maxCapacity}
        />);
    } finally {
      state.mockRestore();
    }
    const [add, edit] = jest.mocked(Input).mock.calls.map(([props]) => props).filter(({ type }) => type === "number");
    add.onKeyDown!({ key: "Enter", preventDefault: () => {} } as React.KeyboardEvent<HTMLInputElement>);
    edit.onBlur!({} as React.FocusEvent<HTMLInputElement>);
    return setReservedSlots;
  }

  it.each(["", "0", "-1", "1.5"])("rejects %p when adding or editing a reservation", (count) => {
    expect(renderSlots(count)).not.toHaveBeenCalled();
  });

  it("adds and edits a whole number of slots", () => {
    const setReservedSlots = renderSlots("3");
    expect(setReservedSlots).toHaveBeenCalledWith([attendee, { email: "other@example.com", name: "Other", slots: 3 }]);
    expect(setReservedSlots).toHaveBeenCalledWith([{ ...attendee, slots: 3 }]);
  });

  it("does not report a change when the slot number stays the same", () => {
    expect(renderSlots(String(attendee.slots))).not.toHaveBeenCalledWith([attendee]);
  });

  it("does not add spots above the event capacity", () => {
    const setState = jest.fn();
    renderSlots("3", 4, setState);
    expect(setState).toHaveBeenCalledWith("Cannot exceed event capacity (4 spots)");
  });
});
