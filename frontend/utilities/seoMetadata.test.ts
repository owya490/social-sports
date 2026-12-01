import { buildPublicPageMetadata, SITE_URL } from "./seoMetadata";

describe("buildPublicPageMetadata", () => {
  it("builds root homepage metadata with canonical and Open Graph defaults", () => {
    const meta = buildPublicPageMetadata({
      title: "SPORTSHUB | Find and book social sports sessions",
      description: "Find and book local social sports sessions on SPORTSHUB.",
      path: "/",
    });

    expect(meta.alternates?.canonical).toBe("/");
    expect(meta.openGraph).toMatchObject({
      title: "SPORTSHUB | Find and book social sports sessions",
      url: `${SITE_URL}/`,
      siteName: "SPORTSHUB",
    });
  });

  it("builds sub-page metadata with route-specific canonical and URL", () => {
    const meta = buildPublicPageMetadata({
      title: "About Us | SPORTSHUB",
      description: "Learn about SPORTSHUB.",
      path: "/aboutUs",
    });

    expect(meta.alternates?.canonical).toBe("/aboutUs");
    expect(meta.openGraph).toMatchObject({
      url: `${SITE_URL}/aboutUs`,
    });
  });
});
