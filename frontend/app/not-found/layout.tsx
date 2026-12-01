import type { Metadata } from "next";

export const metadata: Metadata = {
  title: "Page Not Found | SPORTSHUB",
  robots: { index: false, follow: false },
};

export default function NotFoundLayout({ children }: { children: React.ReactNode }) {
  return children;
}
