"use client";

import { useId, useRef, useState, useSyncExternalStore, type KeyboardEvent } from "react";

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

const focusRingClass =
  "focus-visible:outline focus-visible:outline-2 focus-visible:outline-[#9e7500] focus-visible:outline-offset-[5px] focus-visible:rounded-[3px]";

const viewButtonClass =
  "group relative inline-flex cursor-pointer items-center gap-[5px] border-0 bg-transparent p-0 text-[length:inherit] font-[665] tracking-[-0.012em] text-[#0a0a0a] touch-manipulation after:content-[''] after:absolute after:inset-x-0 after:-inset-y-[10px] " +
  focusRingClass;

const badgeClass =
  "inline-flex items-center gap-[7px] rounded-[7px] bg-[#f6f6f4] px-[9px] py-[5px] text-[0.96em] font-[625] text-[#333] before:content-[''] before:h-[7px] before:w-[7px] before:rounded-full before:bg-accent";

const arrowIconClass =
  "[stroke-width:2] transition-transform duration-[180ms] motion-reduce:transition-none group-hover:translate-x-[3px]";

function Icon({ name, className = "" }: { name: keyof typeof paths; className?: string }) {
  return (
    <svg
      aria-hidden="true"
      viewBox="0 0 24 24"
      className={`inline-block h-[1.1em] w-[1.1em] flex-none fill-none stroke-current align-middle [stroke-linecap:round] [stroke-linejoin:round] [stroke-width:1.75] ${className}`}
    >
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
      <div className="flex items-center justify-between text-[var(--small)]">
        <span className="flex items-center gap-[7px] font-[880] tracking-[-0.035em] text-[#0a0a0a]">
          <span
            className="inline-block h-[1.7em] w-[2.05em] bg-[url('/images/BlackLogo.svg')] bg-contain bg-center bg-no-repeat"
            aria-hidden="true"
          />
          SPORTSHUB
        </span>
        <span className="inline-flex items-center gap-[4px] text-[0.95em] font-[540] leading-[1.3] tracking-[-0.01em] text-[#505050] md:gap-[6px]">
          <Icon name="repeat" className="h-[1.17em] w-[1.17em]" /> Weekly
        </span>
      </div>
      <div className="py-[18px] md:py-[19px] lg:pt-[24px] lg:pb-[25px]">
        <h3 className="m-0 mb-[10px] text-[var(--big)] font-[725] leading-[1.17] tracking-[-0.037em] md:mb-[13px]">
          {game.name}
        </h3>
        <p className="m-0 flex items-center gap-[7px] text-[var(--normal)] font-[485] leading-[1.42] tracking-[-0.013em] text-[#575757] md:gap-[9px]">
          <Icon name="calendar" className="h-[1.08em] w-[1.08em] text-[#737373]" />
          <span className="flex items-center gap-[7px] after:h-[3px] after:w-[3px] after:rounded-full after:bg-[#949494] after:content-[''] md:gap-[9px]">
            {game.date}
          </span>
          {game.time}
        </p>
        <p className="m-0 mt-[6px] flex items-center gap-[7px] text-[var(--normal)] font-[485] leading-[1.42] tracking-[-0.013em] text-[#575757] md:gap-[9px]">
          <Icon name="pin" className="h-[1.08em] w-[1.08em] text-[#737373]" />
          {game.venue}
        </p>
      </div>
      <div className="border-t border-dashed border-[#dcdcdc] pt-[14px] md:pt-[17px] lg:pt-[21px]">
        <div className="flex items-center justify-between text-[var(--small)] font-[530] leading-[1.5] tracking-[-0.012em] text-[#575757]">
          <span>
            <strong className="font-[720] text-[#161616]">
              {game.booked} of {game.capacity}
            </strong>{" "}
            spots booked
          </span>
          <button type="button" className={viewButtonClass} onClick={next}>
            View players <Icon name="arrow" className={arrowIconClass} />
          </button>
        </div>
        <div className="mt-[10px] flex gap-[3px] md:mt-[13px] md:gap-[4px]" aria-hidden="true">
          {Array.from({ length: game.capacity }, (_, i) => (
            <i
              key={i}
              className={`block h-[7px] flex-1 rounded-[2px] md:h-[9px] ${
                i >= game.booked ? "bg-[#eeefee]" : "bg-accent"
              }`}
            />
          ))}
        </div>
      </div>
    </>
  );
}

function PlayerPreview({ next }: { next: () => void }) {
  return (
    <>
      <div className="flex items-center justify-between text-[var(--small)]">
        <h3 className="m-0 text-[calc(var(--big)*0.84)] font-[725] leading-[1.17] tracking-[-0.037em]">
          Player list
        </h3>
        <span className={badgeClass}>
          {game.booked} of {game.capacity} booked
        </span>
      </div>
      <div>
        {game.players.map((name, idx) => (
          <div
            key={name}
            className="flex items-center justify-between gap-[10px] py-[4px] text-[var(--small)] font-[620] leading-[1.3] tracking-[-0.01em] lg:py-[6px]"
          >
            <span
              className={`grid aspect-square w-[2.65em] place-items-center rounded-full text-[0.8em] tracking-[0.02em] ${
                idx === 0 ? "bg-[#fff1c4]" : "bg-[#f3f3f3]"
              }`}
              aria-hidden="true"
            >
              {name
                .split(" ")
                .map((part) => part[0])
                .join("")}
            </span>
            {name}
            <span className="ml-auto flex items-center gap-[5px] text-[0.97em] font-[510] text-[#535353]">
              <Icon name="check" /> Paid
            </span>
          </div>
        ))}
      </div>
      <div className="flex items-center justify-between border-t border-[#eee] pt-[10px] text-[var(--small)] font-[500] leading-[1.5] text-[#626262] lg:pt-[15px]">
        <span>+ {game.booked - game.players.length} more players</span>
        <button type="button" className={viewButtonClass} onClick={next}>
          View payments <Icon name="arrow" className={arrowIconClass} />
        </button>
      </div>
    </>
  );
}

function PaymentPreview({ next }: { next: () => void }) {
  return (
    <>
      <div className="flex items-center justify-between text-[var(--small)]">
        <h3 className="m-0 text-[calc(var(--big)*0.84)] font-[725] leading-[1.17] tracking-[-0.037em]">
          Payments
        </h3>
        <span className={badgeClass}>{game.booked} paid</span>
      </div>
      <div>
        <p className="m-0 text-[calc(var(--big)*1.35)] font-[680] leading-[1.1] tracking-[-0.047em] tabular-nums">
          ${(game.price * game.booked).toFixed(2)}{" "}
          <small className="text-[0.42em] font-[540] tracking-normal text-[#626262]">AUD</small>
        </p>
        <p className="m-0 mt-[4px] text-[var(--small)] font-[500] leading-[1.35] tracking-[-0.01em] text-[#686868]">
          {game.name}
        </p>
      </div>
      <div>
        <p className="m-0 flex items-center justify-between py-[4px] text-[var(--small)] font-[520] text-[#595959]">
          <span>Price per player</span>
          <strong className="font-[640] text-[#0a0a0a]">${game.price.toFixed(2)}</strong>
        </p>
        <p className="m-0 flex items-center justify-between py-[4px] text-[var(--small)] font-[520] text-[#595959]">
          <span>Payments received</span>
          <strong className="font-[640] text-[#0a0a0a]">
            {game.booked} of {game.booked}
          </strong>
        </p>
      </div>
      <div className="flex items-center justify-between border-t border-[#eee] pt-[10px] text-[var(--small)] font-[500] leading-[1.5] text-[#626262] lg:pt-[15px]">
        <span>{game.date}</span>
        <button type="button" className={viewButtonClass} onClick={next}>
          View game <Icon name="arrow" className={arrowIconClass} />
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
    <section
      className="relative flex w-screen justify-center bg-white py-12 font-sans leading-normal text-core-text antialiased md:pt-8 md:pb-24"
      aria-labelledby={id + "-heading"}
    >
      <div className="screen-width-dashboard px-6">
        <header className="block md:flex md:items-end md:justify-between md:gap-8">
          <h2
            id={id + "-heading"}
            className="m-0 text-[clamp(31px,8.5vw,44px)] font-[680] leading-[1.06] tracking-[-0.043em] md:text-[42px] md:leading-[1.04] md:tracking-[-0.045em] lg:text-[54px] 2xl:text-[64px]"
          >
            Made for modern
            <br />
            sports communities<span className="text-accent">.</span>
          </h2>
          <div className="mt-[19px] w-full max-w-[395px] p-0 md:mt-0 md:w-[38%] md:max-w-[360px] lg:w-[36%] lg:pb-[4px] lg:pr-[2px] 2xl:w-[34.2%] 2xl:max-w-[386px]">
            <p className="m-0 text-[16px] font-[465] leading-[1.45] tracking-[-0.012em] text-[#595959] [text-wrap:pretty] md:text-[15px] md:leading-[1.48] lg:text-[17px] 2xl:text-[19px]">
              Give players one place to find your games, book a spot and pay.
            </p>
            <a
              className={`group relative mt-[13px] inline-flex cursor-pointer items-center gap-2 text-[16px] font-[690] leading-normal tracking-[-0.018em] text-inherit no-underline touch-manipulation after:absolute after:inset-x-0 after:-inset-y-[10px] after:content-[''] md:mt-[10px] md:text-[15px] lg:mt-[16px] lg:text-[17px] ${focusRingClass}`}
              href="/organiser/v2/dashboard"
            >
              Start organising <Icon name="arrow" className={arrowIconClass} />
            </a>
          </div>
        </header>
        <div className="mt-[35px] block md:mt-[40px] md:grid md:grid-cols-[36%_minmax(0,1fr)] md:items-center md:gap-6 lg:mt-[52px] lg:grid-cols-[34%_minmax(0,1fr)] lg:gap-10 2xl:mt-[64px] 2xl:grid-cols-[32.5%_minmax(0,1fr)] 2xl:gap-16">
          <div
            className="grid grid-cols-3 gap-0 border-b border-[#e3e3e3] md:flex md:flex-col md:border-b-0"
            role={mobile ? "tablist" : "group"}
            aria-label="Organiser tools"
          >
            {tools.map((tool, index) => {
              const selected = active === index && (mobile || !collapsed);
              const panel = id + "-preview-" + index;
              const detail = id + "-description-" + index;
              return (
                <div
                  key={tool.tab}
                  className="border-0 md:border-b md:border-[#e6e6e6] md:first:border-t"
                  role="presentation"
                >
                  <button
                    ref={(button) => {
                      buttons.current[index] = button;
                    }}
                    type="button"
                    className={`relative flex w-full cursor-pointer items-center justify-center gap-[7px] border-0 bg-transparent px-0 pt-[12px] pb-[14px] text-left text-[clamp(13px,3.8vw,18px)] font-[625] leading-[1.25] tracking-[-0.02em] touch-manipulation transition-[color,padding-bottom] duration-200 motion-reduce:transition-none md:justify-start md:gap-[10px] md:py-[22px] md:pr-[2px] md:text-[18px] md:font-[615] md:tracking-[-0.032em] lg:gap-[14px] lg:py-[24px] lg:text-[21px] 2xl:text-[24px] ${focusRingClass} ${
                      selected
                        ? "text-[#0a0a0a] after:absolute after:inset-x-0 after:-bottom-px after:h-[2px] after:bg-[#0a0a0a] after:content-[''] md:pb-[11px] md:font-[680] md:after:content-none"
                        : "text-[#6c6c6c] hover:text-[#0a0a0a]"
                    }`}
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
                    <Icon
                      name={tool.icon}
                      className="h-[1.14em] w-[1.14em] [stroke-width:1.8] md:h-[20px] md:w-[20px] md:[stroke-width:1.65] lg:h-[22px] lg:w-[22px]"
                    />
                    <span className="hidden md:inline">{tool.title}</span>
                    <span className="inline md:hidden">{tool.tab}</span>
                    <span
                      className={`relative ml-auto hidden h-4 w-4 flex-none place-items-center before:absolute before:h-[1.55px] before:w-[14px] before:rounded-[2px] before:bg-current before:content-[''] after:absolute after:h-[1.55px] after:w-[14px] after:rounded-[2px] after:bg-current after:transition-transform after:duration-[220ms] after:content-[''] motion-reduce:after:transition-none md:grid ${
                        selected ? "after:rotate-0" : "after:rotate-90"
                      }`}
                      aria-hidden="true"
                    />
                  </button>
                  <div
                    className={`hidden md:grid md:transition-[grid-template-rows,visibility] md:duration-[250ms] motion-reduce:md:transition-none ${
                      selected ? "md:visible md:grid-rows-[1fr]" : "md:invisible md:grid-rows-[0fr]"
                    }`}
                    id={detail}
                    aria-hidden={!selected}
                  >
                    <div className="overflow-hidden">
                      <p className="m-0 mb-[20px] ml-[30px] mr-[3px] text-[14px] font-[450] leading-[1.48] tracking-[-0.01em] text-[#626262] [text-wrap:pretty] lg:mb-[26px] lg:ml-[36px] lg:mr-[4px] lg:text-[15px] 2xl:mr-[20px] 2xl:text-[17px]">
                        {tool.description}
                      </p>
                    </div>
                  </div>
                </div>
              );
            })}
          </div>
          <div
            className="group/stage relative isolate mt-[20px] grid w-full max-w-full min-w-0 place-items-center pt-[49px] pb-[39px] md:mt-0 md:aspect-[1.31] md:min-h-[340px] md:py-0 lg:aspect-[1.45] lg:min-h-[390px] 2xl:aspect-[1.49] 2xl:min-h-[418px]"
            role="group"
            aria-label="Example game"
            aria-live="polite"
            aria-atomic="true"
          >
            <div className="relative isolate mt-[6px] w-[min(89%,394px)] [--big:clamp(20px,5.9vw,26px)] [--normal:clamp(12px,3.5vw,15px)] [--pad:clamp(15px,4.9vw,24px)] [--small:clamp(11px,3.2vw,14px)] md:mt-[15px] md:w-[min(92%,380px)] md:[--big:22px] md:[--normal:13px] md:[--pad:20px] md:[--small:12px] lg:w-[min(82%,430px)] lg:[--big:25px] lg:[--normal:15px] lg:[--pad:24px] lg:[--small:14px] 2xl:w-[min(76%,452px)] 2xl:[--big:28px] 2xl:[--normal:16px] 2xl:[--pad:29px]">
              <div
                className="absolute inset-0 -z-10 origin-[50%_0] -translate-y-[16px] scale-[0.87] rounded-[13px] border border-[#16161612] bg-[#fcfcfb] shadow-[0_3px_6px_#00000008,0_0_1px_#00000008] transition-transform duration-[380ms] ease-[cubic-bezier(0.2,0.7,0.19,1)] motion-reduce:transition-none md:-translate-y-[22px] md:scale-[0.882] md:rounded-[18px] md:group-hover/stage:-translate-y-[28px]"
                aria-hidden="true"
              />
              <div
                className="absolute inset-0 -z-10 origin-[50%_0] -translate-y-[8px] scale-[0.94] rounded-[13px] border border-[#16161612] bg-[#fefefd] shadow-[0_3px_6px_#00000008,0_0_1px_#00000008] transition-transform duration-[380ms] ease-[cubic-bezier(0.2,0.7,0.19,1)] motion-reduce:transition-none md:-translate-y-[11px] md:scale-[0.944] md:rounded-[18px] md:group-hover/stage:-translate-y-[14px]"
                aria-hidden="true"
              />
              {previews.map((Preview, index) => (
                <div
                  key={index}
                  id={id + "-preview-" + index}
                  role={mobile ? "tabpanel" : "group"}
                  aria-labelledby={id + "-button-" + index}
                  hidden={index !== active}
                >
                  {index === active && (
                    <div className="relative flex min-h-[clamp(238px,64vw,280px)] flex-col justify-between rounded-[13px] bg-white px-[var(--pad)] pt-[18px] pb-[21px] shadow-[0_1px_1px_#00000003,0_0_0_1px_#0000000c,0_3px_5px_-2px_#0000000d,0_12px_22px_-12px_#0000001f,0_28px_48px_-24px_#1c1c1c28] animate-sports-arrive motion-reduce:animate-none md:min-h-[272px] md:rounded-[18px] md:py-[21px] lg:min-h-[306px] lg:pt-[25px] lg:pb-[27px]">
                      <Preview next={() => select((index + 1) % tools.length, true)} />
                    </div>
                  )}
                </div>
              ))}
            </div>
          </div>
          <p className="m-0 mt-[18px] block text-[16px] font-[465] leading-[1.45] tracking-[-0.015em] text-[#626262] [text-wrap:pretty] md:hidden">
            {tools[active]?.description}
          </p>
        </div>
      </div>
    </section>
  );
}
