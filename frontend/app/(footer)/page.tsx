import type { Metadata } from "next";
import { buildPublicPageMetadata } from "@/utilities/seoMetadata";
import DashboardClient from "./DashboardClient";

export const metadata: Metadata = buildPublicPageMetadata({
  title: "SPORTSHUB | Find and book social sports sessions",
  description:
    "Find and book local social sports sessions on SPORTSHUB. Join volleyball, badminton, and pickleball games near you.",
  path: "/",
});

export default function HomePage() {
  return <DashboardClient />;
}
