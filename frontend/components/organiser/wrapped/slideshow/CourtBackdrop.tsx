"use client";

import { motion, useReducedMotion } from "framer-motion";
import { SLIDE_THEME_PALETTES, WrappedSlideId, WrappedSlideTheme } from "./wrappedSlides";

interface CourtBackdropProps {
  slideId: WrappedSlideId;
  theme: WrappedSlideTheme;
}

const DRAW_EASE = [0.16, 1, 0.3, 1] as const;

/**
 * Kinetic court-line backdrop that draws stadium geometry on entry
 * paired with warm match-day spotlight washes.
 */
export function CourtBackdrop({ slideId, theme }: CourtBackdropProps) {
  const reduceMotion = useReducedMotion();
  const palette = SLIDE_THEME_PALETTES[theme];
  const stroke = palette.lineStroke;

  const draw = (delay = 0) =>
    reduceMotion
      ? {}
      : {
          initial: { pathLength: 0, opacity: 0 },
          animate: { pathLength: 1, opacity: 1 },
          transition: { duration: 1.05, delay, ease: DRAW_EASE },
        };

  return (
    <div className="pointer-events-none absolute inset-0 overflow-hidden select-none" aria-hidden="true">
      {/* Warm stadium spotlight wash */}
      <div
        className="absolute -top-32 -right-24 h-[520px] w-[520px] rounded-full blur-3xl opacity-80"
        style={{ background: `radial-gradient(circle, ${palette.accentGlow} 0%, transparent 70%)` }}
      />
      <div
        className="absolute -bottom-36 -left-24 h-[460px] w-[460px] rounded-full blur-3xl opacity-60"
        style={{ background: `radial-gradient(circle, ${palette.accentGlow} 0%, transparent 72%)` }}
      />

      {slideId === "intro" || slideId === "summary" ? (
        <svg className="h-full w-full" viewBox="0 0 1200 900" preserveAspectRatio="xMidYMid slice" fill="none">
          <motion.rect x="54" y="54" width="1092" height="792" rx="34" stroke={stroke} strokeWidth="2.5" {...draw(0)} />
          <motion.line x1="0" y1="450" x2="1200" y2="450" stroke={stroke} strokeWidth="2" {...draw(0.1)} />
          <motion.circle cx="600" cy="450" r="330" stroke={stroke} strokeWidth="2.5" {...draw(0.15)} />
          <motion.circle cx="600" cy="450" r="115" stroke={stroke} strokeWidth="2" {...draw(0.25)} />
          {/* Bold coloured corner court stripes */}
          <rect x="0" y="0" width="1200" height="8" fill="#F2B705" opacity="0.9" />
          <rect x="0" y="8" width="420" height="5" fill="#0052E0" opacity="0.9" />
          <rect x="420" y="8" width="380" height="5" fill="#E84321" opacity="0.9" />
          <rect x="800" y="8" width="400" height="5" fill="#009952" opacity="0.9" />
        </svg>
      ) : slideId === "persona" ? (
        <svg className="h-full w-full" viewBox="0 0 1200 900" preserveAspectRatio="xMidYMid slice" fill="none">
          <motion.circle cx="600" cy="450" r="380" stroke={stroke} strokeWidth="3" strokeDasharray="16 14" {...draw(0)} />
          <motion.circle cx="600" cy="450" r="260" stroke={stroke} strokeWidth="2" {...draw(0.12)} />
          <motion.line x1="600" y1="0" x2="600" y2="900" stroke={stroke} strokeWidth="2" {...draw(0.18)} />
          <motion.line x1="0" y1="450" x2="1200" y2="450" stroke={stroke} strokeWidth="2" {...draw(0.22)} />
        </svg>
      ) : slideId === "rhythm" || slideId === "biggest-hit" || slideId === "box-office" ? (
        <svg className="h-full w-full" viewBox="0 0 1200 900" preserveAspectRatio="xMidYMid slice" fill="none">
          {/* Tennis / basketball court key + three-point arcs */}
          <motion.rect x="64" y="64" width="1072" height="772" rx="24" stroke={stroke} strokeWidth="2.5" {...draw(0)} />
          <motion.path d="M64 230 H320 V670 H64" stroke={stroke} strokeWidth="2.5" {...draw(0.12)} />
          <motion.path d="M1136 230 H880 V670 H1136" stroke={stroke} strokeWidth="2.5" {...draw(0.16)} />
          <motion.circle cx="320" cy="450" r="140" stroke={stroke} strokeWidth="2" {...draw(0.22)} />
          <motion.circle cx="880" cy="450" r="140" stroke={stroke} strokeWidth="2" {...draw(0.26)} />
        </svg>
      ) : (
        <svg className="h-full w-full" viewBox="0 0 1200 900" preserveAspectRatio="xMidYMid slice" fill="none">
          <motion.path d="M-60 170 A420 420 0 0 1 360 590 L-60 590 Z" stroke={stroke} strokeWidth="2.5" {...draw(0)} />
          <motion.path d="M1260 730 A420 420 0 0 1 840 310 L1260 310 Z" stroke={stroke} strokeWidth="2.5" {...draw(0.1)} />
          <motion.line x1="600" y1="0" x2="600" y2="900" stroke={stroke} strokeWidth="2" strokeDasharray="10 12" {...draw(0.18)} />
          <motion.circle cx="600" cy="450" r="145" stroke={stroke} strokeWidth="2.5" {...draw(0.24)} />
        </svg>
      )}
    </div>
  );
}
