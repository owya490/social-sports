"use client";

import type { SportshubWrapped } from "@/interfaces/WrappedTypes";
import { getUrlWithCurrentHostname } from "@/services/src/urlUtils";
import { formatDate, formatNumber } from "@/services/src/wrapped/wrappedUtils";
import Link from "next/link";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { buildChapters, type Chapter, type Mode } from "./chapters";
import { drawCourt } from "./drawCourt";
import player from "./spiker.webp";
import supporter from "./supporter.webp";
import tournament from "./tournament.webp";
import styles from "./court.module.css";

interface Props {
  data: SportshubWrapped;
  mode: Mode;
  username?: string;
  year: number;
}

function Panel({ chapter }: { chapter: Chapter }) {
  const { title, value, label, detail, ranking, rate, facts } = chapter;
  return (
    <>
      <h2>{title}</h2>
      {value && (
        <div
          className={styles.value}
          style={{ fontSize: value.length > 5 ? `min(${150 / value.length}cqw, 16dvh)` : undefined }}
        >
          {value}
        </div>
      )}
      {label && <h3>{label}</h3>}
      {detail && <p>{detail}</p>}
      {ranking && (
        <ol>
          {ranking.map(({ name, count }, i) => (
            <li key={i}>
              <span>{name}</span>
              <b>{formatNumber(count)}</b>
              <i style={{ width: (count / Math.max(...ranking.map((row) => row.count))) * 100 + "%" }} />
            </li>
          ))}
        </ol>
      )}
      {rate !== undefined && (
        <div className={styles.rate}>
          <div aria-hidden style={{ background: `conic-gradient(#e8ff38 ${rate}%, #ffffff40 0)` }} />
          <span>
            <b>{rate}%</b> booked at least two different sessions.
          </span>
        </div>
      )}
      {!!facts?.length && (
        <dl>
          {facts.map(([key, amount]) => (
            <div key={key}>
              <dt>{key}</dt>
              <dd>{amount}</dd>
            </div>
          ))}
        </dl>
      )}
    </>
  );
}

export function WrappedCourt({ data, year, mode, username }: Props) {
  const chapters = useMemo(() => buildChapters(data, mode), [data, mode]);
  const last = chapters.length - 1;
  const [index, setIndex] = useState(0);
  const [share, setShare] = useState("");
  const root = useRef<HTMLDivElement>(null);
  const canvas = useRef<HTMLCanvasElement>(null);
  const panel = useRef<HTMLElement>(null);
  const current = chapters[Math.min(index, last)];
  const eventImage = chapters.find((ch) => ch.scene === "event")?.image;
  const jump = useCallback(
    (i: number) => {
      const story = root.current;
      if (!story || i < 0 || i > last) return;
      const height = story.offsetHeight - (canvas.current?.clientHeight ?? innerHeight);
      window.scrollTo({
        top: window.scrollY + story.getBoundingClientRect().top + (height * i) / last,
        behavior: window.matchMedia("(prefers-reduced-motion: reduce)").matches ? "instant" : "smooth",
      });
    },
    [last]
  );

  useEffect(() => {
    const story = root.current,
      el = canvas.current;
    if (!story || !el) return;
    const ctx = el.getContext("2d");
    const reduced = window.matchMedia("(prefers-reduced-motion: reduce)");
    let frame = 0;
    const schedule = () => {
      if (!frame) frame = requestAnimationFrame(render);
    };
    const load = (src: string) => {
      const image = new Image();
      image.onload = schedule;
      image.src = src;
      return image;
    };
    const fallback = load(tournament.src);
    const event = eventImage ? load(eventImage) : fallback;
    const art = { player: load(player.src), supporter: load(supporter.src), event: fallback };
    const render = () => {
      frame = 0;
      const w = el.clientWidth,
        h = el.clientHeight;
      const offset = -story.getBoundingClientRect().top;
      const position = last * Math.max(0, Math.min(1, offset / Math.max(1, story.offsetHeight - h)));
      const nearest = Math.round(position);
      setIndex(nearest);
      const progress = reduced.matches ? nearest : position;
      const first = Math.min(last - 1, Math.floor(progress));
      const delta = nearest - progress;
      if (panel.current) {
        const horizontal = ["tickets", "regulars", "hours", "event"].includes(chapters[nearest].scene);
        panel.current.style.opacity = String(Math.max(0.5, Math.min(1, (0.5 - Math.abs(delta)) * 4)));
        panel.current.style.translate = horizontal ? `${delta * 30}vw 0` : `0 ${delta * 22}dvh`;
      }
      if (!ctx || !w || !h) return;
      const d = Math.min(2, window.devicePixelRatio);
      if (el.width !== Math.round(w * d) || el.height !== Math.round(h * d)) {
        el.width = Math.round(w * d);
        el.height = Math.round(h * d);
      }
      ctx.setTransform(d, 0, 0, d, 0, 0);
      art.event = event.complete && event.naturalWidth ? event : fallback;
      drawCourt(ctx, w, h, art, year, chapters[first].scene, chapters[first + 1].scene, progress - first);
    };
    const observer = new ResizeObserver(schedule);
    observer.observe(story);
    observer.observe(el);
    window.addEventListener("scroll", schedule, { passive: true });
    reduced.addEventListener("change", schedule);
    schedule();
    return () => {
      observer.disconnect();
      cancelAnimationFrame(frame);
      window.removeEventListener("scroll", schedule);
      reduced.removeEventListener("change", schedule);
      for (const img of [art.player, art.supporter, event, fallback]) img.onload = null;
    };
  }, [chapters, last, year, eventImage]);

  useEffect(() => {
    const navigate = (e: KeyboardEvent) => {
      if (e.altKey || e.ctrlKey || e.metaKey || e.target instanceof HTMLInputElement) return;
      if (e.key === "ArrowRight") jump(index + 1);
      if (e.key === "ArrowLeft") jump(index - 1);
    };
    window.addEventListener("keydown", navigate);
    return () => window.removeEventListener("keydown", navigate);
  }, [index, jump]);

  async function copy() {
    const url = getUrlWithCurrentHostname(
      `/user/${encodeURIComponent(username || "")}/wrapped/${year}?wrappedId=${encodeURIComponent(data.wrappedId)}`
    );
    try {
      await navigator.clipboard.writeText(url);
      setShare("Copied");
    } catch {
      setShare(url);
    }
  }
  const profile = username ? "/user/" + username : "/";
  return (
    <div className={styles.story} ref={root} style={{ height: chapters.length * 100 + "dvh" }}>
      <div className={styles.stage} data-scene={current.scene}>
        <canvas ref={canvas} aria-hidden />
        <header>
          <Link
            href={mode === "private" ? "/organiser/v2/dashboard" : profile}
            aria-label={mode === "private" ? "Back to dashboard" : "View organiser"}
          >
            <strong>SPORTSHUB</strong>
          </Link>
          <nav aria-label="Wrapped chapters">
            {chapters.map(({ title, scene }, i) => (
              <button
                key={scene}
                title={title}
                aria-label={title}
                aria-current={i === index ? "step" : undefined}
                className={i < index ? styles.done : undefined}
                onClick={() => jump(i)}
              >
                <i />
              </button>
            ))}
          </nav>
          <span>Wrapped / ’{String(year).slice(-2)}</span>
        </header>
        <h1 className="sr-only">
          {data.organiserName} Wrapped {year}
        </h1>
        <section ref={panel} className={styles.info} data-scene={current.scene} aria-live="polite">
          {index > 0 && <Panel chapter={current} />}
          {index === last && (
            <div className={styles.actions}>
              {mode === "private" && username && data.wrappedId && (
                <button onClick={copy}>{share === "Copied" ? "Link copied" : "Copy public link"}</button>
              )}
              <Link href={mode === "private" ? "/organiser/v2/dashboard" : profile}>
                {mode === "private" ? "Dashboard" : "View events"}
              </Link>
              {share && share !== "Copied" && (
                <input readOnly value={share} aria-label="Public link" onFocus={(e) => e.target.select()} />
              )}
              {data.dateRange && (
                <small>
                  {formatDate(data.dateRange.from)} – {formatDate(data.dateRange.to)}
                </small>
              )}
            </div>
          )}
        </section>
        <footer>
          <button className={styles.next} onClick={() => jump(index === last ? 0 : index + 1)}>
            <b aria-hidden>{index === last ? "↺" : "↓"}</b>
            {index === last ? "Replay" : index ? "Next" : "Scroll to play"}
          </button>
          <span>{index ? `0${index} / 0${last}` : data.organiserName}</span>
        </footer>
      </div>
    </div>
  );
}
