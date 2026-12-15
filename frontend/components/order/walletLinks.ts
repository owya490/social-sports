import type { OrderId } from "@/interfaces/EventTypes";

export function walletLinks(orderId: OrderId, fragment: string, endpoint = process.env.NEXT_PUBLIC_WALLET_PASS_ENDPOINT_URL) {
  const match = /^#wallet=((\d{10,11})\.(a|g|ag)\.[A-Za-z0-9_-]{43})$/.exec(fragment);
  if (!endpoint?.startsWith("https://") || !match || Number(match[2]) * 1000 <= Date.now()) return [];

  const [, token, , providers] = match;
  return ["apple", "google"]
    .filter((platform) => providers.includes(platform[0]))
    .map((platform) => ({
      label: platform === "apple" ? "Add to Apple Wallet" : "Add to Google Wallet",
      href: endpoint + "?" + new URLSearchParams({ orderId, token, platform }),
    }));
}
