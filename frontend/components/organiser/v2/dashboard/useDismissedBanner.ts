import { useSyncExternalStore } from "react";

const CHANGE_EVENT = "organiser-v2-banner-change";

const dismissedInMemory = new Set<string>();

function subscribe(callback: () => void): () => void {
  window.addEventListener("storage", callback);
  window.addEventListener(CHANGE_EVENT, callback);
  return () => {
    window.removeEventListener("storage", callback);
    window.removeEventListener(CHANGE_EVENT, callback);
  };
}

function isDismissed(key: string): boolean {
  if (dismissedInMemory.has(key)) {
    return true;
  }
  try {
    return localStorage.getItem(key) === "1";
  } catch {
    return false;
  }
}

function dismiss(key: string) {
  try {
    localStorage.setItem(key, "1");
  } catch {
    dismissedInMemory.add(key);
  }
  window.dispatchEvent(new Event(CHANGE_EVENT));
}

/** Whether this browser dismissed the banner. The server render counts as dismissed, so a banner never flashes. */
export function useDismissedBanner(key: string): [boolean, () => void] {
  const dismissed = useSyncExternalStore(subscribe, () => isDismissed(key), () => true);
  return [dismissed, () => dismiss(key)];
}
