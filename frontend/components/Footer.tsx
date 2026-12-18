"use client";

import Logo from "@/components/navbar/Logo";
import Link from "next/link";
import { usePathname } from "next/navigation";

function LinkGroup({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <div className="flex flex-col items-start">
      <h2 className="mb-2 font-semibold">{title}</h2>
      {children}
    </div>
  );
}

export default function Footer() {
  const pathname = usePathname();
  if (/^\/user\/[^/]+\/wrapped(?:\/|$)/.test(pathname)) {
    return null;
  }

  return (
    <footer className="bg-white px-5 text-[13px] font-normal leading-5 text-black md:px-12 [&_a:hover]:underline">
      <div className="mx-auto max-w-7xl border-t border-black/20 pt-8 pb-5 md:pt-10">
        <div className="flex flex-col items-start gap-8 lg:flex-row lg:justify-between">
          <Logo showText size="sm" />
          <nav
            aria-label="Footer"
            className="grid w-full grid-cols-2 gap-x-4 gap-y-6 sm:grid-cols-4 lg:max-w-[72%] [&_a]:py-2 md:[&_a]:py-1.5"
          >
            <LinkGroup title="Explore">
              <Link href="/">Find events</Link>
              <Link href="/docs/players">Player guide</Link>
              <Link href="/blogs">Blog</Link>
            </LinkGroup>
            <LinkGroup title="Organise">
              <Link href="/event/create">Create an event</Link>
              <Link href="/organiser/v2/dashboard">Organiser Hub</Link>
              <Link href="/docs/organisers">Organiser guide</Link>
            </LinkGroup>
            <LinkGroup title="Resources">
              <Link href="/docs">Help centre</Link>
              <Link href="/docs/getting-started">Getting started</Link>
              <Link href="/contact">Contact us</Link>
            </LinkGroup>
            <LinkGroup title="Company">
              <Link href="/aboutUs">About us</Link>
              <a href="https://www.instagram.com/sportshub.net.au/">Instagram ↗</a>
              <a href="https://www.linkedin.com/company/sportshub-au">LinkedIn ↗</a>
            </LinkGroup>
          </nav>
        </div>

        <div className="mt-8 grid grid-cols-2 items-center gap-x-4 sm:flex sm:gap-x-5 border-t border-black/10 pt-3 text-xs [&_a]:py-2">
          <span>© {new Date().getFullYear()} SPORTSHUB</span>
          <Link href="/landing" className="order-last justify-self-end sm:order-none">
            Platform overview
          </Link>
          <Link href="/terms-data-policy">Terms &amp; Data Policy</Link>
          <a href="#top" className="col-start-2 row-start-1 ml-auto">Back to top ↑</a>
        </div>
      </div>
    </footer>
  );
}
