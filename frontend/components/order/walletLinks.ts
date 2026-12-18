import type { OrderId } from "@/interfaces/EventTypes";
import { GLOBAL_APP_CONTROLLER_URL } from "@/services/src/functions/functionsConstants";
import { getEnvironment } from "@/utilities/environment";

export function walletLinks(orderId: OrderId, fragment: string, environment = getEnvironment()) {
  const match = /^#wallet=((\d{10,11})\.(a|g|ag)\.[A-Za-z0-9_-]{43})$/.exec(fragment);
  if (!environment || !match || Number(match[2]) * 1000 <= Date.now()) return [];

  const endpoint = new URL("/walletPassEndpoint", GLOBAL_APP_CONTROLLER_URL[environment]).href;
  const [, token, , providers] = match;
  return ["apple", "google"]
    .filter((platform) => providers.includes(platform[0]))
    .map((platform) => ({
      label: platform === "apple" ? "Add to Apple Wallet" : "Add to Google Wallet",
      href: endpoint + "?" + new URLSearchParams({ orderId, token, platform }),
    }));
}
