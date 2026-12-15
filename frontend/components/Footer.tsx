"use client";

import Logo from "@/components/navbar/Logo";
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

function LandingFooter() {
  return (
    <>
      <nav aria-label="Footer" className="flex flex-col gap-2 md:flex-row md:justify-between">
        <div className="flex flex-wrap justify-between gap-x-3 md:gap-x-8">
          <Link href="/" className="font-bold">Find events</Link>
          <Link href="/organiser/v2/dashboard">Organiser Hub</Link>
          <Link href="/event/create">Create Event</Link>
        </div>
        <div className="flex justify-between md:gap-8">
          <Link href="/blogs">Blogs</Link>
          <Link href="/docs">Docs</Link>
          <Link href="/contact">Contact us ↗</Link>
        </div>
      </nav>

      <Link href="/" aria-label="SPORTSHUB home" className="my-8 block md:my-12">
        <svg viewBox="0 0 604 82" aria-hidden="true" className="w-full fill-current font-black">
          <text x="0" y="76" fontSize="100" letterSpacing="-4" textLength="600" lengthAdjust="spacingAndGlyphs">
            SPORTSHUB
          </text>
        </svg>
      </Link>

      <div className="flex flex-wrap items-center justify-between gap-x-3 text-sm">
        <Copyright />
        <Link href="/terms-data-policy" className="order-last w-full sm:order-none sm:w-auto">
          Terms &amp; Data Policy
        </Link>
        <a href="#top" className="font-bold">Back to top ↑</a>
      </div>
    </>
  );
}

function Copyright() {
  return <Link href="/aboutUs">© {new Date().getFullYear()} SPORTSHUB</Link>;
}

function StandardFooter() {
  return (
    <div className="flex flex-col gap-6 lg:flex-row lg:justify-between">
      <div className="flex flex-col items-start gap-2 text-sm">
        <Logo showText size="footer" />
        <Copyright />
      </div>
      <nav aria-label="Footer" className="grid grid-cols-2 gap-y-4 md:flex lg:w-2/3 md:justify-between">
        <div className="flex flex-col items-start">
          <Link href="/">Dashboard</Link>
          <Link href="/organiser/v2/dashboard">Organiser Hub</Link>
          <Link href="/event/create">Create Event</Link>
        </div>
        <div className="flex flex-col items-start">
          <Link href="/landing">Landing</Link>
          <Link href="/blogs">Blogs</Link>
          <Link href="/docs">Docs</Link>
        </div>
        <div className="col-span-2 flex flex-wrap justify-between gap-x-3 md:flex-col md:items-start">
          <Link href="/contact">Contact us ↗</Link>
          <Link href="/terms-data-policy">Terms &amp; Data Policy</Link>
          <a href="#top">Back to top ↑</a>
        </div>
      </nav>
    </div>
  );
}

export default function Footer() {
  const pathname = usePathname();
  if (shouldHideFooter(pathname)) {
    return null;
  }

  return (
    <footer className="bg-white px-5 text-sm font-medium text-black md:px-12 md:text-base">
      <div className="mx-auto max-w-7xl border-t border-black py-6 md:py-10 [&_a]:py-2 [&_a:hover]:underline">
        {pathname === "/landing" ? <LandingFooter /> : <StandardFooter />}
      </div>
    </footer>
  );
}
