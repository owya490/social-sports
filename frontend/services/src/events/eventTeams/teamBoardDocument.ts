import { StoredTeamBoard } from "@/interfaces/EventTypes";

const EMPTY_STORED_BOARD: StoredTeamBoard = { teams: [], assignments: {} };

function isRecord(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === "object" && !Array.isArray(value);
}

/** Read an EventTeams document. A missing or unreadable board is an empty layout. */
export function teamBoardFromStored(data: unknown): StoredTeamBoard {
  if (!isRecord(data)) return EMPTY_STORED_BOARD;

  const teams = Array.isArray(data.teams)
    ? data.teams.flatMap((team) => {
        if (!isRecord(team) || typeof team.id !== "string") return [];
        const targetSize =
          typeof team.targetSize === "number" && Number.isFinite(team.targetSize) && team.targetSize > 0
            ? Math.floor(team.targetSize)
            : null;
        return [
          {
            id: team.id,
            name: typeof team.name === "string" ? team.name : "",
            targetSize,
          },
        ];
      })
    : [];

  const assignments: StoredTeamBoard["assignments"] = {};
  const legacyOrders: NonNullable<StoredTeamBoard["legacyOrders"]> = {};
  if (isRecord(data.assignments)) {
    for (const [id, value] of Object.entries(data.assignments)) {
      if (typeof value === "string") {
        legacyOrders[id] = value;
        continue;
      }
      if (!isRecord(value)) continue;
      if (typeof value.teamId === "string" || value.teamId === null) {
        assignments[id] = {
          teamId: value.teamId,
          label: typeof value.label === "string" ? value.label : "",
        };
        continue;
      }
      const split: Record<string, number> = {};
      for (const [teamId, count] of Object.entries(value)) {
        if (typeof count === "number" && Number.isFinite(count) && count >= 1) {
          split[teamId] = Math.floor(count);
        }
      }
      if (Object.keys(split).length) legacyOrders[id] = split;
    }
  }

  return Object.keys(legacyOrders).length ? { teams, assignments, legacyOrders } : { teams, assignments };
}
