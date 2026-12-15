"use client";

import { Confetti } from "@/components/organiser/wrapped/Confetti";
import { SportshubWrapped } from "@/interfaces/WrappedTypes";
import { Logger } from "@/observability/logger";
import { getUrlWithCurrentHostname } from "@/services/src/urlUtils";
import { getCurrentSydneyYear } from "@/services/src/wrapped/wrappedUtils";
import { ArrowLeftIcon, ChevronDownIcon, ChevronUpIcon } from "@heroicons/react/24/outline";
import { useReducedMotion } from "framer-motion";
import Link from "next/link";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { CourtBackdrop } from "./CourtBackdrop";
import { buildWrappedSlides, SLIDE_THEME_PALETTES } from "./wrappedSlides";
import { WrappedSlideView } from "./WrappedSlideViews";

const logger = new Logger("WrappedSlideshow");

export interface WrappedSlideshowProps {
  data: SportshubWrapped;
  year?: number;
  mode: "private" | "public";
  username?: string;
  className?: string;
}

export function WrappedSlideshow({ data, year, mode, username, className = "" }: WrappedSlideshowProps) {
  const reduceMotion = useReducedMotion();
  const resolvedYear = data.year || year || getCurrentSydneyYear();
  const slides = useMemo(() => buildWrappedSlides(data), [data]);

  const [currentIndex, setCurrentIndex] = useState(0);
  const [copied, setCopied] = useState(false);
  const story = useRef<HTMLDivElement>(null);

  const jump = useCallback(
    (index: number) => {
      const section = story.current?.querySelectorAll("section")[index];
      if (!section) return;
      window.scrollTo({
        top: section.getBoundingClientRect().top + window.scrollY,
        behavior: reduceMotion ? "instant" : "smooth",
      });
    },
    [reduceMotion]
  );

  useEffect(() => {
    const navigate = (event: KeyboardEvent) => {
      if (event.altKey || event.metaKey || event.ctrlKey) return;
      if (event.key === "ArrowRight") jump(currentIndex + 1);
      if (event.key === "ArrowLeft") jump(currentIndex - 1);
    };
    window.addEventListener("keydown", navigate);
    return () => window.removeEventListener("keydown", navigate);
  }, [currentIndex, jump]);

  const handleCopyShareLink = useCallback(async () => {
    const shareUrl = getUrlWithCurrentHostname(
      `/user/${username || ""}/wrapped/${resolvedYear}?wrappedId=${data.wrappedId || ""}`
    );
    try {
      await navigator.clipboard.writeText(shareUrl);
      setCopied(true);
      setTimeout(() => setCopied(false), 2200);
    } catch (err) {
      logger.error("Failed to copy wrapped share link: " + err);
    }
  }, [username, resolvedYear, data.wrappedId]);

  const last = slides.length - 1;
  return (
    <div ref={story} className={`relative isolate bg-[#120c34] text-white ${className}`}>
      <div className="sticky top-0 z-10 h-0">
        <header className="absolute inset-x-0 top-0 flex items-center gap-4 bg-gradient-to-b from-[#10092f] to-transparent px-[5%] py-4">
          <Link
            href={mode === "private" ? "/organiser/v2/dashboard" : username ? `/user/${username}` : "/"}
            className="flex items-center gap-2 text-xs font-black italic tracking-tight"
          >
            <ArrowLeftIcon className="h-4 w-4" /> SPORTSHUB
          </Link>
          <nav aria-label="Wrapped stats" className="flex flex-1">
            {slides.map(({ id, kicker }, index) => (
              <button
                key={id}
                aria-label={kicker}
                title={kicker}
                aria-current={index === currentIndex}
                className="flex-1 px-px py-4"
                onClick={() => jump(index)}
              >
                <span className={`block h-1 rounded-full ${index <= currentIndex ? "bg-yellow-300" : "bg-white/30"}`} />
              </button>
            ))}
          </nav>
          <div className="flex">
            <button
              aria-label="Previous stat"
              disabled={!currentIndex}
              onClick={() => jump(currentIndex - 1)}
              className="p-2 disabled:opacity-30"
            >
              <ChevronUpIcon className="h-5 w-5" />
            </button>
            <button
              aria-label="Next stat"
              disabled={currentIndex === last}
              onClick={() => jump(currentIndex + 1)}
              className="p-2 disabled:opacity-30"
            >
              <ChevronDownIcon className="h-5 w-5" />
            </button>
          </div>
        </header>
      </div>
      <div className="sticky top-0 h-[100svh]">
        <CourtBackdrop story={story} reduced={!!reduceMotion} onIndex={setCurrentIndex} />
        {currentIndex === last && !reduceMotion && <Confetti />}
      </div>
      <div className="pointer-events-none relative -mt-[100svh]">
        {slides.map(({ id, theme }, index) => {
          const palette = SLIDE_THEME_PALETTES[theme];
          return (
            <section
              key={id}
              aria-label={slides[index].kicker}
              className="flex min-h-[100svh] items-start justify-center px-[5%] pb-[56svh] pt-[max(4.5rem,10svh)] md:items-center md:justify-start md:py-20"
            >
              <div
                className={`pointer-events-auto w-full max-w-xl [container-type:inline-size] [overflow-wrap:anywhere] md:w-[48%] ${
                  index
                    ? `rounded-3xl p-4 shadow-2xl lg:p-7 ${palette.stageBg} ${palette.textPrimary}`
                    : "text-center md:text-left"
                }`}
              >
                <WrappedSlideView
                  slideId={id}
                  data={data}
                  year={resolvedYear}
                  mode={mode}
                  username={username}
                  copied={copied}
                  onCopyShareLink={handleCopyShareLink}
                  onNext={() => jump(index + 1)}
                  onReplay={() => jump(0)}
                />
              </div>
            </section>
          );
        })}
      </div>
    </div>
  );
}
