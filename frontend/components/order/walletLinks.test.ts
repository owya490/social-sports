import type { OrderId } from "@/interfaces/EventTypes";
import { Environment } from "@/utilities/environment";
import { walletLinks } from "./walletLinks";

const order = "purchaserOrder" as OrderId;
const endpoint = "https://australia-southeast1-socialsportsprod.cloudfunctions.net/walletPassEndpoint";
const token = "a".repeat(43);

test("builds both provider links from the purchaser email fragment", () => {
  expect(walletLinks(order, "#wallet=" + token, Environment.PRODUCTION)).toEqual([
    {
      label: "Add to Apple Wallet",
      badge: "/images/wallet/add-to-apple-wallet.svg",
      width: 127,
      href: `${endpoint}?orderId=${order}&token=${token}&platform=apple`,
    },
    {
      label: "Add to Google Wallet",
      badge: "/images/wallet/add-to-google-wallet.svg",
      width: 145,
      href: `${endpoint}?orderId=${order}&token=${token}&platform=google`,
    },
  ]);
});

test("uses the development endpoint for both providers in preview", () => {
  const links = walletLinks(order, "#wallet=" + token, Environment.PREVIEW);
  expect(links[0].href).toContain("https://australia-southeast1-socialsports-44162.cloudfunctions.net/walletPassEndpoint?");
  expect(links.map((link) => link.label)).toEqual(["Add to Apple Wallet", "Add to Google Wallet"]);
});

test("hides links for missing, legacy and malformed tokens", () => {
  expect(walletLinks(order, "", Environment.PRODUCTION)).toEqual([]);
  expect(walletLinks(order, `#wallet=1000000000.a.${token}`, Environment.PRODUCTION)).toEqual([]);
  expect(walletLinks(order, "#wallet=invalid", Environment.PRODUCTION)).toEqual([]);
});
