import type { OrderId } from "@/interfaces/EventTypes";
import { walletLinks } from "./walletLinks";

const order = "purchaserOrder" as OrderId;
const endpoint = "https://example.org/wallet";
const signature = "a".repeat(43);

test("builds both provider links from the purchaser email fragment", () => {
  const token = `4102444800.ag.${signature}`;
  expect(walletLinks(order, "#wallet=" + token, endpoint)).toEqual([
    { label: "Add to Apple Wallet", href: `${endpoint}?orderId=${order}&token=${token}&platform=apple` },
    { label: "Add to Google Wallet", href: `${endpoint}?orderId=${order}&token=${token}&platform=google` },
  ]);
});

test("shows only the enabled provider", () => {
  const links = walletLinks(order, `#wallet=4102444800.g.${signature}`, endpoint);
  expect(links.map((link) => link.label)).toEqual(["Add to Google Wallet"]);
});

test("hides links for old orders, expired proofs, malformed fragments and missing configuration", () => {
  expect(walletLinks(order, "", endpoint)).toEqual([]);
  expect(walletLinks(order, `#wallet=1000000000.a.${signature}`, endpoint)).toEqual([]);
  expect(walletLinks(order, "#wallet=invalid", endpoint)).toEqual([]);
  expect(walletLinks(order, `#wallet=4102444800.a.${signature}`, "")).toEqual([]);
});
