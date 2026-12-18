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

export function inAppBrowser(userAgent: string) {
  return /Instagram|FBAN|FBAV|FB_IAB|Messenger|TikTok|; wv\)/i.test(userAgent);
}

export async function fetchWalletPass(href: string, signal: AbortSignal) {
  const url = new URL(href);
  const google = url.searchParams.get("platform") === "google";
  if (google) url.searchParams.set("format", "json");

  const response = await fetch(url, { signal, credentials: "omit", referrerPolicy: "no-referrer", redirect: "error" });
  if (!response.ok) throw new Error("Wallet request failed");

  if (google) {
    const { saveUrl } = await response.json();
    if (typeof saveUrl !== "string" || !saveUrl.startsWith("https://pay.google.com/gp/v/save/")) {
      throw new Error("Invalid Google Wallet link");
    }
    return saveUrl;
  }

  const file = await response.blob();
  if (!file.size || !/^application\/vnd\.apple\.pkpass(es)?$/.test(file.type)) {
    throw new Error("Invalid Apple Wallet pass");
  }
  return file;
}
