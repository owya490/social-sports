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

  const rise = (delay = 0) =>
    reduceMotion
      ? {}
      : {
          initial: { opacity: 0, y: 20 },
          animate: { opacity: 1, y: 0 },
          transition: { duration: 0.45, delay, ease: EASE },
        };

  const pop = (delay = 0, rotate = 0) =>
    reduceMotion
      ? {}
      : {
          initial: { opacity: 0, scale: 0.92, rotate },
          animate: { opacity: 1, scale: 1, rotate },
          transition: { duration: 0.45, delay, ease: EASE },
        };

  switch (slideId) {
    case "intro":
      return (
        <div className="flex flex-col items-center text-center max-w-2xl mx-auto">
          <motion.div {...rise(0)} className="mb-5 flex flex-col items-center gap-2">
            <Image
              src="/icons/Icon_white.svg"
              alt="SPORTSHUB"
              width={96}
              height={96}
              className="h-20 w-20 sm:h-24 sm:w-24 object-contain"
            />
            <span className="font-mono text-xs sm:text-sm font-bold uppercase tracking-[0.22em] text-[#F2B705]">
              SPORTSHUB WRAPPED {year}
            </span>
          </motion.div>

          <motion.h1
            {...rise(0.08)}
            className="font-display text-[clamp(2.75rem,8.5vw,5.5rem)] font-black tracking-[-0.04em] leading-[0.95] text-white"
          >
            {organiserName}
          </motion.h1>

          <motion.div
            {...rise(0.16)}
            className="mt-8 w-full max-w-md overflow-hidden rounded-2xl border border-white/15 bg-white/[0.06]"
          >
            <div className="grid grid-cols-4 h-1.5">
              <div className="bg-[#F2B705]" />
              <div className="bg-[#0052E0]" />
              <div className="bg-[#E84321]" />
              <div className="bg-[#009952]" />
            </div>
            <div className="flex items-center justify-between px-5 py-3.5 text-xs font-mono uppercase tracking-[0.12em] text-white/80">
              <span>{formatDate(dateRange.from)}</span>
              <span className="text-[#F2B705] font-bold">→</span>
              <span>{formatDate(dateRange.to)}</span>
            </div>
          </motion.div>

          <motion.div {...pop(0.24, 0)} className="mt-8">
            <button
              type="button"
              onClick={(e) => {
                e.stopPropagation();
                onNext();
              }}
              className="inline-flex items-center gap-3 rounded-2xl bg-[#F2B705] px-8 py-4 font-display text-base sm:text-lg font-black text-[#0A0A0A] shadow-[0_12px_32px_rgba(242,183,5,0.28)] hover:brightness-95 active:scale-[0.98] transition-[transform,filter]"
            >
              View Wrapped
              <ArrowRightIcon className="h-5 w-5 stroke-[2.5]" aria-hidden />
            </button>
          </motion.div>
        </div>
      );

    case "events": {
      const hasHoursHosted = hasPositiveValue(data.totalHoursHosted);
      const hasSoldOut = hasPositiveValue(data.soldOutEvents);

      return (
        <div className="flex flex-col items-center text-center max-w-2xl mx-auto w-full">
          <motion.p
            {...rise(0)}
            className="font-mono text-xs sm:text-sm font-bold uppercase tracking-[0.2em] text-[#787163]"
          >
            You organised
          </motion.p>

          <motion.div
            {...pop(0.08, 0)}
            className="mt-3 font-display text-[clamp(5.5rem,20vw,11.5rem)] font-black tracking-[-0.05em] leading-[0.88] text-[#E84321]"
          >
            <SlideNumber value={data.eventsCreated} />
          </motion.div>

          <motion.h2
            {...rise(0.16)}
            className="mt-4 font-display text-2xl sm:text-4xl font-black tracking-tight text-[#0A0A0A]"
          >
            {data.eventsCreated === 1 ? `session in ${year}` : `sessions in ${year}`}
          </motion.h2>

          {(hasHoursHosted || hasSoldOut) && (
            <motion.div
              {...rise(0.24)}
              className={`mt-8 grid w-full gap-3.5 text-left ${
                hasHoursHosted && hasSoldOut ? "max-w-lg grid-cols-1 sm:grid-cols-2" : "max-w-xs grid-cols-1"
              }`}
            >
              {hasHoursHosted && (
                <div className="rounded-2xl bg-[#0052E0] p-5 text-white shadow-lg">
                  <p className="font-mono text-xs font-bold uppercase tracking-[0.14em] text-white/75">
                    Total Event Hours
                  </p>
                  <p className="mt-1.5 font-display text-2xl sm:text-3xl font-black tabular-nums">
                    {formatNumber(data.totalHoursHosted ?? 0)} {data.totalHoursHosted === 1 ? "hour" : "hours"}
                  </p>
                </div>
              )}
              {hasSoldOut && (
                <div className="rounded-2xl bg-[#0A0A0A] p-5 text-white shadow-lg">
                  <p className="font-mono text-xs font-bold uppercase tracking-[0.14em] text-[#F2B705]">
                    Sold-Out Sessions
                  </p>
                  <p className="mt-1.5 font-display text-2xl sm:text-3xl font-black tabular-nums">
                    {formatNumber(data.soldOutEvents ?? 0)}
                  </p>
                </div>
              )}
            </motion.div>
          )}
        </div>
      );
    }

    case "crowd": {
      const hasUniquePlayers = hasPositiveValue(data.uniqueAttendees);
      const avgPerSession = hasPositiveValue(data.eventsCreated)
        ? Math.max(1, Math.round(data.ticketsSold / data.eventsCreated))
        : 0;
      const hasAvgTurnout = avgPerSession > 0;

      return (
        <div className="flex flex-col items-center text-center max-w-2xl mx-auto w-full">
          <motion.div
            {...pop(0.06, 0)}
            className="font-display text-[clamp(5rem,20vw,11rem)] font-black tracking-[-0.05em] leading-[0.88] text-[#0A0A0A]"
          >
            <SlideNumber value={data.ticketsSold} />
          </motion.div>

          <motion.h2
            {...rise(0.14)}
            className="mt-3 font-display text-2xl sm:text-4xl font-black tracking-tight text-[#0A0A0A]"
          >
            Tickets booked in {year}
          </motion.h2>

          {(hasUniquePlayers || hasAvgTurnout) && (
            <motion.div
              {...rise(0.24)}
              className={`mt-8 grid w-full gap-3.5 text-left ${
                hasUniquePlayers && hasAvgTurnout ? "max-w-xl grid-cols-1 sm:grid-cols-2" : "max-w-xs grid-cols-1"
              }`}
            >
              {hasUniquePlayers && (
                <div className="flex flex-col justify-between rounded-2xl bg-[#0A0A0A] p-5 text-white shadow-xl">
                  <p className="font-mono text-xs font-bold uppercase tracking-[0.14em] text-[#F2B705]">
                    Unique Players
                  </p>
                  <p className="mt-2 font-display text-3xl sm:text-4xl font-black text-white tabular-nums">
                    <SlideNumber value={data.uniqueAttendees ?? 0} />
                  </p>
                </div>
              )}

              {hasAvgTurnout && (
                <div className="flex flex-col justify-between rounded-2xl bg-white p-5 text-[#0A0A0A] shadow-xl">
                  <p className="font-mono text-xs font-bold uppercase tracking-[0.14em] text-[#525252]">
                    Average Turnout
                  </p>
                  <p className="mt-2 font-display text-3xl sm:text-4xl font-black tabular-nums">
                    {formatNumber(avgPerSession)}{" "}
                    <span className="text-base font-bold text-[#525252]">players / session</span>
                  </p>
                </div>
              )}
            </motion.div>
          )}
        </div>
      );
    }

    case "rhythm": {
      const hasViews = hasPositiveValue(data.totalEventViews);

      return (
        <div className="flex flex-col items-center text-center max-w-2xl mx-auto w-full">
          {hasViews && (
            <>
              <motion.p
                {...rise(0)}
                className="font-mono text-xs sm:text-sm font-bold uppercase tracking-[0.2em] text-white/75"
              >
                Total Event Views
              </motion.p>

              <motion.div
                {...pop(0.08, 0)}
                className="mt-2 font-display text-[clamp(4rem,16vw,8.5rem)] font-black tracking-[-0.05em] leading-[0.9] text-[#F2B705]"
              >
                <SlideNumber value={data.totalEventViews} />
              </motion.div>
            </>
          )}

          {data.busiestMonth && (
            <motion.div
              {...rise(hasViews ? 0.18 : 0.08)}
              className={`${hasViews ? "mt-8" : ""} w-full max-w-xl rounded-2xl border border-white/20 bg-white/10 p-5`}
            >
              <div className="flex items-center justify-between gap-3 text-left">
                <div>
                  <p className="font-mono text-xs font-bold uppercase tracking-[0.14em] text-white/75">Peak Month</p>
                  <p className="mt-1 font-display text-2xl sm:text-3xl font-black text-white">{data.busiestMonth}</p>
                </div>
                {hasPositiveValue(data.busiestMonthEvents) && (
                  <span className="rounded-xl bg-[#F2B705] px-3.5 py-2 font-display text-sm sm:text-base font-black text-[#0A0A0A] tabular-nums">
                    {formatNumber(data.busiestMonthEvents)} {data.busiestMonthEvents === 1 ? "session" : "sessions"}
                  </span>
                )}
              </div>

              <div className="mt-4 grid grid-cols-12 gap-1.5">
                {MONTHS_SHORT.map((month, idx) => {
                  const isBusiest = month.full.toLowerCase() === data.busiestMonth?.toLowerCase();
                  return (
                    <motion.div
                      key={`${month.full}-${idx}`}
                      initial={reduceMotion ? false : { opacity: 0, y: 8 }}
                      animate={{ opacity: 1, y: 0 }}
                      transition={{ delay: 0.22 + idx * 0.025, duration: 0.3, ease: EASE }}
                      className={`flex flex-col items-center justify-center rounded-lg py-2 font-mono text-xs font-bold ${
                        isBusiest ? "bg-[#F2B705] text-[#0A0A0A] ring-2 ring-white" : "bg-white/10 text-white/70"
                      }`}
                    >
                      {month.short}
                    </motion.div>
                  );
                })}
              </div>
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
              {...pop(0, 0)}
              className="mb-4 flex h-20 w-20 items-center justify-center rounded-2xl bg-[#F2B705] shadow-md"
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

          <motion.p {...rise(0.08)} className="font-mono text-xs sm:text-sm font-bold uppercase tracking-[0.2em] text-[#0052E0]">
            #1 Sport
          </motion.p>

          <motion.h2
            {...rise(0.14)}
            className="mt-2 font-display text-[clamp(2.5rem,9vw,4.75rem)] font-black tracking-[-0.04em] leading-none text-[#0A0A0A]"
          >
            {topSport ? formatSportLabel(topSport.sport) : "Social Sport"}
          </motion.h2>

          <motion.div {...rise(0.22)} className="mt-7 w-full space-y-3 text-left">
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
                      {formatNumber(entry.eventCount)} {entry.eventCount === 1 ? "session" : "sessions"}
                    </span>
                  </div>
                  <div className="mt-2.5 h-3 w-full rounded-full bg-[#EBEBEB] overflow-hidden">
                    <motion.div
                      initial={reduceMotion ? false : { width: 0 }}
                      animate={{ width: `${widthPercent}%` }}
                      transition={{ duration: 0.7, delay: 0.26 + idx * 0.08, ease: EASE }}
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
          <motion.h2
            {...rise(0)}
            className="font-display text-2xl sm:text-4xl font-black tracking-[-0.03em] text-white"
          >
            Event of the Year
          </motion.h2>

          <motion.div
            {...pop(0.08, 0)}
            className="mt-5 w-full rounded-3xl bg-[#FFF9EB] p-4 sm:p-5 text-left text-[#0A0A0A] shadow-2xl"
          >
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

            <h3
              className={`${topEvent.eventImage ? "mt-4" : ""} font-display text-xl sm:text-2xl font-black tracking-tight leading-tight text-[#0A0A0A]`}
            >
              {topEvent.name}
            </h3>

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

          <motion.div {...rise(0.2)} className="mt-6">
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

    case "top-events": {
      const topEvents = (data.topEvents || []).slice(0, 5);
      return (
        <div className="flex flex-col items-center text-center max-w-2xl mx-auto w-full">
          <motion.h2
            {...rise(0)}
            className="font-display text-3xl sm:text-4xl font-black tracking-[-0.03em] text-[#0A0A0A]"
          >
            {topEvents.length === 5 ? "Top 5 Events" : `Top ${topEvents.length} Events`}
          </motion.h2>

          <motion.div {...rise(0.1)} className="mt-6 w-full space-y-2.5 text-left">
            {topEvents.map((event, idx) => {
              const isFirst = idx === 0;
              return (
                <Link
                  key={event.eventId}
                  href={`/event/${event.eventId}`}
                  target="_blank"
                  rel="noopener noreferrer"
                  onClick={(e) => e.stopPropagation()}
                  className={`flex items-center gap-3.5 rounded-2xl border px-4 py-3 transition-colors ${
                    isFirst
                      ? "border-[#0A0A0A] bg-[#0A0A0A] text-white shadow-xl hover:bg-black/90"
                      : "border-[#0A0A0A]/12 bg-white text-[#0A0A0A] shadow-sm hover:border-[#0A0A0A]/25"
                  }`}
                >
                  <span
                    className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-xl font-mono text-xs font-black ${
                      isFirst ? "bg-[#F2B705] text-[#0A0A0A]" : "bg-[#0A0A0A]/8 text-[#0A0A0A]"
                    }`}
                  >
                    #{idx + 1}
                  </span>

                  <div className="min-w-0 flex-1">
                    <div className="flex items-center gap-2">
                      <p className="truncate font-display text-sm sm:text-base font-black leading-tight">
                        {event.name}
                      </p>
                      {isFirst && (
                        <span className="hidden sm:inline-block shrink-0 rounded-full bg-[#F2B705]/20 px-2 py-0.5 font-mono text-[10px] font-bold uppercase tracking-[0.12em] text-[#F2B705]">
                          Event of the Year
                        </span>
                      )}
                    </div>
                    <p
                      className={`mt-0.5 font-mono text-[11px] font-semibold tabular-nums ${
                        isFirst ? "text-white/70" : "text-[#787163]"
                      }`}
                    >
                      {formatNumber(event.attendance)} {event.attendance === 1 ? "view" : "views"}
                    </p>
                  </div>

                  <div className="shrink-0 text-right">
                    <p
                      className={`font-display text-base sm:text-lg font-black tabular-nums ${
                        isFirst ? "text-[#F2B705]" : "text-[#0A0A0A]"
                      }`}
                    >
                      {formatCurrency(event.revenue)}
                    </p>
                  </div>
                </Link>
              );
            })}
          </motion.div>
        </div>
      );
    }

    case "mvps": {
      const attendees = (data.topRegularAttendees || []).slice(0, 10);
      const podiumEntries = [
        attendees[1] ? { rank: 2, attendee: attendees[1], height: "h-24 sm:h-28", bg: "bg-[#0052E0] text-white" } : null,
        attendees[0]
          ? { rank: 1, attendee: attendees[0], height: "h-32 sm:h-36", bg: "bg-[#F2B705] text-[#0A0A0A]" }
          : null,
        attendees[2] ? { rank: 3, attendee: attendees[2], height: "h-20 sm:h-24", bg: "bg-[#E84321] text-white" } : null,
      ].filter((item): item is NonNullable<typeof item> => item !== null);
      const nextRegulars = attendees.slice(3, 10);

      return (
        <div className="flex flex-col items-center text-center max-w-2xl mx-auto w-full">
          <motion.h2
            {...rise(0)}
            className="font-display text-3xl sm:text-4xl font-black tracking-[-0.03em] text-white"
          >
            Top Regulars
          </motion.h2>

          <div className="mt-6 flex w-full max-w-xl items-end justify-center gap-2.5 sm:gap-4">
            {podiumEntries.map((slot, i) => (
              <div key={`${slot.rank}-${slot.attendee.name}`} className="flex flex-1 flex-col items-center min-w-0">
                <motion.div {...rise(0.1 + i * 0.06)} className="mb-2 w-full px-1 text-center">
                  <p className="truncate font-display text-sm sm:text-base font-black text-white">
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
                    duration: 0.4,
                    ease: EASE,
                    delay: slot.rank === 1 ? 0.22 : 0.14,
                  }}
                  style={{ transformOrigin: "bottom" }}
                  className={`flex w-full flex-col items-center justify-between rounded-t-2xl px-2 py-2.5 shadow-xl ${slot.height} ${slot.bg}`}
                >
                  <span className="font-mono text-xs font-black uppercase tracking-[0.14em] opacity-85">
                    #{slot.rank}
                  </span>
                  <div className="text-center">
                    <p className="font-display text-xl sm:text-2xl font-black leading-none tabular-nums">
                      {formatNumber(slot.attendee.attendanceCount)}
                    </p>
                    <p className="mt-0.5 font-mono text-[10px] font-bold uppercase tracking-[0.1em] opacity-85">
                      {slot.attendee.attendanceCount === 1 ? "ticket" : "tickets"}
                    </p>
                  </div>
                </motion.div>
              </div>
            ))}
          </div>

          {nextRegulars.length > 0 && (
            <motion.div
              {...rise(0.28)}
              className="mt-4 grid w-full max-w-2xl grid-cols-1 sm:grid-cols-2 gap-2 text-left"
            >
              {nextRegulars.map((attendee, idx) => (
                <div
                  key={`${attendee.name}-${idx}`}
                  className="flex items-center justify-between gap-3 rounded-xl border border-white/15 bg-white/[0.06] px-3.5 py-2"
                >
                  <div className="flex items-center gap-2.5 min-w-0">
                    <span className="shrink-0 font-mono text-xs font-bold text-[#F2B705] tabular-nums">
                      #{idx + 4}
                    </span>
                    <div className="min-w-0">
                      <p className="truncate font-sans text-sm font-bold text-white">{attendee.name}</p>
                      {mode === "private" && attendee.email && (
                        <p className="truncate text-[11px] text-white/55">{attendee.email}</p>
                      )}
                    </div>
                  </div>
                  <span className="shrink-0 font-mono text-xs font-semibold text-white/80 tabular-nums">
                    {formatNumber(attendee.attendanceCount)}{" "}
                    {attendee.attendanceCount === 1 ? "ticket" : "tickets"}
                  </span>
                </div>
              ))}
            </motion.div>
          )}
        </div>
      );
    }

    case "box-office": {
      const salesDollars = Math.round((data.totalSales || 0) / 100);
      const hasTicketsSoldCard = hasPositiveValue(data.ticketsSold);
      const avgTicketCents =
        hasPositiveValue(data.totalSales) && hasPositiveValue(data.ticketsSold)
          ? Math.round(data.totalSales / data.ticketsSold)
          : 0;

      return (
        <div className="flex flex-col items-center text-center max-w-2xl mx-auto w-full">
          <motion.div
            {...pop(0.06, 0)}
            className="font-display text-[clamp(4rem,16vw,9rem)] font-black tracking-[-0.05em] leading-[0.9] text-[#F2B705]"
          >
            <SlideNumber value={salesDollars} prefix="$" />
          </motion.div>

          <motion.p
            {...rise(0.14)}
            className="mt-4 font-display text-xl sm:text-3xl font-black tracking-tight text-white"
          >
            collected with instant payouts
          </motion.p>

          {(hasTicketsSoldCard || avgTicketCents > 0) && (
            <motion.div
              {...rise(0.24)}
              className={`mt-8 grid w-full gap-3.5 text-left ${
                hasTicketsSoldCard && avgTicketCents > 0 ? "max-w-lg grid-cols-1 sm:grid-cols-2" : "max-w-xs grid-cols-1"
              }`}
            >
              {hasTicketsSoldCard && (
                <div className="rounded-2xl bg-white p-5 text-[#0A0A0A] shadow-xl">
                  <p className="font-mono text-xs font-bold uppercase tracking-[0.14em] text-[#525252]">
                    Total Tickets Sold
                  </p>
                  <p className="mt-1.5 font-display text-3xl font-black tabular-nums">
                    {formatNumber(data.ticketsSold)}
                  </p>
                </div>
              )}
              {avgTicketCents > 0 && (
                <div className="rounded-2xl bg-[#0A0A0A] p-5 text-white shadow-xl">
                  <p className="font-mono text-xs font-bold uppercase tracking-[0.14em] text-[#F2B705]">
                    Average Ticket Price
                  </p>
                  <p className="mt-1.5 font-display text-3xl font-black text-white tabular-nums">
                    {formatCurrency(avgTicketCents)}
                  </p>
                </div>
              )}
            </motion.div>
          )}
        </div>
      );
    }

    case "fees-saved": {
      const feesSavedDollars = Math.round(data.feesSavedVsEventbrite / 100);

      return (
        <div className="flex flex-col items-center text-center max-w-2xl mx-auto w-full">
          <motion.p
            {...rise(0)}
            className="font-mono text-xs sm:text-sm font-bold uppercase tracking-[0.2em] text-white/80"
          >
            Fees Saved
          </motion.p>

          <motion.div
            {...pop(0.08, 0)}
            className="mt-4 font-display text-[clamp(4.5rem,17vw,9.5rem)] font-black tracking-[-0.05em] leading-[0.9] text-[#F2B705]"
          >
            <SlideNumber value={feesSavedDollars} prefix="$" />
          </motion.div>

          <motion.h2
            {...rise(0.16)}
            className="mt-4 font-display text-2xl sm:text-4xl font-black tracking-tight text-white"
          >
            saved in platform fees
          </motion.h2>

          <motion.p {...rise(0.24)} className="mt-4 text-sm sm:text-base text-white/80 max-w-md">
            Compared with Eventbrite fees (5.35% + $1.19 per ticket).
          </motion.p>
        </div>
      );
    }

    case "time-saved":
      return (
        <div className="flex flex-col items-center text-center max-w-2xl mx-auto w-full">
          <motion.p
            {...rise(0)}
            className="font-mono text-xs sm:text-sm font-bold uppercase tracking-[0.2em] text-[#0A0A0A]/75"
          >
            Bookkeeping Skipped
          </motion.p>

          <motion.div
            {...pop(0.08, 0)}
            className="mt-4 font-display text-[clamp(3.75rem,14vw,8rem)] font-black tracking-[-0.04em] leading-[0.92] text-[#0A0A0A] tabular-nums"
          >
            {formatMinutesToTime(data.minutesSavedBookkeeping)}
          </motion.div>

          <motion.h2
            {...rise(0.16)}
            className="mt-4 font-display text-2xl sm:text-4xl font-black tracking-tight text-[#0A0A0A]"
          >
            of manual bookkeeping skipped
          </motion.h2>

          <motion.p {...rise(0.24)} className="mt-4 text-sm sm:text-base text-[#0A0A0A]/75 max-w-md">
            Based on 5 minutes of manual payment matching saved per ticket.
          </motion.p>
        </div>
      );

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
          label: "Total Event Hours",
          value: `${formatNumber(data.totalHoursHosted)} ${data.totalHoursHosted === 1 ? "hour" : "hours"}`,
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
                SPORTSHUB WRAPPED
              </span>
              <span className="font-mono text-xs font-bold uppercase tracking-[0.14em] text-white/75">
                {year}
              </span>
            </div>

            <div className="px-5 pt-5 pb-4">
              <p className="font-mono text-[11px] font-bold uppercase tracking-[0.14em] text-[#737373]">
                Season Pass
              </p>
              <h2 className="mt-1 font-display text-2xl sm:text-3xl font-black tracking-tight text-[#0A0A0A] truncate">
                {organiserName}
              </h2>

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
                {formatDate(dateRange.from)} → {formatDate(dateRange.to)}
              </span>
              <span>sportshub.net.au</span>
            </div>
          </motion.div>

          <motion.div
            {...rise(0.2)}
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
        </div>
      );
    }
  }
}
