import { renderToStaticMarkup } from "react-dom/server";
import TicketCountSelect from "./TicketCountSelect";

it.each([
  [1, true, false],
  [2, false, false],
  [5, false, true],
] as const)("limits the quantity buttons at %i tickets", (value, atStart, atEnd) => {
  const html = renderToStaticMarkup(
    <TicketCountSelect label="Ticket" value={value} options={[1, 2, 5]} onChange={jest.fn()} />
  );
  const buttons = html.match(/<button[^>]+>/g) ?? [];
  expect(buttons).toHaveLength(2);
  expect(buttons[0]?.includes("disabled=")).toBe(atStart);
  expect(buttons[1]?.includes("disabled=")).toBe(atEnd);
});
