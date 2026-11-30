"use client";

import Link from "next/link";
import Logo from "./Logo";
import { useNavbarVariant } from "./navbarVisibility";
import ProfilePic from "./ProfilePic";
import SearchBar from "./SearchBar";

export default function Navbar() {
  const variant = useNavbarVariant();

  if (variant === "hidden") {
    return null;
  }

  const isBrandOnly = variant === "brandOnly";

  return (
    <header className="bg-white fixed top-0 w-full z-50 box-border border-b-[1px] border-core-outline h-[var(--navbar-height)]">
      <nav
        className="flex items-center justify-between h-full px-5 lg:px-8 xl:px-12 max-w-full"
        aria-label="Main navigation"
      >
        <div className="flex items-center min-w-0">
          <div className="mr-6 lg:mr-12 flex-shrink-0">
            <Logo linkToHome={!isBrandOnly} />
          </div>
          {!isBrandOnly && (
            <>
              <div className="min-w-0 flex-shrink">
                <SearchBar />
              </div>
              <div className="hidden lg:flex items-center gap-4 xl:gap-6 ml-6 xl:ml-8 text-sm font-medium text-core-text">
                <Link href="/" className="hover:text-black transition-colors whitespace-nowrap">
                  Events
                </Link>
                <Link href="/landing" className="hover:text-black transition-colors whitespace-nowrap">
                  For Organisers
                </Link>
                <Link href="/aboutUs" className="hover:text-black transition-colors whitespace-nowrap">
                  About Us
                </Link>
                <Link href="/blogs" className="hover:text-black transition-colors whitespace-nowrap">
                  Blogs
                </Link>
                <Link href="/docs" className="hover:text-black transition-colors whitespace-nowrap">
                  Docs
                </Link>
              </div>
            </>
          )}
        </div>
        {!isBrandOnly && (
          <div className="flex-shrink-0">
            <ProfilePic />
          </div>
        )}
      </nav>
    </header>
  );
}
