import type { OrderId } from "@/interfaces/EventTypes";
import { Environment } from "@/utilities/environment";
import { fetchWalletPass, inAppBrowser, walletLinks } from "./walletLinks";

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

test("shows browser instructions for common embedded browsers only", () => {
  expect(inAppBrowser("iPhone Instagram 300")).toBe(true);
  expect(inAppBrowser("iPhone [FBAN/MessengerForiOS;FBAV/1]")).toBe(true);
  expect(inAppBrowser("Android 14; wv) Chrome/121")).toBe(true);
  expect(inAppBrowser("iPhone Version/18 Mobile Safari/604.1")).toBe(false);
  expect(inAppBrowser("Android 14 Chrome/121 Mobile Safari/537.36")).toBe(false);
});

describe("order page Wallet requests", () => {
  const [apple, google] = walletLinks(order, "#wallet=" + token, Environment.PREVIEW);
  const signal = new AbortController().signal;

  afterEach(() => { jest.restoreAllMocks(); });

  test.each(["pkpass", "pkpasses"])("reads the entire Apple %s file", async (extension) => {
    const type = "application/vnd.apple." + extension;
    const fetchMock = jest.spyOn(global, "fetch").mockResolvedValue(new Response("ticket", { headers: { "Content-Type": type } }));
    const file = await fetchWalletPass(apple.href, signal);
    expect(file).toBeInstanceOf(Blob);
    expect((file as Blob).type).toBe(type);
    expect(await (file as Blob).text()).toBe("ticket");
    expect(fetchMock).toHaveBeenCalledWith(new URL(apple.href), expect.objectContaining({ signal, referrerPolicy: "no-referrer" }));
  });

  test("requests a Google save link without changing the email redirect", async () => {
    const saveUrl = "https://pay.google.com/gp/v/save/test";
    const fetchMock = jest.spyOn(global, "fetch").mockResolvedValue(Response.json({ saveUrl }));
    await expect(fetchWalletPass(google.href, signal)).resolves.toBe(saveUrl);
    expect(String(fetchMock.mock.calls[0][0])).toBe(google.href + "&format=json");
  });

  test("rejects unavailable passes, invalid files and unexpected redirect targets", async () => {
    jest.spyOn(global, "fetch")
      .mockResolvedValueOnce(new Response(null, { status: 403 }))
      .mockResolvedValueOnce(new Response("error"))
      .mockResolvedValueOnce(Response.json({ saveUrl: "https://example.org/" }));
    await expect(fetchWalletPass(apple.href, signal)).rejects.toThrow();
    await expect(fetchWalletPass(apple.href, signal)).rejects.toThrow();
    await expect(fetchWalletPass(google.href, signal)).rejects.toThrow();
  });
});
