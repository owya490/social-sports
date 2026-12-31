import { EventTeam, OrderId, StoredTeamBoard, TeamBoard, TicketId } from "@/interfaces/EventTypes";
import { Order, OrderAndTicketStatus } from "@/interfaces/OrderTypes";
import { Ticket } from "@/interfaces/TicketTypes";
import { ulid } from "ulid";

export type { StoredTeamBoard, TeamBoard };

export type TeamTicket = {
  orderId: OrderId;
  fullName: string;
  email: string;
  ticketId: TicketId;
  ticketType: string;
};

export const EMPTY_TEAM_BOARD: TeamBoard = { teams: [], assignments: {} };

export const TEAM_CSV_HEADERS = [
  { label: "Team", key: "team" },
  { label: "Name", key: "name" },
  { label: "Email", key: "email" },
  { label: "Ticket ID", key: "ticketId" },
  { label: "Ticket type", key: "ticketType" },
  { label: "Label", key: "label" },
];

export function newTeamId(): string {
  return `tem_${ulid()}`;
}

export function ticketsFromOrders(orderTicketsMap: Map<Order, Ticket[]>): TeamTicket[] {
  const approved = new Map<TicketId, TeamTicket>();
  orderTicketsMap.forEach((tickets, order) => {
    if (order.status !== OrderAndTicketStatus.APPROVED) return;
    for (const ticket of tickets) {
      if (!ticket.ticketId || ticket.status !== OrderAndTicketStatus.APPROVED || ticket.orderId !== order.orderId) continue;
      approved.set(ticket.ticketId, {
        ticketId: ticket.ticketId,
        ticketType: ticket.eventTicketTypeName?.trim() || "",
        orderId: order.orderId,
        fullName: order.fullName?.trim() || "Attendee",
        email: order.email?.trim() || "",
      });
    }
  });
  return Array.from(approved.values()).sort((a, b) =>
    a.fullName.localeCompare(b.fullName, undefined, { sensitivity: "base" }) ||
    a.ticketId.localeCompare(b.ticketId, "en")
  );
}

export function visibleBoard(board: StoredTeamBoard, tickets: TeamTicket[]): TeamBoard {
  const teamIds = new Set(board.teams.map((team) => team.id));
  const assignments: TeamBoard["assignments"] = {};
  for (const { ticketId } of tickets) {
    const assignment = board.assignments[ticketId];
    if (!assignment) continue;
    const { teamId, label } = assignment;
    if (teamId && teamIds.has(teamId)) assignments[ticketId] = assignment;
    else if (label) assignments[ticketId] = teamId === null ? assignment : { teamId: null, label };
  }

  // Old boards only identify orders. Use ticket ID order so all clients select the same tickets.
  if (board.legacyOrders) {
    const byOrder = new Map<string, TicketId[]>();
    for (const { orderId, ticketId } of tickets) {
      if (board.assignments[ticketId]) continue;
      const ids = byOrder.get(orderId) ?? [];
      ids.push(ticketId);
      byOrder.set(orderId, ids);
    }
    for (const [orderId, split] of Object.entries(board.legacyOrders)) {
      const ids = byOrder.get(orderId) ?? [];
      const counts = typeof split === "string" ? { [split]: ids.length } : split;
      let index = 0;
      for (const [teamId, count] of Object.entries(counts)) {
        if (!teamIds.has(teamId)) continue;
        for (let i = 0; i < count && index < ids.length; i++) {
          assignments[ids[index++]] = { teamId, label: "" };
        }
      }
    }
  }
  return { teams: board.teams, assignments };
}

export function boardMatchesOrders(board: StoredTeamBoard, tickets: TeamTicket[]): boolean {
  if (board.legacyOrders) return false;
  const { assignments } = visibleBoard(board, tickets);
  return Object.entries(board.assignments).every(([id, assignment]) => assignments[id] === assignment);
}

export function addTeam(board: TeamBoard, name: string, targetSize: number | null, id: string): TeamBoard {
  const trimmed = name.trim();
  return {
    ...board,
    teams: [
      ...board.teams,
      {
        id,
        name: trimmed || `Team ${board.teams.length + 1}`,
        targetSize: targetSize && targetSize > 0 ? targetSize : null,
      },
    ],
  };
}

export function renameTeam(board: TeamBoard, teamId: string, name: string): TeamBoard {
  return {
    ...board,
    teams: board.teams.map((team) => (team.id === teamId ? { ...team, name } : team)),
  };
}

export function setTeamTargetSize(board: TeamBoard, teamId: string, targetSize: number | null): TeamBoard {
  const next = targetSize && targetSize > 0 ? targetSize : null;
  return {
    ...board,
    teams: board.teams.map((team) => (team.id === teamId ? { ...team, targetSize: next } : team)),
  };
}

export function updateTicket(
  board: TeamBoard,
  ticketId: TicketId,
  change: Partial<TeamBoard["assignments"][string]>
): TeamBoard {
  const assignments = { ...board.assignments };
  const assignment = { ...(assignments[ticketId] ?? { teamId: null, label: "" }), ...change };
  if (assignment.teamId || assignment.label) assignments[ticketId] = assignment;
  else delete assignments[ticketId];
  return { ...board, assignments };
}

export function removeTeam(board: TeamBoard, teamId: string): TeamBoard {
  const assignments = { ...board.assignments };
  for (const [id, assignment] of Object.entries(assignments)) {
    if (assignment.teamId !== teamId) continue;
    if (assignment.label) assignments[id] = { ...assignment, teamId: null };
    else delete assignments[id];
  }
  return { teams: board.teams.filter((team) => team.id !== teamId), assignments };
}

function shuffle<T>(items: T[], random: () => number): T[] {
  const next = [...items];
  for (let i = next.length - 1; i > 0; i -= 1) {
    const j = Math.floor(random() * (i + 1));
    const swap = next[i];
    next[i] = next[j];
    next[j] = swap;
  }
  return next;
}

export function autoFillTeams(
  board: TeamBoard,
  tickets: TeamTicket[],
  options: { reshuffle: boolean; random?: () => number }
): TeamBoard {
  const assignments = { ...board.assignments };
  const counts = new Map(board.teams.map((team) => [team.id, 0]));
  const pool = tickets.filter(({ ticketId }) => {
    const assignment = assignments[ticketId];
    if (!assignment?.teamId) return true;
    if (options.reshuffle) {
      if (assignment.label) assignments[ticketId] = { ...assignment, teamId: null };
      else delete assignments[ticketId];
      return true;
    }
    counts.set(assignment.teamId, (counts.get(assignment.teamId) ?? 0) + 1);
    return false;
  });

  for (const { ticketId } of shuffle(pool, options.random ?? Math.random)) {
    let choice: EventTeam | undefined;
    let smallest = Infinity;
    for (const team of board.teams) {
      const count = counts.get(team.id) ?? 0;
      if (count < smallest && (team.targetSize === null || count < team.targetSize)) {
        choice = team;
        smallest = count;
      }
    }
    if (!choice) break;
    assignments[ticketId] = { teamId: choice.id, label: assignments[ticketId]?.label ?? "" };
    counts.set(choice.id, smallest + 1);
  }
  return { ...board, assignments };
}

// react-csv encloses each field in quotes but does not escape quotes in object values.
function csvText(value: string) {
  const escaped = value.replace(/"/g, '""');
  return /^\s*[=+@-]/.test(escaped) ? "'" + escaped : escaped;
}

export function buildTeamCsvRows(board: TeamBoard, tickets: TeamTicket[]) {
  const teamName = new Map(board.teams.map((team) => [team.id, team.name]));
  return tickets.map(({ ticketId, fullName, email, ticketType }) => {
    const assignment = board.assignments[ticketId];
    return {
      team: csvText(teamName.get(assignment?.teamId ?? "") ?? "Unassigned"),
      name: csvText(fullName),
      email: csvText(email),
      ticketId: csvText(ticketId),
      ticketType: csvText(ticketType),
      label: csvText(assignment?.label ?? ""),
    };
  }).sort((a, b) => a.team.localeCompare(b.team, undefined, { sensitivity: "base" }));
}
