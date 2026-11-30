import type { Metadata } from "next";
import { buildPublicPageMetadata } from "@/utilities/seoMetadata";

export const metadata: Metadata = buildPublicPageMetadata({
  title: "Register | SPORTSHUB",
  description: "Create a SPORTSHUB account to book social sports sessions or host events.",
  path: "/register",
});

export default function RegisterLayout({ children }: { children: React.ReactNode }) {
  return children;
}
