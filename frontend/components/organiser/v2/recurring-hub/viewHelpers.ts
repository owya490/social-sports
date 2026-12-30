import { MouseEvent } from "react";

// On a phone, a new message can be below the screen or behind the unsaved bar.
export const showMessage = (message: HTMLElement | null) => message?.scrollIntoView({ block: "nearest" });

/**
 * For `onClickCapture`. A button in an area marked `data-shifts-rows` moves the date rows, so the second
 * click or tap of a double would reach whatever button is under the pointer then.
 */
export function ignoreSecondClick() {
  let last: { x: number; y: number; time: number } | undefined;
  return (event: MouseEvent) => {
    // A keyboard click has a detail of 0.
    if (!event.detail) return;
    // A double tap can report two single clicks, so compare the place and the time.
    if (last && event.timeStamp - last.time < 500 && Math.hypot(event.clientX - last.x, event.clientY - last.y) < 40) {
      event.preventDefault();
      event.stopPropagation();
      return;
    }
    last = (event.target as Element).closest("[data-shifts-rows] button")
      ? { x: event.clientX, y: event.clientY, time: event.timeStamp }
      : undefined;
  };
}
