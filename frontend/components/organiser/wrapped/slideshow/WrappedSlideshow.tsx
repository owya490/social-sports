"use client";

import { Confetti } from "@/components/organiser/wrapped/Confetti";
import { SportshubWrapped } from "@/interfaces/WrappedTypes";
import { Logger } from "@/observability/logger";
import { getUrlWithCurrentHostname } from "@/services/src/urlUtils";
import { getCurrentSydneyYear } from "@/services/src/wrapped/wrappedUtils";
import {
  ArrowLeftIcon,
  ChevronLeftIcon,
  ChevronRightIcon,
  PauseIcon,
  PlayIcon,
} from "@heroicons/react/24/outline";
import { AnimatePresence, motion, useReducedMotion } from "framer-motion";
import Link from "next/link";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { CourtBackdrop } from "./CourtBackdrop";
import {
  buildWrappedSlides,
  SLIDE_DURATION_MS,
  SLIDE_THEME_PALETTES,
} from "./wrappedSlides";
import { WrappedSlideView } from "./WrappedSlideViews";

const logger = new Logger("WrappedSlideshow");
const EASE = [0.16, 1, 0.3, 1] as const;

export interface WrappedSlideshowProps {
  data: SportshubWrapped;
  year?: number;
  mode: "private" | "public";
  username?: string;
  className?: string;
}

export function WrappedSlideshow({
  data,
  year,
  mode,
  username,
  className = "",
}: WrappedSlideshowProps) {
  const reduceMotion = useReducedMotion();
  const resolvedYear = data.year || year || getCurrentSydneyYear();
  const slides = useMemo(() => buildWrappedSlides(data), [data]);

  const [currentIndex, setCurrentIndex] = useState(0);
  const [direction, setDirection] = useState(1);
  const [isPaused, setIsPaused] = useState(false);
  const [copied, setCopied] = useState(false);

  const touchStartX = useRef<number | null>(null);
  const touchStartY = useRef<number | null>(null);

  const safeIndex = Math.min(currentIndex, slides.length - 1);
  const currentSlide = slides[safeIndex];
  const palette = SLIDE_THEME_PALETTES[currentSlide.theme];
  const isFirst = safeIndex === 0;
  const isLast = safeIndex === slides.length - 1;

  const goToSlide = useCallback(
    (targetIndex: number) => {
      const clamped = Math.max(0, Math.min(slides.length - 1, targetIndex));
      if (clamped === safeIndex) {
        return;
      }
      setDirection(clamped > safeIndex ? 1 : -1);
      setCurrentIndex(clamped);
    },
    [safeIndex, slides.length]
  );

  const goNext = useCallback(() => {
    if (safeIndex < slides.length - 1) {
      setDirection(1);
      setCurrentIndex((prev) => Math.min(slides.length - 1, prev + 1));
    }
  }, [safeIndex, slides.length]);

  const goPrev = useCallback(() => {
    if (safeIndex > 0) {
      setDirection(-1);
      setCurrentIndex((prev) => Math.max(0, prev - 1));
    }
  }, [safeIndex]);

  const handleReplay = useCallback(() => {
    setDirection(-1);
    setCurrentIndex(0);
    setIsPaused(false);
  }, []);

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

  // Auto-advance timer (pauses on last slide, when paused by user, or under reduced motion)
  useEffect(() => {
    if (isPaused || isLast || reduceMotion) {
      return;
    }
    const timer = window.setTimeout(() => {
      setDirection(1);
      setCurrentIndex((prev) => Math.min(slides.length - 1, prev + 1));
    }, SLIDE_DURATION_MS);

    return () => window.clearTimeout(timer);
  }, [safeIndex, isPaused, isLast, reduceMotion, slides.length]);

  // Keyboard navigation
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.target instanceof HTMLInputElement || event.target instanceof HTMLTextAreaElement) {
        return;
      }
      if (event.key === "ArrowRight") {
        event.preventDefault();
        goNext();
      } else if (event.key === "ArrowLeft") {
        event.preventDefault();
        goPrev();
      } else if (event.key === " " || event.key.toLowerCase() === "p") {
        event.preventDefault();
        setIsPaused((prev) => !prev);
      }
    };

    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [goNext, goPrev]);

  const handleStageClick = (event: React.MouseEvent<HTMLElement>) => {
    const target = event.target as HTMLElement;
    if (target.closest("a, button")) {
      return;
    }
    const rect = event.currentTarget.getBoundingClientRect();
    const clickX = event.clientX - rect.left;
    if (clickX < rect.width * 0.3) {
      goPrev();
    } else {
      goNext();
    }
  };

  const handleTouchStart = (event: React.TouchEvent<HTMLElement>) => {
    touchStartX.current = event.touches[0]?.clientX ?? null;
    touchStartY.current = event.touches[0]?.clientY ?? null;
  };

  const handleTouchEnd = (event: React.TouchEvent<HTMLElement>) => {
    if (touchStartX.current === null || touchStartY.current === null) {
      return;
    }
    const endX = event.changedTouches[0]?.clientX ?? touchStartX.current;
    const endY = event.changedTouches[0]?.clientY ?? touchStartY.current;
    const deltaX = endX - touchStartX.current;
    const deltaY = endY - touchStartY.current;

    touchStartX.current = null;
    touchStartY.current = null;

    if (Math.abs(deltaX) > 48 && Math.abs(deltaX) > Math.abs(deltaY)) {
      if (deltaX < 0) {
        goNext();
      } else {
        goPrev();
      }
    }
  };

  return (
    <main
      id="wrapped-slideshow"
      onClick={handleStageClick}
      onTouchStart={handleTouchStart}
      onTouchEnd={handleTouchEnd}
      className={`relative flex min-h-screen supports-[min-height:100dvh]:min-h-[100dvh] w-full flex-col justify-between overflow-hidden transition-colors duration-500 ${palette.stageBg} ${palette.textPrimary} ${className}`}
    >
      <CourtBackdrop slideId={currentSlide.id} theme={currentSlide.theme} />
      {currentSlide.id === "summary" && !reduceMotion && <Confetti />}

      {/* Top story progress bars + header controls */}
      <header className="relative z-20 mx-auto w-full max-w-4xl px-4 pt-5 sm:px-6 sm:pt-7">
        <div
          className="flex items-center gap-1.5"
          role="tablist"
          aria-label={`SPORTSHUB Wrapped ${resolvedYear} slides`}
        >
          {slides.map((slide, index) => {
            const isComplete = index < safeIndex;
            const isActive = index === safeIndex;
            return (
              <button
                key={slide.id}
                type="button"
                role="tab"
                aria-selected={isActive}
                aria-label={`Slide ${index + 1} of ${slides.length}: ${slide.kicker}`}
                onClick={(e) => {
                  e.stopPropagation();
                  goToSlide(index);
                }}
                className="group relative flex-1 py-2 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[#F2B705]"
              >
                <span className={`block h-1 w-full overflow-hidden rounded-full ${palette.progressTrack}`}>
                  {isComplete ? (
                    <span className={`block h-full w-full rounded-full ${palette.progressFill}`} />
                  ) : isActive ? (
                    reduceMotion || isPaused || isLast ? (
                      <span className={`block h-full w-full rounded-full ${palette.progressFill}`} />
                    ) : (
                      <motion.span
                        key={`${slide.id}-${safeIndex}`}
                        initial={{ scaleX: 0 }}
                        animate={{ scaleX: 1 }}
                        transition={{ duration: SLIDE_DURATION_MS / 1000, ease: "linear" }}
                        style={{ transformOrigin: "left" }}
                        className={`block h-full w-full rounded-full ${palette.progressFill}`}
                      />
                    )
                  ) : null}
                </span>
              </button>
            );
          })}
        </div>

        <div className="mt-3 flex items-center justify-between gap-3">
          <div className="flex items-center gap-2.5">
            {mode === "private" ? (
              <Link
                href="/organiser/v2/dashboard"
                onClick={(e) => e.stopPropagation()}
                className={`inline-flex items-center gap-1.5 rounded-lg border px-2.5 py-1.5 text-xs font-semibold transition-colors ${palette.chromeBorder} ${palette.chromeBg} ${palette.chromeText}`}
              >
                <ArrowLeftIcon className="h-3.5 w-3.5 stroke-[2]" aria-hidden />
                <span className="hidden sm:inline">Dashboard</span>
              </Link>
            ) : (
              <Link
                href={username ? `/user/${username}` : "/"}
                onClick={(e) => e.stopPropagation()}
                className={`inline-flex items-center gap-1.5 rounded-lg border px-2.5 py-1.5 text-xs font-semibold transition-colors ${palette.chromeBorder} ${palette.chromeBg} ${palette.chromeText}`}
              >
                <ArrowLeftIcon className="h-3.5 w-3.5 stroke-[2]" aria-hidden />
                <span className="hidden sm:inline">SPORTSHUB</span>
              </Link>
            )}

            <span className={`font-mono text-[11px] uppercase tracking-[0.16em] ${palette.textMuted}`}>
              {String(safeIndex + 1).padStart(2, "0")} / {String(slides.length).padStart(2, "0")} ·{" "}
              {currentSlide.kicker}
            </span>
          </div>

          {!isLast && !reduceMotion && (
            <button
              type="button"
              onClick={(e) => {
                e.stopPropagation();
                setIsPaused((prev) => !prev);
              }}
              aria-label={isPaused ? "Resume slideshow" : "Pause slideshow"}
              className={`inline-flex items-center gap-1.5 rounded-lg border px-2.5 py-1.5 text-xs font-semibold transition-colors ${palette.chromeBorder} ${palette.chromeBg} ${palette.chromeText}`}
            >
              {isPaused ? (
                <>
                  <PlayIcon className="h-3.5 w-3.5 stroke-[2]" aria-hidden />
                  <span className="hidden sm:inline">Play</span>
                </>
              ) : (
                <>
                  <PauseIcon className="h-3.5 w-3.5 stroke-[2]" aria-hidden />
                  <span className="hidden sm:inline">Pause</span>
                </>
              )}
            </button>
          )}
        </div>
      </header>

      {/* Main slide stage */}
      <section
        aria-live="polite"
        className="relative z-10 flex flex-1 items-center justify-center px-5 py-8 sm:px-8"
      >
        <AnimatePresence mode="wait" custom={direction}>
          <motion.div
            key={currentSlide.id}
            custom={direction}
            initial={reduceMotion ? false : { opacity: 0, x: direction > 0 ? 40 : -40, scale: 0.985 }}
            animate={{ opacity: 1, x: 0, scale: 1 }}
            exit={reduceMotion ? undefined : { opacity: 0, x: direction > 0 ? -40 : 40, scale: 0.985 }}
            transition={{ duration: 0.36, ease: EASE }}
            className="w-full"
          >
            <WrappedSlideView
              slideId={currentSlide.id}
              data={data}
              year={resolvedYear}
              mode={mode}
              username={username}
              copied={copied}
              onCopyShareLink={handleCopyShareLink}
              onNext={goNext}
              onReplay={handleReplay}
            />
          </motion.div>
        </AnimatePresence>
      </section>

      {/* Bottom navigation bar */}
      <footer className="relative z-20 mx-auto flex w-full max-w-4xl items-center justify-between px-4 pb-5 sm:px-6 sm:pb-6">
        <button
          type="button"
          disabled={isFirst}
          onClick={(e) => {
            e.stopPropagation();
            goPrev();
          }}
          aria-label="Previous slide"
          className={`inline-flex items-center gap-1.5 rounded-xl border px-3.5 py-2 text-xs sm:text-sm font-semibold transition-colors disabled:opacity-30 disabled:pointer-events-none ${palette.chromeBorder} ${palette.chromeBg} ${palette.chromeText}`}
        >
          <ChevronLeftIcon className="h-4 w-4 stroke-[2]" aria-hidden />
          Back
        </button>

        <p className={`hidden sm:block font-mono text-[11px] uppercase tracking-[0.14em] ${palette.textMuted}`}>
          Tap stage or use arrow keys
        </p>

        <button
          type="button"
          disabled={isLast}
          onClick={(e) => {
            e.stopPropagation();
            goNext();
          }}
          aria-label="Next slide"
          className={`inline-flex items-center gap-1.5 rounded-xl border px-3.5 py-2 text-xs sm:text-sm font-semibold transition-colors disabled:opacity-30 disabled:pointer-events-none ${palette.chromeBorder} ${palette.chromeBg} ${palette.chromeText}`}
        >
          Next
          <ChevronRightIcon className="h-4 w-4 stroke-[2]" aria-hidden />
        </button>
      </footer>
    </main>
  );
}
