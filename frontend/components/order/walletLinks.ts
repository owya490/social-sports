import type { OrderId } from "@/interfaces/EventTypes";
import { GLOBAL_APP_CONTROLLER_URL } from "@/services/src/functions/functionsConstants";
import { getEnvironment } from "@/utilities/environment";

export function walletLinks(orderId: OrderId, fragment: string, environment = getEnvironment()) {
  const token = /^#wallet=([A-Za-z0-9_-]{43})$/.exec(fragment)?.[1];
  if (!environment || !token) return [];

  const endpoint = new URL("/walletPassEndpoint", GLOBAL_APP_CONTROLLER_URL[environment]).href;
  return ["apple", "google"].map((platform) => ({
    label: platform === "apple" ? "Add to Apple Wallet" : "Add to Google Wallet",
    badge: `/images/wallet/add-to-${platform}-wallet.svg`,
    width: platform === "apple" ? 127 : 145,
    href: endpoint + "?" + new URLSearchParams({ orderId, token, platform }),
  }));
}
