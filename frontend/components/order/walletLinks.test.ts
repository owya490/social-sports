import type { OrderId } from "@/interfaces/EventTypes";
import { Environment } from "@/utilities/environment";
import { walletLinks } from "./walletLinks";

const order = "purchaserOrder" as OrderId;
const endpoint = "https://australia-southeast1-socialsportsprod.cloudfunctions.net/walletPassEndpoint";
const signature = "a".repeat(43);

test("builds both provider links from the purchaser email fragment", () => {
  const token = `4102444800.ag.${signature}`;
  expect(walletLinks(order, "#wallet=" + token, Environment.PRODUCTION)).toEqual([
    { label: "Add to Apple Wallet", href: `${endpoint}?orderId=${order}&token=${token}&platform=apple` },
    { label: "Add to Google Wallet", href: `${endpoint}?orderId=${order}&token=${token}&platform=google` },
  ]);
});

test("shows only the enabled provider", () => {
  const links = walletLinks(order, `#wallet=4102444800.g.${signature}`, Environment.PREVIEW);
  expect(links[0].href).toContain("https://australia-southeast1-socialsports-44162.cloudfunctions.net/walletPassEndpoint?");
  expect(links.map((link) => link.label)).toEqual(["Add to Google Wallet"]);
});

test("hides links for old orders, expired proofs and malformed fragments", () => {
  expect(walletLinks(order, "", Environment.PRODUCTION)).toEqual([]);
  expect(walletLinks(order, `#wallet=1000000000.a.${signature}`, Environment.PRODUCTION)).toEqual([]);
  expect(walletLinks(order, "#wallet=invalid", Environment.PRODUCTION)).toEqual([]);
});
