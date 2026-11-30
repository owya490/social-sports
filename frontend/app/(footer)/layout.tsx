import Footer from "@/components/Footer";
import type { Metadata, Viewport } from "next";

export const viewport: Viewport = {
  width: "device-width",
  initialScale: 1,
  themeColor: [
    { media: "(prefers-color-scheme: light)", color: "#ffffff" },
    { media: "(prefers-color-scheme: dark)", color: "#0a0a0a" },
  ],
};

export const metadata: Metadata = {
  metadataBase: new URL("https://www.sportshub.net.au"),
  title: "SPORTSHUB | Find and book social sports sessions",
  description:
    "Find and book local social sports sessions on SPORTSHUB. Join volleyball, badminton, and pickleball games near you.",

  robots: "index, follow",
  authors: [{ name: "SPORTSHUB" }],

  openGraph: {
    title: "SPORTSHUB | Find and book social sports sessions",
    description:
      "Find and book local social sports sessions on SPORTSHUB. Join volleyball, badminton, and pickleball games near you.",
    siteName: "SPORTSHUB",
    images: [
      {
        url: "https://www.sportshub.net.au/images/logo.png",
        width: 300,
        height: 243,
        alt: "SPORTSHUB Logo",
      },
    ],
    type: "website",
  },

  twitter: {
    card: "summary_large_image",
    title: "SPORTSHUB | Find and book social sports sessions",
    description:
      "Find and book local social sports sessions on SPORTSHUB. Join volleyball, badminton, and pickleball games near you.",
    images: ["https://www.sportshub.net.au/images/logo.png"],
  },

  keywords: [
    "sportshub",
    "sports events",
    "volleyball",
    "badminton",
    "pickleball",
    "find sports near me",
    "book sports",
    "sports events sydney",
    "volleyball sydney",
    "badminton sydney",
    "pickleball sydney",
    "social sports",
    "social sports sydney",
    "local sports events",
    "recreational sports",
    "australia sports",
    "sports activities"
  ],

  applicationName: "SPORTSHUB",
};

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <>
      <script
        type="application/ld+json"
        dangerouslySetInnerHTML={{
          __html: JSON.stringify({
            "@context": "https://schema.org",
            "@type": "Organization",
            name: "SPORTSHUB",
            url: "https://www.sportshub.net.au",
            logo: "https://www.sportshub.net.au/images/logo.png",
            sameAs: ["https://www.instagram.com/sportshub.net.au/", "https://www.linkedin.com/company/sportshub-au"],
          }),
        }}
      />

      <div className="pb-[var(--footer-height)]">{children}</div>

      <Footer />
    </>
  );
}
