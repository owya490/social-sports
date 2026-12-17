import { usePathname } from "next/navigation";
import { renderToStaticMarkup } from "react-dom/server";
import Footer from "./Footer";

jest.mock("next/navigation", () => ({ usePathname: jest.fn() }));
jest.mock("@/public/icons/Icon_black_square.png", () => "/icons/Icon_black_square.png");

function renderFooter(pathname: string) {
  jest.mocked(usePathname).mockReturnValue(pathname);
  return renderToStaticMarkup(<Footer />);
}

it("uses the same compact footer on the landing page and dashboard", () => {
  const html = renderFooter("/landing");
  expect(html).toBe(renderFooter("/"));
  expect(html).toContain("<img");
  expect(html).not.toContain("<svg");
});

it("provides navigation and support links", () => {
  const html = renderFooter("/");
  for (const href of [
    "/", "/landing", "/event/create", "/organiser/v2/dashboard", "/blogs", "/docs", "/docs/players",
    "/docs/organisers", "/docs/getting-started", "/aboutUs", "/contact", "/terms-data-policy",
    "https://www.instagram.com/sportshub.net.au/", "https://www.linkedin.com/company/sportshub-au", "#top",
  ]) {
    expect(html).toContain(`href="${href}"`);
  }
});

it.each([2025, 2026])("hides the footer on the public wrapped page for %i", (year) => {
  expect(renderFooter(`/user/123/wrapped/${year}`)).toBe("");
});

it("keeps the footer on public profiles", () => {
  expect(renderFooter("/user/123")).toContain("<footer");
});
