import type { Metadata } from "next";
import OrganiserShell from "@/components/organiser/OrganiserShell";

export const metadata: Metadata = {
  title: "Organiser Hub | SPORTSHUB",
  robots: { index: false, follow: false },
};

export default function OrganiserLayout({ children }: { children: React.ReactNode }) {
  return <OrganiserShell>{children}</OrganiserShell>;
}
