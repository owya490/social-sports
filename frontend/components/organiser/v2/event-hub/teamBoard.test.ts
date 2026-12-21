import { OrderId, TicketId } from "@/interfaces/EventTypes";
import { EMPTY_ORDER_DEFAULTS, OrderAndTicketStatus } from "@/interfaces/OrderTypes";
import { EMPTY_TICKET } from "@/interfaces/TicketTypes";
import { teamBoardFromStored } from "@/services/src/events/eventTeams/teamBoardDocument";
import {
  autoFillTeams,
  boardMatchesOrders,
  buildTeamCsvRows,
  removeTeam,
  ticketsFromOrders,
  updateTicket,
  visibleBoard,
  type TeamBoard,
} from "./teamBoard";

const teams: TeamBoard["teams"] = [
  { id: "red", name: "Red", targetSize: 1 },
  { id: "blue", name: "Blue", targetSize: 1 },
];
const orderId = "order1" as OrderId;
const order = { ...EMPTY_ORDER_DEFAULTS, orderId, fullName: "Pat", tickets: ["a", "b"] as TicketId[] };
const first = { ...EMPTY_TICKET, orderId, ticketId: order.tickets[0], eventTicketTypeName: "Adult" };
const second = { ...first, ticketId: order.tickets[1] };
const tickets = ticketsFromOrders(new Map([[order, [second, first]]]));
const board: TeamBoard = {
  teams,
  assignments: {
    a: { teamId: "red", label: "Goalie" },
    b: { teamId: "blue", label: "Point guard" },
  },
};

describe("ticket assignments", () => {
  it("requires an approved order and a unique approved ticket", () => {
    const pending = { ...order, status: OrderAndTicketStatus.PENDING };
    const rejected = { ...second, status: OrderAndTicketStatus.REJECTED };
    expect(ticketsFromOrders(new Map([[order, []]]))).toEqual([]);
    expect(ticketsFromOrders(new Map([[pending, [first]]]))).toEqual([]);
    expect(ticketsFromOrders(new Map([[order, [first, first, rejected]]]))).toEqual([tickets[0]]);
    expect(tickets.map((ticket) => ticket.ticketId)).toEqual(["a", "b"]);
  });

  it("converts old order counts once and limits them to approved tickets", () => {
    const legacy = teamBoardFromStored({ teams, assignments: { order1: { red: 1, blue: 3 }, gone: "red" } });
    expect(boardMatchesOrders(legacy, tickets)).toBe(false);
    const converted = visibleBoard(legacy, tickets);
    expect(converted).toEqual({
      teams,
      assignments: { a: { teamId: "red", label: "" }, b: { teamId: "blue", label: "" } },
    });
    expect(boardMatchesOrders(teamBoardFromStored(converted), tickets)).toBe(true);
  });

  it("removes only the refunded ticket and leaves a replacement unassigned", () => {
    const next = ticketsFromOrders(new Map([[order, [second, { ...first, ticketId: "c" as TicketId }]]]));
    expect(boardMatchesOrders(board, next)).toBe(false);
    expect(visibleBoard(board, next).assignments).toEqual({ b: board.assignments.b });
    expect(visibleBoard(board, []).assignments).toEqual({});
    expect(boardMatchesOrders(board, [...tickets, next[1]])).toBe(true);
  });

  it("saves independent labels and keeps them through moves and team deletion", () => {
    const edited = updateTicket(board, first.ticketId, { label: "Setter / Captain" });
    const moved = updateTicket(edited, first.ticketId, { teamId: "blue" });
    expect(teamBoardFromStored(moved).assignments).toEqual({
      a: { teamId: "blue", label: "Setter / Captain" },
      b: board.assignments.b,
    });
    const removed = removeTeam(moved, "blue");
    expect(removed.assignments.a).toEqual({ teamId: null, label: "Setter / Captain" });
    expect(updateTicket(removed, first.ticketId, { label: "" }).assignments.a).toBeUndefined();
  });

  it("fills open places and keeps labels with tickets when reshuffling", () => {
    const open = updateTicket(board, second.ticketId, { teamId: null });
    expect(autoFillTeams(open, tickets, { reshuffle: false })).toEqual(board);
    const shuffled = autoFillTeams(board, tickets, { reshuffle: true, random: () => 0 });
    expect(shuffled.assignments).toEqual({
      a: { teamId: "blue", label: "Goalie" },
      b: { teamId: "red", label: "Point guard" },
    });
    const limited = autoFillTeams(removeTeam(board, "blue"), tickets, { reshuffle: false });
    expect(limited.assignments.b.teamId).toBeNull();
  });

  it("exports each ticket and escapes quotes and formula prefixes in labels", () => {
    const edited = updateTicket(board, second.ticketId, { teamId: null, label: '=1+"2"' });
    expect(buildTeamCsvRows(edited, tickets)).toMatchObject([
      { team: "Red", ticketId: "a", ticketType: "Adult", label: "Goalie" },
      { team: "Unassigned", ticketId: "b", label: "'=1+\"\"2\"\"" },
    ]);
  });
});
