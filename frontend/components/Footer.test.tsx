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

it("keeps the logo and navigation on the dashboard", () => {
  const html = renderFooter("/");
  expect(html).toContain("<img");
  for (const href of ["/landing", "/aboutUs", "/organiser/v2/dashboard", "/event/create", "/blogs", "/docs", "/contact", "/terms-data-policy", "#top"]) {
    expect(html).toContain(`href="${href}"`);
  }
});

it.each(["/login", "/register", "/organiser/wrapped/2025", "/user/123/wrapped/2025"])(
  "hides the footer on %s",
  (path) => expect(renderFooter(path)).toBe("")
);
