"use client";

import { LightBulbIcon } from "@heroicons/react/24/outline";
import Link from "next/link";
import { usePathname } from "next/navigation";

// Routes where the footer should be hidden (as regex patterns)
const HIDDEN_FOOTER_ROUTES = [
  /^\/login$/,
  /^\/register$/,
  /^\/organiser\/wrapped/, // Organiser wrapped page
  /^\/user\/[^/]+\/wrapped/, // Public wrapped page (/user/*/wrapped)
];

const shouldHideFooter = (pathname: string): boolean => {
  return HIDDEN_FOOTER_ROUTES.some((pattern) => pattern.test(pathname));
};

export default function Footer() {
  const pathname = usePathname();

  // Hide footer on specific routes
  if (shouldHideFooter(pathname)) {
    return null;
  }

  return (
    <footer className="w-full bg-white border-t-[1px] border-gray-400 bottom-0 h-[var(--footer-height)] flex justify-center items-center fixed z-50">
      <div className="screen-width-dashboard text-xs flex items-center gap-3">
        <Link href="/" className="shrink-0 mr-1">
          © 2026 SPORTSHUB
        </Link>
        <nav
          aria-label="Footer navigation"
          className="flex items-center gap-3 sm:gap-4 overflow-x-auto no-scrollbar whitespace-nowrap min-w-0 flex-1"
        >
          <Link href="/" className="hover:underline">
            Events
          </Link>
          <Link href="/landing" className="hover:underline">
            For Organisers
          </Link>
          <Link href="/aboutUs" className="hover:underline">
            About Us
          </Link>
          <Link href="/blogs" className="hover:underline">
            Blogs
          </Link>
          <Link href="/docs" className="hover:underline">
            Docs
          </Link>
          <Link href="/organiser/v2/dashboard" className="hover:underline">
            Organiser Hub
          </Link>
          <Link href="/event/create" className="hover:underline">
            Create Event
          </Link>
          <Link href="/terms-data-policy" className="hover:underline">
            Terms &amp; Data Policy
          </Link>
        </nav>
        <Link href="/contact" className="shrink-0 ml-auto flex justify-center items-center mr-2 sm:mr-4">
          <LightBulbIcon className="h-4 mr-1" />
          <span className="font-bold">Contact Us</span>
        </Link>
      </div>
    </footer>
  );
}
