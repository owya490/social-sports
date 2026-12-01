import type { Metadata } from "next";
import { buildPublicPageMetadata } from "@/utilities/seoMetadata";

export const metadata: Metadata = buildPublicPageMetadata({
  title: "For Organisers | SPORTSHUB",
  description:
    "Host social sports events on SPORTSHUB. Manage bookings, payments, teams, and sessions in one place.",
  path: "/landing",
});

export default function LandingLayout({ children }: { children: React.ReactNode }) {
  return children;
}
