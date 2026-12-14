"use client";

import { useId, useRef, useState, useSyncExternalStore, type KeyboardEvent } from "react";
import styles from "./SportsCommunities.module.css";

const tools = [
  {
    icon: "calendar",
    title: "Schedule games",
    tab: "Games",
    description: "Set the time, venue and player limit once for a weekly game.",
  },
  {
    icon: "people",
    title: "Manage bookings",
    tab: "Players",
    description: "Check who has booked and how many spots you have left.",
  },
  {
    icon: "payment",
    title: "Collect payments",
    tab: "Payments",
    description: "Players pay when they book. Track the total for each game.",
  },
] as const;

// The preview uses sample data only.
const game = {
  name: "Thursday night futsal",
  date: "Thu 17 Dec",
  time: "7:00 – 8:00 pm",
  venue: "Perry Park, Alexandria",
  booked: 12,
  capacity: 16,
  price: 15,
  players: ["Jess Martin", "Kai Lee", "Alex Patel"],
};

const paths = {
  arrow: "M4 12h16m-6-6 6 6-6 6",
  calendar:
    "M5 5h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2Zm-2 5h18M8 3v4m8-4v4 M7.8 14h.2m3.9 0h.2m3.9 0h.2m-8.4 3.5h.2m3.9 0h.2",
  people:
    "M15 20v-1.5a4.3 4.3 0 0 0-4.3-4.3H6.3A4.3 4.3 0 0 0 2 18.5V20m10-12.6a3.5 3.5 0 1 1-7 0 3.5 3.5 0 0 1 7 0ZM16 4.1a3.5 3.5 0 0 1 0 6.7m2 3.6a4.2 4.2 0 0 1 3.5 4.1V20",
  payment:
    "M4 5h16a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2Zm-2 5h20M6 15.3h3.5",
  pin: "M19.5 10.1c0 5.4-7.5 11.4-7.5 11.4s-7.5-6-7.5-11.4a7.5 7.5 0 1 1 15 0ZM15 10a3 3 0 1 1-6 0 3 3 0 0 1 6 0Z",
  repeat:
    "m16 2 3.5 3.5L16 9M4 11v-1a4.5 4.5 0 0 1 4.5-4.5h11M8 22l-3.5-3.5L8 15m12-2v1a4.5 4.5 0 0 1-4.5 4.5h-11",
  check: "m5 12 4.5 4.5 9.7-10",
};

function Icon({ name }: { name: keyof typeof paths }) {
  return (
    <svg aria-hidden="true" viewBox="0 0 24 24" className={styles.icon}>
      <path d={paths[name]} />
    </svg>
  );
}

const mobileQuery = "(max-width: 767px)";

function watchWidth(update: () => void) {
  const media = window.matchMedia(mobileQuery);
  media.addEventListener("change", update);
  return () => media.removeEventListener("change", update);
}

function GamePreview({ next }: { next: () => void }) {
  return (
    <>
      <div className={styles.topline}>
        <span className={styles.brand}>
          <span className={styles.mark} aria-hidden="true" />
          SPORTSHUB
        </span>
        <span className={styles.frequency}>
          <Icon name="repeat" /> Weekly
        </span>
      </div>
      <div className={styles.eventMain}>
        <h3>{game.name}</h3>
        <p className={styles.key}>
          <Icon name="calendar" />
          <span className={styles.time}>{game.date}</span>
          {game.time}
        </p>
        <p className={styles.key}>
          <Icon name="pin" />
          {game.venue}
        </p>
      </div>
      <div className={styles.occupancy}>
        <div className={styles.barLabel}>
          <span>
            <strong>
              {game.booked} of {game.capacity}
            </strong>{" "}
            spots booked
          </span>
          <button type="button" className={styles.view} onClick={next}>
            View players <Icon name="arrow" />
          </button>
        </div>
        <div className={styles.meter} aria-hidden="true">
          {Array.from({ length: game.capacity }, (_, i) => (
            <i key={i} className={i >= game.booked ? styles.empty : undefined} />
          ))}
        </div>
      </div>
    </>
  );
}

function PlayerPreview({ next }: { next: () => void }) {
  return (
    <>
      <div className={styles.topline}>
        <h3>Player list</h3>
        <span className={styles.badge}>
          {game.booked} of {game.capacity} booked
        </span>
      </div>
      <div>
        {game.players.map((name) => (
          <div key={name} className={styles.dataRow}>
            <span className={styles.avatar} aria-hidden="true">
              {name
                .split(" ")
                .map((part) => part[0])
                .join("")}
            </span>
            {name}
            <span>
              <Icon name="check" /> Paid
            </span>
          </div>
        ))}
      </div>
      <div className={styles.sampleFooter}>
        <span>+ {game.booked - game.players.length} more players</span>
        <button type="button" className={styles.view} onClick={next}>
          View payments <Icon name="arrow" />
        </button>
      </div>
    </>
  );
}

function PaymentPreview({ next }: { next: () => void }) {
  return (
    <>
      <div className={styles.topline}>
        <h3>Payments</h3>
        <span className={styles.badge}>{game.booked} paid</span>
      </div>
      <div>
        <p className={styles.money}>
          ${(game.price * game.booked).toFixed(2)} <small>AUD</small>
        </p>
        <p className={styles.subtitle}>{game.name}</p>
      </div>
      <div>
        <p className={styles.split}>
          <span>Price per player</span>
          <strong>${game.price.toFixed(2)}</strong>
        </p>
        <p className={styles.split}>
          <span>Payments received</span>
          <strong>
            {game.booked} of {game.booked}
          </strong>
        </p>
      </div>
      <div className={styles.sampleFooter}>
        <span>{game.date}</span>
        <button type="button" className={styles.view} onClick={next}>
          View game <Icon name="arrow" />
        </button>
      </div>
    </>
  );
}

const previews = [GamePreview, PlayerPreview, PaymentPreview];

export default function SportsCommunities() {
  const id = useId();
  const buttons = useRef<(HTMLButtonElement | null)[]>([]);
  const [active, setActive] = useState(0);
  const [collapsed, setCollapsed] = useState(false);
  const mobile = useSyncExternalStore(
    watchWidth,
    () => window.matchMedia(mobileQuery).matches,
    () => false,
  );

  function select(index: number, focus = false) {
    setActive(index);
    setCollapsed(false);
    if (focus) buttons.current[index]?.focus({ preventScroll: true });
  }

  function navigate(event: KeyboardEvent<HTMLButtonElement>, index: number) {
    const count = tools.length;
    let target: number;
    switch (event.key) {
      case "ArrowRight":
      case "ArrowDown":
        target = (index + 1) % count;
        break;
      case "ArrowLeft":
      case "ArrowUp":
        target = (index + count - 1) % count;
        break;
      case "Home":
        target = 0;
        break;
      case "End":
        target = count - 1;
        break;
      default:
        return;
    }
    event.preventDefault();
    select(target, true);
  }

  return (
    <section className={styles.section} aria-labelledby={id + "-heading"}>
      <div className={styles.inner}>
        <header className={styles.intro}>
          <h2 id={id + "-heading"} className={styles.heading}>
            Made for modern
            <br />
            sports communities<span>.</span>
          </h2>
          <div className={styles.pitch}>
            <p>Give players one place to find your games, book a spot and pay.</p>
            <a className={styles.cta} href="/organiser/v2/dashboard">
              Start organising <Icon name="arrow" />
            </a>
          </div>
        </header>
        <div className={styles.showcase}>
          <div
            className={styles.features}
            role={mobile ? "tablist" : "group"}
            aria-label="Organiser tools"
          >
            {tools.map((tool, index) => {
              const selected = active === index && (mobile || !collapsed);
              const panel = id + "-preview-" + index;
              const detail = id + "-description-" + index;
              return (
                <div key={tool.tab} className={styles.choice} role="presentation">
                  <button
                    ref={(button) => {
                      buttons.current[index] = button;
                    }}
                    type="button"
                    className={[styles.feature, selected ? styles.selected : ""].join(" ")}
                    id={id + "-button-" + index}
                    role={mobile ? "tab" : undefined}
                    aria-expanded={mobile ? undefined : selected}
                    aria-selected={mobile ? selected : undefined}
                    aria-controls={mobile ? panel : detail}
                    tabIndex={mobile && !selected ? -1 : 0}
                    onKeyDown={(e) => navigate(e, index)}
                    onClick={() => {
                      if (!mobile && selected) setCollapsed(true);
                      else select(index);
                    }}
                  >
                    <Icon name={tool.icon} />
                    <span className={styles.wide}>{tool.title}</span>
                    <span className={styles.mobileCopy}>{tool.tab}</span>
                    <span className={styles.sign} aria-hidden="true" />
                  </button>
                  <div className={styles.detail} id={detail} aria-hidden={!selected}>
                    <div>
                      <p>{tool.description}</p>
                    </div>
                  </div>
                </div>
              );
            })}
          </div>
          <div
            className={styles.stage}
            role="group"
            aria-label="Example game"
            aria-live="polite"
            aria-atomic="true"
          >
            <div className={styles.deck}>
              <div className={styles.paper + " " + styles.back} aria-hidden="true" />
              <div className={styles.paper + " " + styles.near} aria-hidden="true" />
              {previews.map((Preview, index) => (
                <div
                  key={index}
                  id={id + "-preview-" + index}
                  role={mobile ? "tabpanel" : "group"}
                  aria-labelledby={id + "-button-" + index}
                  hidden={index !== active}
                >
                  {index === active && (
                    <div
                      className={
                        index === 0 ? styles.sample : styles.sample + " " + styles.secondary
                      }
                    >
                      <Preview next={() => select((index + 1) % tools.length, true)} />
                    </div>
                  )}
                </div>
              ))}
            </div>
          </div>
          <p className={styles.caption}>{tools[active]?.description}</p>
        </div>
      </div>
    </section>
  );
}
