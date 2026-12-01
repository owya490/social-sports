import type { Metadata } from "next";
import { buildPublicPageMetadata } from "@/utilities/seoMetadata";

export const metadata: Metadata = buildPublicPageMetadata({
  title: "Login | SPORTSHUB",
  description: "Log in to your SPORTSHUB account to book sessions and manage events.",
  path: "/login",
});

export default function LoginLayout({ children }: { children: React.ReactNode }) {
  return children;
}
