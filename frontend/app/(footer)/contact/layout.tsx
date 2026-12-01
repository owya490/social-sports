import type { Metadata } from "next";
import { buildPublicPageMetadata } from "@/utilities/seoMetadata";

export const metadata: Metadata = buildPublicPageMetadata({
  title: "Contact Us | SPORTSHUB",
  description: "Contact the SPORTSHUB team for support, feedback, or event questions.",
  path: "/contact",
});

export default function ContactLayout({ children }: { children: React.ReactNode }) {
  return children;
}
