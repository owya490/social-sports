// A menu that calls router.push clicks no link, so a page with unsaved changes cannot see the move.
let guard: ((href: string) => boolean) | undefined;

export function setLeaveGuard(next: (href: string) => boolean) {
  guard = next;
  return () => {
    if (guard === next) guard = undefined;
  };
}

/** True when the current page holds the move to ask the organiser first. */
export function holdLeave(href: string) {
  return guard?.(href) ?? false;
}
