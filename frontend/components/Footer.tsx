"use client";

import { LightBulbIcon } from "@heroicons/react/24/outline";
import Link from "next/link";
import { usePathname } from "next/navigation";
import { ReactNode } from "react";

// Routes where the footer should be hidden (as regex patterns)
export const HIDDEN_FOOTER_ROUTES = [
  /^\/login$/,
  /^\/register$/,
  /^\/organiser\/wrapped/, // Organiser wrapped page
  /^\/user\/[^/]+\/wrapped/, // Public wrapped page (/user/*/wrapped)
];

export function shouldHideFooter(pathname: string | null): boolean {
  if (!pathname) {
    return false;
  }
  return HIDDEN_FOOTER_ROUTES.some((pattern) => pattern.test(pathname));
}

/** Omit footer padding on hidden-footer routes so (footer)/layout.tsx can remain a server component. */
export function FooterContentWrapper({ children }: { children: ReactNode }) {
  const pathname = usePathname();

  return <div className={shouldHideFooter(pathname) ? undefined : "pb-[var(--footer-height)]"}>{children}</div>;
}

export default function Footer() {
  const pathname = usePathname();

  // Hide footer on specific routes
  if (shouldHideFooter(pathname)) {
    return null;
  }

  return (
    <footer className="w-full bg-white border-t-[1px] border-gray-400 bottom-0 h-[var(--footer-height)] flex justify-center items-center fixed z-50">
      <div className="screen-width-dashboard text-xs flex">
        <Link href="/aboutUs" className="mr-2">
          © 2025 SPORTSHUB
        </Link>
        <ol className="hidden sm:block">
          <Link href="/" className="mx-2">
            Dashboard
          </Link>
          <Link href="/organiser/v2/dashboard" className="mx-2">
            Organiser Hub
          </Link>
          <Link href="/landing" className="mx-2">
            Landing
          </Link>
          <Link href="/event/create" className="mx-2">
            Create Event
          </Link>
          <Link href="/blogs" className="mx-2">
            Blogs
          </Link>
          <Link href="/docs" className="mx-2">
            Docs
          </Link>
          <Link href="/terms-data-policy" className="mx-2">
            Terms & Data Policy
          </Link>
        </ol>
        <Link href="/contact" className="ml-auto flex justify-center items-center mr-4">
          <LightBulbIcon className="h-4 mr-1" />
          <p className="font-bold">Contact Us</p>
        </Link>
        {/* <Link href="/contact" className="">
          <p className="font-bold">Contact Us</p>
        </Link> */}
      </div>
    </footer>
  );
}
