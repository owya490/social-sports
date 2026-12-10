"use client";

import Image from "@/components/elements/AppImage";
import { SportshubWrapped } from "@/interfaces/WrappedTypes";
import {
  formatCurrency,
  formatDate,
  formatMinutesToTime,
  formatNumber,
  formatSportLabel,
  getDefaultWrappedDateRange,
  getOrganiserArchetype,
} from "@/services/src/wrapped/wrappedUtils";
import {
  ArrowPathIcon,
  ArrowRightIcon,
  ArrowTopRightOnSquareIcon,
  CheckIcon,
  ShareIcon,
} from "@heroicons/react/24/outline";
import { motion, useReducedMotion } from "framer-motion";
import Link from "next/link";
import { useEffect, useState } from "react";
import { hasPositiveValue, WrappedSlideId } from "./wrappedSlides";

const EASE = [0.16, 1, 0.3, 1] as const;

const SPORT_ICON_PATHS: Record<string, string> = {
  volleyball: "/images/sport-icons/reshot-icon-volley-ball-NHZFG6TPSC.svg",
  badminton: "/images/sport-icons/reshot-icon-badminton-L2HG8MEXV6.svg",
  "pickle-ball": "/images/sport-icons/reshot-icon-table-tennis-HFEQCNR95U.svg",
  pickleball: "/images/sport-icons/reshot-icon-table-tennis-HFEQCNR95U.svg",
  cricket: "/images/sport-icons/reshot-icon-cricket-bat-and-ball-6ZKUANYD2F.svg",
  baseball: "/images/sport-icons/reshot-icon-baseball-bat-4VRP9QE3SA.svg",
  basketball: "/images/sport-icons/reshot-icon-basketball-YHLJCPQSNE.svg",
  soccer: "/images/sport-icons/reshot-icon-football-9BL6YR7JAD.svg",
  football: "/images/sport-icons/reshot-icon-football-9BL6YR7JAD.svg",
  tennis: "/images/sport-icons/reshot-icon-softball-LMUT5BZ9GJ.svg",
  oztag: "/images/sport-icons/reshot-icon-football-ii-YZ9N4X356K.svg",
  running: "/images/sport-icons/reshot-icon-running-person-Z8TRAJSB2M.svg",
};

const SPORT_STRIPE_COLORS = [
  { bar: "bg-[#F2B705]", badge: "bg-[#F2B705] text-[#0A0A0A]" },
  { bar: "bg-[#0052E0]", badge: "bg-[#0052E0] text-white" },
  { bar: "bg-[#E84321]", badge: "bg-[#E84321] text-white" },
  { bar: "bg-[#009952]", badge: "bg-[#009952] text-white" },
  { bar: "bg-[#0284C7]", badge: "bg-[#0284C7] text-white" },
];

const MONTHS_SHORT = [
  { short: "J", full: "January" },
  { short: "F", full: "February" },
  { short: "M", full: "March" },
  { short: "A", full: "April" },
  { short: "M", full: "May" },
  { short: "J", full: "June" },
  { short: "J", full: "July" },
  { short: "A", full: "August" },
  { short: "S", full: "September" },
  { short: "O", full: "October" },
  { short: "N", full: "November" },
  { short: "D", full: "December" },
];

function getSportIconPath(sport: string): string {
  return (
    SPORT_ICON_PATHS[sport.trim().toLowerCase()] || "/images/sport-icons/reshot-icon-cup-trophy-GSVFWX9UTZ.svg"
  );
}

interface SlideNumberProps {
  value: number;
  prefix?: string;
  suffix?: string;
  className?: string;
}

function SlideNumber({ value, prefix = "", suffix = "", className = "" }: SlideNumberProps) {
  const reduceMotion = useReducedMotion();
  const [animatedValue, setAnimatedValue] = useState<number | null>(null);

  useEffect(() => {
    if (reduceMotion || value <= 0) {
      return;
    }

    let frameId = 0;
    const durationMs = 950;
    const start = performance.now();

    const step = (now: number) => {
      const progress = Math.min(1, (now - start) / durationMs);
      const eased = 1 - Math.pow(1 - progress, 3);
      setAnimatedValue(Math.round(value * eased));
      if (progress < 1) {
        frameId = requestAnimationFrame(step);
      }
    };

    frameId = requestAnimationFrame(step);
    return () => cancelAnimationFrame(frameId);
  }, [value, reduceMotion]);

  const displayValue = reduceMotion || value <= 0 || animatedValue === null ? value : animatedValue;

  return (
    <span className={`tabular-nums ${className}`}>
      {prefix}
      {formatNumber(displayValue)}
      {suffix}
    </span>
  );
}

export interface WrappedSlideViewProps {
  slideId: WrappedSlideId;
  data: SportshubWrapped;
  year: number;
  mode: "private" | "public";
  username?: string;
  copied?: boolean;
  onCopyShareLink?: () => void;
  onNext: () => void;
  onReplay: () => void;
}

export function WrappedSlideView({
  slideId,
  data,
  year,
  mode,
  username,
  copied = false,
  onCopyShareLink,
  onNext,
  onReplay,
}: WrappedSlideViewProps) {
  const reduceMotion = useReducedMotion();
  const organiserName = data.organiserName || "Organiser";
  const dateRange = data.dateRange || getDefaultWrappedDateRange(year);
  const archetype = getOrganiserArchetype(data);

  const rise = (delay = 0) =>
    reduceMotion
      ? {}
      : {
          initial: { opacity: 0, y: 22 },
          animate: { opacity: 1, y: 0 },
          transition: { duration: 0.48, delay, ease: EASE },
        };

  const pop = (delay = 0, rotate = 0) =>
    reduceMotion
      ? {}
      : {
          initial: { opacity: 0, scale: 0.72, rotate: rotate - 8 },
          animate: { opacity: 1, scale: 1, rotate },
          transition: { type: "spring" as const, stiffness: 280, damping: 18, delay },
        };

  switch (slideId) {
    case "intro":
      return (
        <div className="flex flex-col items-center text-center max-w-2xl mx-auto">
          <motion.div {...pop(0, -3)} className="mb-6 inline-flex items-center gap-2.5 rounded-xl bg-[#F2B705] px-4 py-2 text-[#0A0A0A] shadow-lg">
            <Image src="/icons/Icon_white.svg" alt="SPORTSHUB" width={20} height={20} className="h-5 w-5 invert" />
            <span className="font-mono text-xs font-extrabold uppercase tracking-[0.2em]">
              SPORTSHUB · SEASON {year}
            </span>
          </motion.div>

          <motion.h1
            {...rise(0.08)}
            className="font-display text-[clamp(2.75rem,8.5vw,5.5rem)] font-black tracking-[-0.04em] leading-[0.95] text-white"
          >
            {organiserName}
          </motion.h1>

          <motion.div {...pop(0.18, 1.5)} className="mt-4 inline-flex items-center gap-3 rounded-2xl bg-[#0052E0] px-6 py-2.5 shadow-xl">
            <span className="font-display text-2xl sm:text-4xl font-black tracking-tight text-white">
              WRAPPED {year}
            </span>
            <span className="text-2xl sm:text-3xl" aria-hidden>
              🏆
            </span>
          </motion.div>

          <motion.p {...rise(0.24)} className="mt-6 text-base sm:text-lg text-white/80 max-w-md leading-relaxed">
            Your biggest rallies, loudest nights, favourite regulars, and every win on court this year.
          </motion.p>

          <motion.div
            {...rise(0.3)}
            className="mt-7 w-full max-w-md overflow-hidden rounded-2xl border border-white/15 bg-white/[0.06]"
          >
            <div className="grid grid-cols-4 h-1.5">
              <div className="bg-[#F2B705]" />
              <div className="bg-[#0052E0]" />
              <div className="bg-[#E84321]" />
              <div className="bg-[#009952]" />
            </div>
            <div className="flex items-center justify-between px-5 py-3.5 text-xs font-mono uppercase tracking-[0.12em] text-white/75">
              <span>{formatDate(dateRange.from)}</span>
              <span className="text-[#F2B705] font-bold">→</span>
              <span>{formatDate(dateRange.to)}</span>
            </div>
          </motion.div>

          <motion.div {...pop(0.38, 0)} className="mt-8">
            <button
              type="button"
              onClick={(e) => {
                e.stopPropagation();
                onNext();
              }}
              className="inline-flex items-center gap-3 rounded-2xl bg-[#F2B705] px-8 py-4 font-display text-base sm:text-lg font-black text-[#0A0A0A] shadow-[0_12px_32px_rgba(242,183,5,0.35)] hover:brightness-95 active:scale-[0.97] transition-[transform,filter]"
            >
              Let&apos;s play
              <ArrowRightIcon className="h-5 w-5 stroke-[2.5]" aria-hidden />
            </button>
          </motion.div>
        </div>
      );

    case "events": {
      const fullMatches = hasPositiveValue(data.totalHoursHosted)
        ? Math.max(1, Math.round(data.totalHoursHosted / 1.5))
        : 0;

      return (
        <div className="flex flex-col items-center text-center max-w-2xl mx-auto w-full">
          <motion.div {...pop(0, -2)} className="rounded-lg bg-[#0A0A0A] px-3.5 py-1.5 text-[#F2B705] font-mono text-xs font-bold uppercase tracking-[0.18em]">
            On Court in {year}
          </motion.div>

          <div className="relative mt-5 inline-flex items-center justify-center">
            <motion.div
              {...pop(0.08, 0)}
              className="font-display text-[clamp(5.5rem,20vw,11.5rem)] font-black tracking-[-0.05em] leading-[0.88] text-[#E84321]"
            >
              <SlideNumber value={data.eventsCreated} />
            </motion.div>

            {hasPositiveValue(data.soldOutEvents) && (
              <motion.div
                {...pop(0.26, 7)}
                className="absolute -right-6 -top-3 sm:-right-20 sm:top-2 rounded-xl border-2 border-[#0A0A0A] bg-[#F2B705] px-3 py-1.5 text-[#0A0A0A] shadow-lg"
              >
                <p className="font-mono text-[10px] font-black uppercase tracking-[0.14em] leading-none">
                  Full House
                </p>
                <p className="mt-0.5 font-display text-sm sm:text-base font-black leading-none tabular-nums">
                  {formatNumber(data.soldOutEvents)} sold out!
                </p>
              </motion.div>
            )}
          </div>

          <motion.h2
            {...rise(0.16)}
            className="mt-4 font-display text-2xl sm:text-4xl font-black tracking-tight text-[#0A0A0A]"
          >
            {data.eventsCreated === 1 ? "session brought to life." : "sessions brought to life."}
          </motion.h2>

          {fullMatches > 0 && (
            <motion.p {...rise(0.24)} className="mt-3 text-base sm:text-lg font-medium text-[#3F3A30] max-w-lg">
              That&apos;s <span className="font-black text-[#0052E0]">{formatNumber(data.totalHoursHosted || 0)} hours</span> of
              game time — roughly <span className="font-black text-[#0A0A0A]">{formatNumber(fullMatches)} full soccer matches</span>!
            </motion.p>
          )}

          <motion.div {...rise(0.32)} className="mt-8 flex flex-wrap items-center justify-center gap-3 w-full">
            {hasPositiveValue(data.totalHoursHosted) && (
              <div className="rounded-2xl bg-[#0052E0] px-5 py-4 text-left text-white shadow-lg min-w-[160px] flex-1 max-w-[220px]">
                <p className="font-mono text-[11px] uppercase tracking-[0.14em] text-white/70">Court Time</p>
                <p className="mt-1 font-display text-2xl sm:text-3xl font-black tabular-nums">
                  {formatNumber(data.totalHoursHosted)} hrs
                </p>
              </div>
            )}
            {hasPositiveValue(data.longestStreakWeeks) && data.longestStreakWeeks >= 2 && (
              <div className="rounded-2xl bg-[#0A0A0A] px-5 py-4 text-left text-white shadow-lg min-w-[160px] flex-1 max-w-[220px]">
                <p className="font-mono text-[11px] uppercase tracking-[0.14em] text-[#F2B705]">Hot Streak</p>
                <p className="mt-1 font-display text-2xl sm:text-3xl font-black tabular-nums">
                  {data.longestStreakWeeks} wks 🔥
                </p>
              </div>
            )}
          </motion.div>
        </div>
      );
    }

    case "crowd": {
      const fullSquads = hasPositiveValue(data.uniqueAttendees)
        ? Math.max(1, Math.round(data.uniqueAttendees / 12))
        : 0;
      const avgPerSession = hasPositiveValue(data.eventsCreated)
        ? Math.max(1, Math.round(data.ticketsSold / data.eventsCreated))
        : 0;

      return (
        <div className="flex flex-col items-center text-center max-w-2xl mx-auto w-full">
          <motion.span
            {...pop(0, -2)}
            className="rounded-lg bg-[#0A0A0A] px-3.5 py-1.5 font-mono text-xs font-bold uppercase tracking-[0.2em] text-white"
          >
            Stand Up &amp; Cheer
          </motion.span>

          <motion.div
            {...pop(0.08, 0)}
            className="mt-4 font-display text-[clamp(5rem,20vw,11rem)] font-black tracking-[-0.05em] leading-[0.88] text-[#0A0A0A]"
          >
            <SlideNumber value={data.ticketsSold} />
          </motion.div>

          <motion.div
            {...pop(0.18, -1.5)}
            className="mt-3 inline-block rounded-xl bg-[#0A0A0A] px-5 py-2 font-display text-xl sm:text-2xl font-black uppercase tracking-tight text-[#F2B705]"
          >
            tickets booked in {year} 🎟️
          </motion.div>

          {fullSquads > 0 && (
            <motion.p {...rise(0.24)} className="mt-4 text-base sm:text-lg font-semibold text-[#0A0A0A]/85 max-w-lg">
              {formatNumber(data.uniqueAttendees || 0)} unique players — enough to fill{" "}
              <span className="underline decoration-[#0A0A0A] decoration-2 underline-offset-4 font-black">
                {formatNumber(fullSquads)} full teams
              </span>
              !
            </motion.p>
          )}

          <motion.div {...rise(0.32)} className="mt-7 grid w-full max-w-xl grid-cols-1 sm:grid-cols-2 gap-3.5 text-left">
            {hasPositiveValue(data.repeatAttendeeRate) && (
              <div className="rounded-2xl bg-[#0A0A0A] p-5 text-white shadow-xl">
                <div className="flex items-baseline justify-between">
                  <p className="font-mono text-[11px] uppercase tracking-[0.14em] text-white/60">Came Back For More</p>
                  <span className="font-display text-2xl font-black text-[#F2B705] tabular-nums">
                    {data.repeatAttendeeRate}%
                  </span>
                </div>
                <div className="mt-3 h-2.5 w-full rounded-full bg-white/15 overflow-hidden">
                  <motion.div
                    initial={reduceMotion ? false : { width: 0 }}
                    animate={{ width: `${Math.min(100, data.repeatAttendeeRate)}%` }}
                    transition={{ duration: 0.85, delay: 0.4, ease: EASE }}
                    className="h-full rounded-full bg-[#F2B705]"
                  />
                </div>
                <p className="mt-2.5 text-xs text-white/70">of your players returned for 2+ sessions</p>
              </div>
            )}

            {avgPerSession > 0 && (
              <div className="rounded-2xl bg-white p-5 text-[#0A0A0A] shadow-xl flex flex-col justify-between">
                <p className="font-mono text-[11px] uppercase tracking-[0.14em] text-[#525252]">Average Turnout</p>
                <p className="mt-2 font-display text-3xl sm:text-4xl font-black tabular-nums">
                  {formatNumber(avgPerSession)}{" "}
                  <span className="text-base font-bold text-[#525252]">players / session</span>
                </p>
              </div>
            )}
          </motion.div>
        </div>
      );
    }

    case "rhythm": {
      const hasDayAndSlot = Boolean(data.favoriteDayOfWeek && data.favoriteTimeSlot);

      return (
        <div className="flex flex-col items-center text-center max-w-2xl mx-auto w-full">
          <motion.span
            {...pop(0, -2)}
            className="rounded-lg bg-[#F2B705] px-3.5 py-1.5 font-mono text-xs font-black uppercase tracking-[0.18em] text-[#0A0A0A]"
          >
            Your Match-Day Rhythm
          </motion.span>

          <motion.div {...pop(0.1, -1.5)} className="mt-5">
            {hasDayAndSlot ? (
              <h2 className="font-display text-[clamp(2.75rem,9vw,5.5rem)] font-black tracking-[-0.04em] leading-[0.95] uppercase">
                <span className="block text-[#F2B705]">{data.favoriteDayOfWeek}</span>
                <span className="block text-white">{data.favoriteTimeSlot}s</span>
              </h2>
            ) : (
              <h2 className="font-display text-[clamp(2.75rem,9vw,5rem)] font-black tracking-[-0.04em] leading-none text-[#F2B705] uppercase">
                {data.favoriteDayOfWeek || data.busiestMonth || `${data.longestStreakWeeks} Weeks Strong`}
              </h2>
            )}
          </motion.div>

          <motion.p {...rise(0.2)} className="mt-4 text-base sm:text-lg text-white/85 max-w-md">
            When your courts were loudest and your group chat never stopped buzzing.
          </motion.p>

          {/* 12-Month Calendar Pulse */}
          {data.busiestMonth && (
            <motion.div
              {...rise(0.28)}
              className="mt-7 w-full max-w-xl rounded-2xl bg-white/10 border border-white/20 p-5 backdrop-blur-sm"
            >
              <div className="flex items-center justify-between gap-2 text-left">
                <div>
                  <p className="font-mono text-[11px] uppercase tracking-[0.14em] text-white/70">Peak Month</p>
                  <p className="font-display text-2xl sm:text-3xl font-black text-white">{data.busiestMonth}</p>
                </div>
                {hasPositiveValue(data.busiestMonthEvents) && (
                  <span className="rounded-xl bg-[#F2B705] px-3.5 py-2 font-display text-sm sm:text-base font-black text-[#0A0A0A] tabular-nums">
                    {data.busiestMonthEvents} {data.busiestMonthEvents === 1 ? "session" : "sessions"}
                  </span>
                )}
              </div>

              <div className="mt-4 grid grid-cols-12 gap-1.5">
                {MONTHS_SHORT.map((month, idx) => {
                  const isBusiest = month.full.toLowerCase() === data.busiestMonth?.toLowerCase();
                  return (
                    <motion.div
                      key={`${month.full}-${idx}`}
                      initial={reduceMotion ? false : { scaleY: 0.4, opacity: 0 }}
                      animate={{ scaleY: 1, opacity: 1 }}
                      transition={{ delay: 0.32 + idx * 0.03, duration: 0.35, ease: EASE }}
                      className={`flex flex-col items-center justify-center rounded-lg py-2 font-mono text-xs font-bold ${
                        isBusiest
                          ? "bg-[#F2B705] text-[#0A0A0A] scale-110 shadow-lg"
                          : "bg-white/10 text-white/65"
                      }`}
                    >
                      {month.short}
                    </motion.div>
                  );
                })}
              </div>
            </motion.div>
          )}

          {hasPositiveValue(data.longestStreakWeeks) && data.longestStreakWeeks >= 2 && (
            <motion.div
              {...pop(0.42, 2)}
              className="mt-5 inline-flex items-center gap-2.5 rounded-2xl bg-[#E84321] px-5 py-2.5 text-white shadow-xl"
            >
              <span className="text-lg" aria-hidden>
                🔥
              </span>
              <span className="font-display text-sm sm:text-base font-black tracking-tight">
                {data.longestStreakWeeks}-WEEK UNBROKEN STREAK
              </span>
            </motion.div>
          )}
        </div>
      );
    }

    case "sports": {
      const sports = (data.sportsBreakdown || []).slice(0, 5);
      const topSport = sports[0];
      const maxCount = topSport ? topSport.eventCount : 1;

      return (
        <div className="flex flex-col items-center text-center max-w-xl mx-auto w-full">
          {topSport && (
            <motion.div
              {...pop(0, -6)}
              className="mb-4 flex h-20 w-20 items-center justify-center rounded-2xl bg-[#F2B705] shadow-lg"
            >
              <Image
                src={getSportIconPath(topSport.sport)}
                alt={formatSportLabel(topSport.sport)}
                width={44}
                height={44}
                className="h-11 w-11"
              />
            </motion.div>
          )}

          <motion.p {...rise(0.08)} className="font-mono text-xs font-bold uppercase tracking-[0.2em] text-[#0052E0]">
            Your #1 Sport
          </motion.p>

          <motion.h2
            {...rise(0.14)}
            className="mt-2 font-display text-[clamp(2.5rem,9vw,4.75rem)] font-black tracking-[-0.04em] leading-none text-[#0A0A0A]"
          >
            {topSport ? formatSportLabel(topSport.sport) : "Social Sport"}
          </motion.h2>

          <motion.p {...rise(0.2)} className="mt-3 text-sm sm:text-base font-medium text-[#525252]">
            {sports.length === 1
              ? `100% locked in on ${formatSportLabel(topSport.sport)} all year.`
              : `Your top pick across ${sports.length} sports on SPORTSHUB.`}
          </motion.p>

          <motion.div {...rise(0.26)} className="mt-7 w-full space-y-3 text-left">
            {sports.map((entry, idx) => {
              const widthPercent = Math.max(16, Math.round((entry.eventCount / maxCount) * 100));
              const style = SPORT_STRIPE_COLORS[idx % SPORT_STRIPE_COLORS.length];
              return (
                <div
                  key={entry.sport}
                  className="rounded-2xl border border-[#E5E5E5] bg-[#FAFAFA] p-3.5 shadow-sm"
                >
                  <div className="flex items-center justify-between gap-3">
                    <div className="flex items-center gap-2.5 min-w-0">
                      <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-white border border-[#E5E5E5]">
                        <Image
                          src={getSportIconPath(entry.sport)}
                          alt=""
                          width={20}
                          height={20}
                          className="h-5 w-5"
                        />
                      </span>
                      <span className="font-display text-base font-bold text-[#0A0A0A] truncate">
                        {formatSportLabel(entry.sport)}
                      </span>
                    </div>
                    <span
                      className={`shrink-0 rounded-lg px-2.5 py-1 font-mono text-xs font-bold tabular-nums ${style.badge}`}
                    >
                      {entry.eventCount} {entry.eventCount === 1 ? "session" : "sessions"}
                    </span>
                  </div>
                  <div className="mt-2.5 h-3 w-full rounded-full bg-[#EBEBEB] overflow-hidden">
                    <motion.div
                      initial={reduceMotion ? false : { width: 0 }}
                      animate={{ width: `${widthPercent}%` }}
                      transition={{ duration: 0.7, delay: 0.3 + idx * 0.08, ease: EASE }}
                      className={`h-full rounded-full ${style.bar}`}
                    />
                  </div>
                </div>
              );
            })}
          </motion.div>
        </div>
      );
    }

    case "biggest-hit": {
      const topEvent = data.mostPopularEvent;
      return (
        <div className="flex flex-col items-center text-center max-w-lg mx-auto w-full">
          <motion.span
            {...pop(0, -3)}
            className="rounded-lg bg-[#0A0A0A] px-4 py-1.5 font-mono text-xs font-black uppercase tracking-[0.18em] text-[#F2B705] shadow-md"
          >
            🔥 Match of the Year
          </motion.span>

          {/* Match-day Poster Card */}
          <motion.div
            {...pop(0.1, -1.2)}
            className="relative mt-6 w-full rounded-3xl bg-[#FFF9EB] p-4 sm:p-5 text-left text-[#0A0A0A] shadow-2xl"
          >
            <div className="absolute -right-3 -top-4 rotate-6 rounded-xl border-2 border-[#0A0A0A] bg-[#F2B705] px-3 py-1 font-mono text-[11px] font-black uppercase tracking-[0.12em] text-[#0A0A0A] shadow-md">
              #1 Hit
            </div>

            {topEvent.eventImage && (
              <div className="overflow-hidden rounded-2xl bg-[#0A0A0A]">
                <div className="relative aspect-video w-full">
                  <Image
                    src={topEvent.eventImage}
                    alt={topEvent.name}
                    fill
                    sizes="(max-width: 640px) 100vw, 448px"
                    className="object-cover"
                  />
                </div>
              </div>
            )}

            <h2 className="mt-4 font-display text-2xl sm:text-3xl font-black tracking-tight leading-tight text-[#0A0A0A]">
              {topEvent.name}
            </h2>

            <div className="mt-4 grid grid-cols-2 gap-3">
              <div className="rounded-xl bg-[#0052E0] px-4 py-3 text-white">
                <p className="font-mono text-[10px] uppercase tracking-[0.14em] text-white/75">Page Views</p>
                <p className="mt-0.5 font-display text-2xl font-black tabular-nums">
                  {formatNumber(topEvent.attendance)}
                </p>
              </div>
              <div className="rounded-xl bg-[#0A0A0A] px-4 py-3 text-white">
                <p className="font-mono text-[10px] uppercase tracking-[0.14em] text-[#F2B705]">Revenue</p>
                <p className="mt-0.5 font-display text-2xl font-black text-[#F2B705] tabular-nums">
                  {formatCurrency(topEvent.revenue)}
                </p>
              </div>
            </div>
          </motion.div>

          <motion.div {...rise(0.28)} className="mt-6">
            <Link
              href={`/event/${topEvent.eventId}`}
              target="_blank"
              rel="noopener noreferrer"
              onClick={(e) => e.stopPropagation()}
              className="inline-flex items-center gap-2 rounded-xl bg-[#0A0A0A] px-5 py-3 text-sm font-bold text-white shadow-lg hover:bg-black/85 transition-colors"
            >
              Open event page
              <ArrowTopRightOnSquareIcon className="h-4 w-4 stroke-[2]" aria-hidden />
            </Link>
          </motion.div>
        </div>
      );
    }

    case "mvps": {
      const attendees = (data.topRegularAttendees || []).slice(0, 5);
      const podiumEntries = [
        attendees[1] ? { rank: 2, attendee: attendees[1], height: "h-28 sm:h-32", bg: "bg-[#0052E0] text-white", medal: "🥈" } : null,
        attendees[0] ? { rank: 1, attendee: attendees[0], height: "h-36 sm:h-44", bg: "bg-[#F2B705] text-[#0A0A0A]", medal: "👑" } : null,
        attendees[2] ? { rank: 3, attendee: attendees[2], height: "h-24 sm:h-28", bg: "bg-[#E84321] text-white", medal: "🥉" } : null,
      ].filter((item): item is NonNullable<typeof item> => item !== null);
      const bench = attendees.slice(3, 5);

      return (
        <div className="flex flex-col items-center text-center max-w-2xl mx-auto w-full">
          <motion.span
            {...pop(0, -2)}
            className="rounded-lg bg-[#F2B705] px-3.5 py-1.5 font-mono text-xs font-black uppercase tracking-[0.18em] text-[#0A0A0A]"
          >
            Clubhouse Podium
          </motion.span>

          <motion.h2
            {...rise(0.08)}
            className="mt-3 font-display text-3xl sm:text-5xl font-black tracking-[-0.04em] text-white"
          >
            Your Top Regulars
          </motion.h2>

          {/* Animated 3-Step Sports Podium */}
          <div className="mt-8 flex w-full max-w-xl items-end justify-center gap-2.5 sm:gap-4">
            {podiumEntries.map((slot, i) => (
              <div key={`${slot.rank}-${slot.attendee.name}`} className="flex flex-1 flex-col items-center min-w-0">
                <motion.div
                  {...rise(0.18 + i * 0.08)}
                  className="mb-2.5 w-full px-1 text-center"
                >
                  <span className="text-2xl sm:text-3xl" aria-hidden>
                    {slot.medal}
                  </span>
                  <p className="mt-1 truncate font-display text-sm sm:text-base font-black text-white">
                    {slot.attendee.name}
                  </p>
                  {mode === "private" && slot.attendee.email && (
                    <p className="truncate text-[11px] text-white/55">{slot.attendee.email}</p>
                  )}
                </motion.div>

                <motion.div
                  initial={reduceMotion ? false : { scaleY: 0, opacity: 0 }}
                  animate={{ scaleY: 1, opacity: 1 }}
                  transition={{
                    type: "spring",
                    stiffness: 220,
                    damping: 20,
                    delay: slot.rank === 1 ? 0.34 : 0.22,
                  }}
                  style={{ transformOrigin: "bottom" }}
                  className={`flex w-full flex-col items-center justify-between rounded-t-2xl px-2 py-3.5 shadow-xl ${slot.height} ${slot.bg}`}
                >
                  <span className="font-mono text-xs font-black uppercase tracking-[0.14em] opacity-80">
                    #{slot.rank}
                  </span>
                  <div className="text-center">
                    <p className="font-display text-2xl sm:text-3xl font-black leading-none tabular-nums">
                      {slot.attendee.attendanceCount}
                    </p>
                    <p className="mt-1 font-mono text-[10px] font-bold uppercase tracking-[0.1em] opacity-80">
                      {slot.attendee.attendanceCount === 1 ? "ticket" : "tickets"}
                    </p>
                  </div>
                </motion.div>
              </div>
            ))}
          </div>

          {bench.length > 0 && (
            <motion.div {...rise(0.45)} className="mt-4 grid w-full max-w-xl grid-cols-1 sm:grid-cols-2 gap-2.5 text-left">
              {bench.map((attendee, idx) => (
                <div
                  key={`${attendee.name}-${idx}`}
                  className="flex items-center justify-between gap-3 rounded-xl border border-white/15 bg-white/[0.06] px-4 py-2.5"
                >
                  <div className="min-w-0">
                    <p className="truncate font-sans text-sm font-bold text-white">
                      <span className="font-mono text-xs text-[#F2B705] mr-2">#{idx + 4}</span>
                      {attendee.name}
                    </p>
                    {mode === "private" && attendee.email && (
                      <p className="truncate text-[11px] text-white/50">{attendee.email}</p>
                    )}
                  </div>
                  <span className="shrink-0 font-mono text-xs font-bold text-white/80 tabular-nums">
                    {attendee.attendanceCount} tix
                  </span>
                </div>
              ))}
            </motion.div>
          )}
        </div>
      );
    }

    case "persona": {
      const traits: { label: string; bg: string }[] = [];
      if (hasPositiveValue(data.soldOutEvents)) {
        traits.push({ label: `${data.soldOutEvents} SOLD OUT`, bg: "bg-[#E84321] text-white" });
      }
      if (hasPositiveValue(data.longestStreakWeeks) && data.longestStreakWeeks >= 2) {
        traits.push({ label: `${data.longestStreakWeeks}-WK STREAK`, bg: "bg-[#0052E0] text-white" });
      }
      if (hasPositiveValue(data.repeatAttendeeRate)) {
        traits.push({ label: `${data.repeatAttendeeRate}% REGULARS`, bg: "bg-[#009952] text-white" });
      }
      if (traits.length === 0) {
        traits.push({ label: `${data.eventsCreated} SESSIONS`, bg: "bg-[#0052E0] text-white" });
      }

      return (
        <div className="flex flex-col items-center text-center max-w-xl mx-auto w-full">
          <motion.p {...rise(0)} className="font-mono text-xs font-black uppercase tracking-[0.22em] text-[#0A0A0A]/75">
            Your {year} Organiser Persona
          </motion.p>

          <motion.div
            {...pop(0.12, -1.5)}
            className="mt-6 w-full overflow-hidden rounded-3xl bg-[#0B0D14] text-white shadow-2xl"
          >
            <div className="grid grid-cols-4 h-2.5">
              <div className="bg-[#0052E0]" />
              <div className="bg-[#E84321]" />
              <div className="bg-[#009952]" />
              <div className="bg-white" />
            </div>

            <div className="px-6 py-8 sm:px-8 sm:py-10">
              <motion.span
                {...pop(0.24, 3)}
                className="inline-block rounded-lg bg-[#F2B705] px-3.5 py-1 font-mono text-xs font-black uppercase tracking-[0.18em] text-[#0A0A0A]"
              >
                {archetype.code}
              </motion.span>

              <h2 className="mt-5 font-display text-[clamp(2.5rem,9vw,4.5rem)] font-black tracking-[-0.04em] leading-[0.95] text-white">
                {archetype.title}
              </h2>

              <p className="mt-4 text-base sm:text-lg text-white/80 max-w-md mx-auto leading-relaxed">
                {archetype.subtitle}
              </p>

              <div className="mt-7 flex flex-wrap items-center justify-center gap-2.5">
                {traits.slice(0, 3).map((trait) => (
                  <span
                    key={trait.label}
                    className={`rounded-xl px-3.5 py-1.5 font-mono text-xs font-black uppercase tracking-[0.1em] ${trait.bg}`}
                  >
                    {trait.label}
                  </span>
                ))}
              </div>
            </div>
          </motion.div>
        </div>
      );
    }

    case "box-office": {
      const hasSales = hasPositiveValue(data.totalSales);
      const salesDollars = Math.round((data.totalSales || 0) / 100);
      const avgTicketCents =
        hasSales && hasPositiveValue(data.ticketsSold) ? Math.round(data.totalSales / data.ticketsSold) : 0;

      return (
        <div className="flex flex-col items-center text-center max-w-2xl mx-auto w-full">
          <motion.span
            {...pop(0, -2)}
            className="rounded-lg bg-[#0A0A0A] px-3.5 py-1.5 font-mono text-xs font-black uppercase tracking-[0.18em] text-[#F2B705]"
          >
            {hasSales ? "Box Office" : "Total Reach"}
          </motion.span>

          <motion.div
            {...pop(0.08, 0)}
            className="mt-5 font-display text-[clamp(4rem,16vw,9rem)] font-black tracking-[-0.05em] leading-[0.9] text-[#F2B705] drop-shadow-sm"
          >
            {hasSales ? <SlideNumber value={salesDollars} prefix="$" /> : <SlideNumber value={data.totalEventViews} />}
          </motion.div>

          <motion.p
            {...rise(0.18)}
            className="mt-4 font-display text-xl sm:text-3xl font-black tracking-tight text-white"
          >
            {hasSales ? "collected with instant payouts 💸" : "eyes on your sessions this year 👀"}
          </motion.p>

          <motion.div {...rise(0.28)} className="mt-8 flex flex-wrap items-center justify-center gap-3.5 w-full max-w-lg">
            {hasSales && hasPositiveValue(data.totalEventViews) && (
              <div className="flex-1 min-w-[170px] rounded-2xl bg-white p-5 text-left text-[#0A0A0A] shadow-xl -rotate-1">
                <p className="font-mono text-[11px] uppercase tracking-[0.14em] text-[#525252]">Event Page Views</p>
                <p className="mt-1 font-display text-3xl font-black tabular-nums">
                  {formatNumber(data.totalEventViews)}
                </p>
              </div>
            )}
            {avgTicketCents > 0 && (
              <div className="flex-1 min-w-[170px] rounded-2xl bg-[#0A0A0A] p-5 text-left text-white shadow-xl rotate-1">
                <p className="font-mono text-[11px] uppercase tracking-[0.14em] text-[#F2B705]">Avg Ticket</p>
                <p className="mt-1 font-display text-3xl font-black text-white tabular-nums">
                  {formatCurrency(avgTicketCents)}
                </p>
              </div>
            )}
          </motion.div>
        </div>
      );
    }

    case "savings": {
      const hasFeesSaved = hasPositiveValue(data.feesSavedVsEventbrite);
      const hasTimeSaved = hasPositiveValue(data.minutesSavedBookkeeping);
      const fullDaysSaved = Math.floor((data.minutesSavedBookkeeping || 0) / (60 * 24));

      return (
        <div className="flex flex-col items-center text-center max-w-2xl mx-auto w-full">
          <motion.span
            {...pop(0, -2)}
            className="rounded-lg bg-[#F2B705] px-3.5 py-1.5 font-mono text-xs font-black uppercase tracking-[0.18em] text-[#0A0A0A]"
          >
            Smart Organising
          </motion.span>

          <motion.h2
            {...rise(0.08)}
            className="mt-3 font-display text-3xl sm:text-5xl font-black tracking-[-0.04em] text-white"
          >
            More play. Less admin.
          </motion.h2>

          <motion.div
            {...rise(0.18)}
            className={`mt-8 grid w-full gap-4 text-left ${
              hasFeesSaved && hasTimeSaved ? "grid-cols-1 sm:grid-cols-2" : "grid-cols-1 max-w-md"
            }`}
          >
            {hasFeesSaved && (
              <div className="rounded-3xl bg-white p-6 text-[#0A0A0A] shadow-2xl">
                <span className="inline-block rounded-lg bg-[#F2B705] px-2.5 py-1 font-mono text-[10px] font-black uppercase tracking-[0.12em] text-[#0A0A0A]">
                  Back in your club
                </span>
                <p className="mt-4 font-display text-4xl sm:text-5xl font-black tracking-[-0.04em] text-[#009952] tabular-nums">
                  <SlideNumber value={Math.round(data.feesSavedVsEventbrite / 100)} prefix="$" />
                </p>
                <p className="mt-2 font-display text-base font-bold text-[#0A0A0A]">saved vs Eventbrite fees</p>
                <p className="mt-2 text-xs text-[#525252] leading-relaxed">
                  Eventbrite 5.35% + $1.19/ticket compared with Stripe + SPORTSHUB fees.
                </p>
              </div>
            )}

            {hasTimeSaved && (
              <div className="rounded-3xl bg-[#0B0D14] p-6 text-white shadow-2xl">
                <span className="inline-block rounded-lg bg-white/15 px-2.5 py-1 font-mono text-[10px] font-black uppercase tracking-[0.12em] text-[#F2B705]">
                  Zero bank-transfer chases
                </span>
                <p className="mt-4 font-display text-4xl sm:text-5xl font-black tracking-[-0.04em] text-[#F2B705] tabular-nums">
                  {formatMinutesToTime(data.minutesSavedBookkeeping)}
                </p>
                <p className="mt-2 font-display text-base font-bold text-white">
                  {fullDaysSaved >= 2
                    ? `That's ${fullDaysSaved} full days of admin skipped!`
                    : "of manual bookkeeping skipped!"}
                </p>
                <p className="mt-2 text-xs text-white/60 leading-relaxed">
                  Estimated at 5 minutes saved per ticket for automatic payment matching.
                </p>
              </div>
            )}
          </motion.div>
        </div>
      );
    }

    case "summary": {
      const topSportEntry = data.sportsBreakdown && data.sportsBreakdown[0];
      const summaryCells: { label: string; value: string; tone: string }[] = [
        { label: "Sessions", value: formatNumber(data.eventsCreated), tone: "bg-[#F2B705] text-[#0A0A0A]" },
        { label: "Tickets", value: formatNumber(data.ticketsSold), tone: "bg-[#0052E0] text-white" },
      ];

      if (hasPositiveValue(data.uniqueAttendees)) {
        summaryCells.push({
          label: "Unique Players",
          value: formatNumber(data.uniqueAttendees),
          tone: "bg-[#E84321] text-white",
        });
      } else if (hasPositiveValue(data.totalEventViews)) {
        summaryCells.push({
          label: "Page Views",
          value: formatNumber(data.totalEventViews),
          tone: "bg-[#E84321] text-white",
        });
      }

      if (topSportEntry) {
        summaryCells.push({
          label: "Top Sport",
          value: formatSportLabel(topSportEntry.sport),
          tone: "bg-[#009952] text-white",
        });
      } else if (hasPositiveValue(data.totalHoursHosted)) {
        summaryCells.push({
          label: "Court Hours",
          value: `${formatNumber(data.totalHoursHosted)} hrs`,
          tone: "bg-[#009952] text-white",
        });
      } else if (hasPositiveValue(data.feesSavedVsEventbrite)) {
        summaryCells.push({
          label: "Fees Saved",
          value: formatCurrency(data.feesSavedVsEventbrite),
          tone: "bg-[#009952] text-white",
        });
      }

      return (
        <div className="flex flex-col items-center text-center max-w-lg mx-auto w-full">
          {/* Screenshot-ready vibrant 2026 Season Pass */}
          <motion.div
            {...pop(0.05, 0)}
            className="w-full overflow-hidden rounded-3xl bg-white text-[#0A0A0A] text-left shadow-[0_24px_64px_rgba(0,0,0,0.55)]"
          >
            <div className="grid grid-cols-4 h-2.5">
              <div className="bg-[#F2B705]" />
              <div className="bg-[#0052E0]" />
              <div className="bg-[#E84321]" />
              <div className="bg-[#009952]" />
            </div>

            <div className="flex items-center justify-between bg-[#0B0D14] px-5 py-3.5 text-white">
              <span className="font-mono text-xs font-black uppercase tracking-[0.16em] text-[#F2B705]">
                SPORTSHUB WRAPPED {year}
              </span>
              <span className="rounded-md bg-[#F2B705] px-2.5 py-0.5 font-mono text-[10px] font-black uppercase tracking-[0.12em] text-[#0A0A0A]">
                {archetype.code}
              </span>
            </div>

            <div className="px-5 pt-5 pb-4">
              <p className="font-mono text-[11px] font-bold uppercase tracking-[0.14em] text-[#737373]">
                Official Season Pass
              </p>
              <h2 className="mt-1 font-display text-2xl sm:text-3xl font-black tracking-tight text-[#0A0A0A] truncate">
                {organiserName}
              </h2>
              <p className="mt-0.5 text-sm font-bold text-[#0052E0]">{archetype.title} 🏆</p>

              <div className="my-4 border-t-2 border-dashed border-[#E5E5E5]" />

              <div className="grid grid-cols-2 gap-2.5">
                {summaryCells.slice(0, 4).map((cell) => (
                  <div key={cell.label} className={`rounded-2xl px-4 py-3 ${cell.tone}`}>
                    <p className="font-mono text-[10px] font-bold uppercase tracking-[0.12em] opacity-80">
                      {cell.label}
                    </p>
                    <p className="mt-1 font-display text-lg sm:text-xl font-black tabular-nums truncate">
                      {cell.value}
                    </p>
                  </div>
                ))}
              </div>
            </div>

            <div className="flex items-center justify-between border-t border-[#EBEBEB] bg-[#F7F7F7] px-5 py-3 text-[11px] font-mono font-semibold text-[#525252]">
              <span>
                {formatDate(dateRange.from)} — {formatDate(dateRange.to)}
              </span>
              <span>sportshub.net.au</span>
            </div>
          </motion.div>

          <motion.div
            {...rise(0.22)}
            className="mt-6 flex flex-wrap items-center justify-center gap-3 w-full"
          >
            {mode === "private" ? (
              <>
                <button
                  type="button"
                  onClick={(e) => {
                    e.stopPropagation();
                    onCopyShareLink?.();
                  }}
                  className="inline-flex items-center justify-center gap-2 rounded-xl bg-[#F2B705] px-5 py-3 text-sm font-black text-[#0A0A0A] shadow-lg hover:brightness-95 transition-[filter]"
                >
                  {copied ? (
                    <>
                      <CheckIcon className="h-4 w-4 stroke-[2.5]" aria-hidden />
                      Link Copied!
                    </>
                  ) : (
                    <>
                      <ShareIcon className="h-4 w-4 stroke-[2.2]" aria-hidden />
                      Share Your Wrapped
                    </>
                  )}
                </button>

                <button
                  type="button"
                  onClick={(e) => {
                    e.stopPropagation();
                    onReplay();
                  }}
                  className="inline-flex items-center justify-center gap-2 rounded-xl border border-white/25 bg-white/10 px-4 py-3 text-sm font-bold text-white hover:bg-white/20 transition-colors"
                >
                  <ArrowPathIcon className="h-4 w-4 stroke-[2]" aria-hidden />
                  Replay
                </button>

                <Link
                  href="/organiser/v2/dashboard"
                  onClick={(e) => e.stopPropagation()}
                  className="inline-flex items-center justify-center rounded-xl border border-white/20 bg-transparent px-4 py-3 text-sm font-semibold text-white/80 hover:text-white hover:bg-white/10 transition-colors"
                >
                  Dashboard
                </Link>
              </>
            ) : (
              <>
                {username && (
                  <Link
                    href={`/user/${username}`}
                    onClick={(e) => e.stopPropagation()}
                    className="inline-flex items-center justify-center gap-2 rounded-xl bg-[#F2B705] px-5 py-3 text-sm font-black text-[#0A0A0A] shadow-lg hover:brightness-95 transition-[filter]"
                  >
                    View {organiserName}&apos;s Events
                    <ArrowRightIcon className="h-4 w-4 stroke-[2.5]" aria-hidden />
                  </Link>
                )}

                <Link
                  href="/register"
                  onClick={(e) => e.stopPropagation()}
                  className="inline-flex items-center justify-center rounded-xl border border-white/25 bg-white/10 px-4 py-3 text-sm font-bold text-white hover:bg-white/20 transition-colors"
                >
                  Host on SPORTSHUB
                </Link>

                <button
                  type="button"
                  onClick={(e) => {
                    e.stopPropagation();
                    onReplay();
                  }}
                  className="inline-flex items-center justify-center gap-2 rounded-xl border border-white/20 bg-transparent px-4 py-3 text-sm font-semibold text-white/80 hover:text-white hover:bg-white/10 transition-colors"
                >
                  <ArrowPathIcon className="h-4 w-4 stroke-[2]" aria-hidden />
                  Replay
                </button>
              </>
            )}
          </motion.div>

          <motion.p {...rise(0.3)} className="mt-4 text-xs text-white/50">
            Best-effort stats. Here&apos;s to an even bigger {year + 1} on court!
          </motion.p>
        </div>
      );
    }
  }
}
