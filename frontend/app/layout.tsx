import AccessibilitySkipNavigation from "@/components/accessibility/SkipNavigation";
import { AppMain } from "@/components/layout/AppMain";
import MobileNavbar from "@/components/mobile/MobileNavbar";
import Navbar from "@/components/navbar/Navbar";
import { NavbarSuspenseFallback } from "@/components/navbar/NavbarSuspenseFallback";
import UserContext from "@/components/utility/UserContext";
import GrafanaFaro from "@/observability/GrafanaFaro";
import { Environment, getEnvironment } from "@/utilities/environment";
import { GoogleAnalytics } from "@next/third-parties/google";
import type { Metadata } from "next";
import localFont from "next/font/local";
import { Suspense } from "react";
import "react-loading-skeleton/dist/skeleton.css";
import "./globals.css";

const satoshi = localFont({
  src: [
    {
      path: "../public/fonts/satoshi/TTF/Satoshi-Variable.ttf",
      weight: "300 900",
      style: "normal",
    },
    {
      path: "../public/fonts/satoshi/TTF/Satoshi-VariableItalic.ttf",
      weight: "300 900",
      style: "italic",
    },
  ],
  variable: "--font-satoshi",
});

export const metadata: Metadata = {
  metadataBase: new URL("https://www.sportshub.net.au"),
  title: "SPORTSHUB | Find and book social sports sessions",
  description:
    "Find and book local social sports sessions on SPORTSHUB. Join volleyball, badminton, and pickleball games, or host your own sessions free today.",
  appleWebApp: {
    title: "SPORTSHUB",
  },
  // Icons are served via app/icon0.svg (with @media (prefers-color-scheme: dark)), app/favicon.ico, and app/apple-icon.png.
};

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="en" className={satoshi.variable}>
      <head>
        {/* WebSite and SiteNavigationElement structured data for search sitelinks */}
        <script
          type="application/ld+json"
          dangerouslySetInnerHTML={{
            __html: JSON.stringify({
              "@context": "https://schema.org",
              "@type": "WebSite",
              name: "SPORTSHUB",
              url: "https://www.sportshub.net.au",
              potentialAction: {
                "@type": "SearchAction",
                target: {
                  "@type": "EntryPoint",
                  urlTemplate: "https://www.sportshub.net.au/?event={search_term_string}",
                },
                "query-input": "required name=search_term_string",
              },
              mainEntity: {
                "@type": "ItemList",
                name: "Main Site Sections",
                itemListElement: [
                  {
                    "@type": "SiteNavigationElement",
                    position: 1,
                    name: "Find Events",
                    description: "Find and book social sports sessions near you",
                    url: "https://www.sportshub.net.au/",
                  },
                  {
                    "@type": "SiteNavigationElement",
                    position: 2,
                    name: "For Organisers",
                    description: "Host social sports events and manage bookings",
                    url: "https://www.sportshub.net.au/landing",
                  },
                  {
                    "@type": "SiteNavigationElement",
                    position: 3,
                    name: "About Us",
                    description: "Learn about SPORTSHUB and our team",
                    url: "https://www.sportshub.net.au/aboutUs",
                  },
                  {
                    "@type": "SiteNavigationElement",
                    position: 4,
                    name: "Blogs",
                    description: "Read SPORTSHUB news and product updates",
                    url: "https://www.sportshub.net.au/blogs",
                  },
                  {
                    "@type": "SiteNavigationElement",
                    position: 5,
                    name: "Docs",
                    description: "Read guides for players and organisers",
                    url: "https://www.sportshub.net.au/docs",
                  },
                  {
                    "@type": "SiteNavigationElement",
                    position: 6,
                    name: "Contact Us",
                    description: "Contact the SPORTSHUB team",
                    url: "https://www.sportshub.net.au/contact",
                  },
                ],
              },
            }),
          }}
        />
      </head>
      <GrafanaFaro>
        <UserContext>
          {/* Browser extensions such as Grammarly add attributes to <body> before hydration. */}
          <body className="font-sans antialiased" suppressHydrationWarning>
            <AccessibilitySkipNavigation />
            <div className="md:hidden">
              <Suspense fallback={<NavbarSuspenseFallback />}>
                <MobileNavbar />
              </Suspense>
            </div>
            <div className="hidden md:block">
              <Suspense fallback={<NavbarSuspenseFallback />}>
                <Navbar />
              </Suspense>
            </div>
            <AppMain>{children}</AppMain>
          </body>
        </UserContext>
      </GrafanaFaro>
      {/* Google Analytics only in production */}
      {getEnvironment() === Environment.PRODUCTION && <GoogleAnalytics gaId="G-MQB86E2KJM" />}
    </html>
  );
}
