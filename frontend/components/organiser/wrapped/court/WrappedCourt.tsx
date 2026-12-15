"use client";

import type { SportshubWrapped } from "@/interfaces/WrappedTypes";
import { getUrlWithCurrentHostname } from "@/services/src/urlUtils";
import { formatCurrency, formatDate, formatNumber } from "@/services/src/wrapped/wrappedUtils";
import ImageLogo from "next/image";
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

function EventRanking({ events }: { events: NonNullable<Chapter["events"]> }) {
  const maxSales = Math.max(1, ...events.map((event) => event.sales ?? 0));
  const maxViews = Math.max(1, ...events.map((event) => event.views));
  return (
    <div className={styles.events}>
      {events.map(({ name, views, sales }, i) => (
        <article key={i}>
          <h3>
            <span>0{i + 1}</span>
            {name}
          </h3>
          {sales !== undefined && (
            <div>
              Net sales
              <i style={{ width: (sales / maxSales) * 100 + "%" }} />
              <b>{formatCurrency(sales)}</b>
            </div>
          )}
          <div>
            Page views
            <i style={{ width: (views / maxViews) * 100 + "%" }} />
            <b>{formatNumber(views)}</b>
          </div>
        </article>
      ))}
    </div>
  );
}

function Panel({ chapter }: { chapter: Chapter }) {
  const { title, value, label, detail, ranking, rate, facts } = chapter;
  return (
    <>
      <h2>{title}</h2>
      {chapter.events && <EventRanking events={chapter.events} />}
      {value && (
        <div
          className={styles.value}
          style={{ fontSize: value.length >= 5 ? `min(${145 / value.length}cqw, 14dvh)` : undefined }}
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
  const starts = useRef<number[]>([]);
  const current = chapters[Math.min(index, last)];
  const eventImage = chapters.find((ch) => ch.scene === "event")?.image;
  const jump = useCallback(
    (i: number) => {
      const story = root.current;
      if (!story || i < 0 || i > last) return;
      if (starts.current[i] === undefined) return;
      window.scrollTo({
        top: window.scrollY + story.getBoundingClientRect().top + starts.current[i],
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
    const panels = Array.from(story.querySelectorAll<HTMLElement>("section"));
    const track = el.parentElement;
    let distance = 0;
    let frame = 0;
    let snapTimer = 0;
    let displayed: number | undefined;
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
    // Each list consumes its overflow in page pixels before the next court movement.
    const measure = () => {
      const h = el.clientHeight;
      distance = 0;
      starts.current = panels.map((panel, i) => {
        const start = distance;
        if (panel.hasAttribute("data-list")) distance += panel.scrollHeight - panel.clientHeight;
        if (i < last) distance += h;
        return start;
      });
      displayed = undefined;
      story.style.height = distance + h + "px";
      schedule();
    };
    const snap = () => {
      const offset = -story.getBoundingClientRect().top;
      if (offset < 0 || offset > distance || reduced.matches) return;
      for (const start of starts.current.slice(1)) {
        const fraction = 1 - (start - offset) / el.clientHeight;
        if (fraction <= 0 || fraction >= 1) continue;
        // Leave small wheel steps alone so they can accumulate. Never stop mid-fade.
        if (fraction < 0.22 || fraction > 0.78) return;
        window.scrollBy({ top: (Math.round(fraction) - fraction) * el.clientHeight, behavior: "smooth" });
        return;
      }
    };
    const onScroll = () => {
      schedule();
      clearTimeout(snapTimer);
      snapTimer = window.setTimeout(snap, 160);
    };
    const render = () => {
      frame = 0;
      const w = el.clientWidth,
        h = el.clientHeight;
      if (!w || !h) return;
      const offset = Math.max(0, Math.min(distance, -story.getBoundingClientRect().top));
      track?.style.setProperty("--progress", (offset / Math.max(1, distance)) * 100 + "%");
      if (displayed === undefined || reduced.matches || Math.abs(offset - displayed) < 0.5) displayed = offset;
      else {
        displayed += (offset - displayed) * 0.22;
        schedule();
      }
      let position = 0;
      for (const [i, start] of starts.current.entries()) {
        const end = i === last ? distance : starts.current[i + 1] - h;
        if (end > start) panels[i].scrollTop = Math.max(0, Math.min(end - start, displayed - start));
        if (displayed >= start) position = i + Math.max(0, (displayed - end) / h);
      }
      const nearest = Math.round(position);
      setIndex(nearest);
      const delta = position - nearest;
      const progress = reduced.matches
        ? nearest
        : nearest + Math.sign(delta) * Math.max(0, (Math.abs(delta) - 0.12) / 0.76);
      const first = Math.min(last - 1, Math.floor(progress));
      panels.forEach((panel, i) => {
        const delta = i - progress;
        const fade = Math.max(0, Math.min(1, (0.5 - Math.abs(delta)) / 0.34));
        panel.style.opacity = String(fade * fade * (3 - 2 * fade));
        panel.style.translate = `0 ${delta * 5}dvh`;
      });
      if (!ctx) return;
      const d = Math.min(2, window.devicePixelRatio);
      if (el.width !== Math.round(w * d) || el.height !== Math.round(h * d)) {
        el.width = Math.round(w * d);
        el.height = Math.round(h * d);
      }
      ctx.setTransform(d, 0, 0, d, 0, 0);
      art.event = event.complete && event.naturalWidth ? event : fallback;
      drawCourt(ctx, w, h, art, year, chapters[first].scene, chapters[first + 1].scene, progress - first);
    };
    const observer = new ResizeObserver(measure);
    for (const panel of panels) {
      observer.observe(panel);
      for (const child of panel.children) observer.observe(child);
    }
    observer.observe(el);
    window.addEventListener("scroll", onScroll, { passive: true });
    reduced.addEventListener("change", schedule);
    measure();
    return () => {
      clearTimeout(snapTimer);
      observer.disconnect();
      cancelAnimationFrame(frame);
      window.removeEventListener("scroll", onScroll);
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
    if (!data.wrappedId) return;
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
            <strong>
              <ImageLogo unoptimized src="/images/company-logos/sportshub-white.png" width={24} height={24} alt="" />
              SPORTSHUB
            </strong>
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
        <span className="sr-only" aria-live="polite">
          {current.title}
        </span>
        {chapters.map((chapter, i) => (
          <section
            key={chapter.scene}
            className={styles.info}
            data-scene={chapter.scene}
            data-list={chapter.scene === "regulars" || chapter.scene === "events" ? "" : undefined}
            aria-hidden={i !== index}
            aria-label={chapter.title}
          >
            {i > 0 && <Panel chapter={chapter} />}
            {i === last && (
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
        ))}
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
