import { usePathname } from "next/navigation";
import { renderToStaticMarkup } from "react-dom/server";
import Footer from "./Footer";

jest.mock("next/navigation", () => ({ usePathname: jest.fn() }));
jest.mock("@/public/icons/Icon_black_square.png", () => "/icons/Icon_black_square.png");

function renderFooter(pathname: string) {
  jest.mocked(usePathname).mockReturnValue(pathname);
  return renderToStaticMarkup(<Footer />);
}

it("shows the wordmark without an icon on the landing page", () => {
  const html = renderFooter("/landing");
  expect(html).toContain(">SPORTSHUB</text>");
  expect(html).not.toContain("<img");
  expect(html).toContain("Find events");
});

it("shows the small logo and platform overview on the dashboard", () => {
  const html = renderFooter("/");
  expect(html).toContain("<img");
  expect(html).toContain('href="/landing"');
});

it.each(["/", "/landing"])("provides navigation and support links on %s", (path) => {
  const html = renderFooter(path);
  for (const href of [
    "/", "/event/create", "/organiser/v2/dashboard", "/blogs", "/docs", "/docs/players",
    "/docs/organisers", "/docs/getting-started", "/aboutUs", "/contact", "/terms-data-policy",
    "https://www.instagram.com/sportshub.net.au/", "https://www.linkedin.com/company/sportshub-au", "#top",
  ]) {
    expect(html).toContain(`href="${href}"`);
  }
});

it("hides the footer on the public wrapped page", () => {
  expect(renderFooter("/user/123/wrapped/2025")).toBe("");
});

it("keeps the footer on public profiles", () => {
  expect(renderFooter("/user/123")).toContain("<footer");
});
