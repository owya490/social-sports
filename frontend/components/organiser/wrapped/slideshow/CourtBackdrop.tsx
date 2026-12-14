"use client";

import { motion, useReducedMotion } from "framer-motion";
import { SLIDE_THEME_PALETTES, WrappedSlideId, WrappedSlideTheme } from "./wrappedSlides";

interface CourtBackdropProps {
  slideId: WrappedSlideId;
  theme: WrappedSlideTheme;
}

type CourtType = "basketball" | "tennis" | "volleyball";

const SLIDE_COURT_TYPE: Record<WrappedSlideId, CourtType> = {
  intro: "basketball",
  events: "volleyball",
  crowd: "basketball",
  rhythm: "tennis",
  sports: "volleyball",
  "biggest-hit": "basketball",
  "top-events": "tennis",
  mvps: "volleyball",
  "box-office": "tennis",
  "fees-saved": "basketball",
  "time-saved": "tennis",
  summary: "volleyball",
};

const DRAW_EASE = [0.16, 1, 0.3, 1] as const;

function getDrawProps(reduceMotion: boolean, delay = 0) {
  if (reduceMotion) {
    return {};
  }
  return {
    initial: { pathLength: 0, opacity: 0 },
    animate: { pathLength: 1, opacity: 1 },
    transition: { duration: 0.95, delay, ease: DRAW_EASE },
  };
}

// Framer Motion animates pathLength with stroke-dasharray, so dashed court lines animate opacity only.
function getFadeProps(reduceMotion: boolean, delay = 0) {
  if (reduceMotion) {
    return {};
  }
  return {
    initial: { opacity: 0 },
    animate: { opacity: 1 },
    transition: { duration: 0.65, delay, ease: DRAW_EASE },
  };
}

interface CourtLinesProps {
  stroke: string;
  reduceMotion: boolean;
}

// Uses FIBA 28m x 15m proportions at 36px per meter, centered at (600, 400).
function BasketballCourtLines({ stroke, reduceMotion }: CourtLinesProps) {
  return (
    <>
      <motion.rect
        x="96"
        y="130"
        width="1008"
        height="540"
        stroke={stroke}
        strokeWidth="2.5"
        strokeLinejoin="miter"
        {...getDrawProps(reduceMotion, 0)}
      />
      <motion.line
        x1="600"
        y1="130"
        x2="600"
        y2="670"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.08)}
      />
      <motion.circle
        cx="600"
        cy="400"
        r="65"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.14)}
      />
      <motion.circle
        cx="600"
        cy="400"
        r="20"
        stroke={stroke}
        strokeWidth="1.75"
        {...getDrawProps(reduceMotion, 0.2)}
      />

      <motion.path
        d="M 96 312 H 305 V 488 H 96"
        stroke={stroke}
        strokeWidth="2"
        strokeLinejoin="miter"
        {...getDrawProps(reduceMotion, 0.12)}
      />
      <motion.path
        d="M 1104 312 H 895 V 488 H 1104"
        stroke={stroke}
        strokeWidth="2"
        strokeLinejoin="miter"
        {...getDrawProps(reduceMotion, 0.12)}
      />

      <motion.path
        d="M 305 335 A 65 65 0 0 1 305 465"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.2)}
      />
      <motion.path
        d="M 305 335 A 65 65 0 0 0 305 465"
        stroke={stroke}
        strokeWidth="2"
        strokeDasharray="8 8"
        {...getFadeProps(reduceMotion, 0.26)}
      />
      <motion.path
        d="M 895 335 A 65 65 0 0 0 895 465"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.2)}
      />
      <motion.path
        d="M 895 335 A 65 65 0 0 1 895 465"
        stroke={stroke}
        strokeWidth="2"
        strokeDasharray="8 8"
        {...getFadeProps(reduceMotion, 0.26)}
      />

      <motion.path
        d="M 96 162.4 H 203.6 A 243 243 0 0 1 203.6 637.6 H 96"
        stroke={stroke}
        strokeWidth="2"
        strokeLinejoin="round"
        {...getDrawProps(reduceMotion, 0.16)}
      />
      <motion.path
        d="M 1104 162.4 H 996.4 A 243 243 0 0 0 996.4 637.6 H 1104"
        stroke={stroke}
        strokeWidth="2"
        strokeLinejoin="round"
        {...getDrawProps(reduceMotion, 0.16)}
      />

      <motion.path
        d="M 139 355 H 152.7 A 45 45 0 0 1 152.7 445 H 139"
        stroke={stroke}
        strokeWidth="1.75"
        {...getDrawProps(reduceMotion, 0.24)}
      />
      <motion.path
        d="M 1061 355 H 1047.3 A 45 45 0 0 0 1047.3 445 H 1061"
        stroke={stroke}
        strokeWidth="1.75"
        {...getDrawProps(reduceMotion, 0.24)}
      />

      <motion.line
        x1="139"
        y1="368"
        x2="139"
        y2="432"
        stroke={stroke}
        strokeWidth="2.5"
        {...getDrawProps(reduceMotion, 0.26)}
      />
      <motion.line
        x1="139"
        y1="400"
        x2="144.2"
        y2="400"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.28)}
      />
      <motion.circle
        cx="152.7"
        cy="400"
        r="8.5"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.3)}
      />

      <motion.line
        x1="1061"
        y1="368"
        x2="1061"
        y2="432"
        stroke={stroke}
        strokeWidth="2.5"
        {...getDrawProps(reduceMotion, 0.26)}
      />
      <motion.line
        x1="1061"
        y1="400"
        x2="1055.8"
        y2="400"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.28)}
      />
      <motion.circle
        cx="1047.3"
        cy="400"
        r="8.5"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.3)}
      />
    </>
  );
}

// Uses ITF 23.77m x 10.97m proportions scaled to 1000x460, centered at (600, 400).
function TennisCourtLines({ stroke, reduceMotion }: CourtLinesProps) {
  return (
    <>
      <motion.rect
        x="100"
        y="170"
        width="1000"
        height="460"
        stroke={stroke}
        strokeWidth="2.5"
        strokeLinejoin="miter"
        {...getDrawProps(reduceMotion, 0)}
      />

      <motion.line
        x1="100"
        y1="228"
        x2="1100"
        y2="228"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.08)}
      />
      <motion.line
        x1="100"
        y1="572"
        x2="1100"
        y2="572"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.08)}
      />

      <motion.line
        x1="331"
        y1="228"
        x2="331"
        y2="572"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.14)}
      />
      <motion.line
        x1="869"
        y1="228"
        x2="869"
        y2="572"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.14)}
      />

      <motion.line
        x1="331"
        y1="400"
        x2="869"
        y2="400"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.18)}
      />

      <motion.line
        x1="100"
        y1="400"
        x2="116"
        y2="400"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.22)}
      />
      <motion.line
        x1="1100"
        y1="400"
        x2="1084"
        y2="400"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.22)}
      />

      <motion.line
        x1="600"
        y1="136.5"
        x2="600"
        y2="663.5"
        stroke={stroke}
        strokeWidth="2.75"
        {...getDrawProps(reduceMotion, 0.12)}
      />
      <motion.circle
        cx="600"
        cy="132"
        r="4.5"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.24)}
      />
      <motion.circle
        cx="600"
        cy="668"
        r="4.5"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.24)}
      />
    </>
  );
}

// Uses FIVB 18m x 9m proportions at 54px per meter, centered at (600, 400).
function VolleyballCourtLines({ stroke, reduceMotion }: CourtLinesProps) {
  return (
    <>
      <motion.rect
        x="114"
        y="157"
        width="972"
        height="486"
        stroke={stroke}
        strokeWidth="2.5"
        strokeLinejoin="miter"
        {...getDrawProps(reduceMotion, 0)}
      />

      <motion.line
        x1="600"
        y1="112.5"
        x2="600"
        y2="687.5"
        stroke={stroke}
        strokeWidth="2.75"
        {...getDrawProps(reduceMotion, 0.1)}
      />
      <motion.circle
        cx="600"
        cy="108"
        r="4.5"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.22)}
      />
      <motion.circle
        cx="600"
        cy="692"
        r="4.5"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.22)}
      />

      <motion.line
        x1="438"
        y1="157"
        x2="438"
        y2="643"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.14)}
      />
      <motion.line
        x1="762"
        y1="157"
        x2="762"
        y2="643"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.14)}
      />

      <motion.line
        x1="438"
        y1="70"
        x2="438"
        y2="157"
        stroke={stroke}
        strokeWidth="2"
        strokeDasharray="8 11"
        {...getFadeProps(reduceMotion, 0.24)}
      />
      <motion.line
        x1="438"
        y1="730"
        x2="438"
        y2="643"
        stroke={stroke}
        strokeWidth="2"
        strokeDasharray="8 11"
        {...getFadeProps(reduceMotion, 0.24)}
      />
      <motion.line
        x1="762"
        y1="70"
        x2="762"
        y2="157"
        stroke={stroke}
        strokeWidth="2"
        strokeDasharray="8 11"
        {...getFadeProps(reduceMotion, 0.24)}
      />
      <motion.line
        x1="762"
        y1="730"
        x2="762"
        y2="643"
        stroke={stroke}
        strokeWidth="2"
        strokeDasharray="8 11"
        {...getFadeProps(reduceMotion, 0.24)}
      />

      <motion.line
        x1="86"
        y1="157"
        x2="103"
        y2="157"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.24)}
      />
      <motion.line
        x1="86"
        y1="643"
        x2="103"
        y2="643"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.24)}
      />
      <motion.line
        x1="1097"
        y1="157"
        x2="1114"
        y2="157"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.24)}
      />
      <motion.line
        x1="1097"
        y1="643"
        x2="1114"
        y2="643"
        stroke={stroke}
        strokeWidth="2"
        {...getDrawProps(reduceMotion, 0.24)}
      />
    </>
  );
}

export function CourtBackdrop({ slideId, theme }: CourtBackdropProps) {
  const shouldReduceMotion = Boolean(useReducedMotion());
  const palette = SLIDE_THEME_PALETTES[theme];
  const stroke = palette.lineStroke;
  const courtType = SLIDE_COURT_TYPE[slideId] ?? "basketball";

  return (
    <div className="pointer-events-none absolute inset-0 overflow-hidden select-none" aria-hidden="true">
      <div
        className="absolute -top-32 -right-24 h-[520px] w-[520px] rounded-full blur-3xl opacity-75"
        style={{ background: `radial-gradient(circle, ${palette.accentGlow} 0%, transparent 70%)` }}
      />
      <div
        className="absolute -bottom-36 -left-24 h-[460px] w-[460px] rounded-full blur-3xl opacity-55"
        style={{ background: `radial-gradient(circle, ${palette.accentGlow} 0%, transparent 72%)` }}
      />

      <svg
        key={slideId}
        className="h-full w-full"
        viewBox="0 0 1200 800"
        preserveAspectRatio="xMidYMid meet"
        fill="none"
      >
        {courtType === "basketball" ? (
          <BasketballCourtLines stroke={stroke} reduceMotion={shouldReduceMotion} />
        ) : courtType === "tennis" ? (
          <TennisCourtLines stroke={stroke} reduceMotion={shouldReduceMotion} />
        ) : (
          <VolleyballCourtLines stroke={stroke} reduceMotion={shouldReduceMotion} />
        )}
      </svg>
    </div>
  );
}
