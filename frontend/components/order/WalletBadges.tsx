"use client";

import Image from "@/components/elements/AppImage";
import { Dialog, DialogBackdrop, DialogPanel, DialogTitle } from "@headlessui/react";
import { CheckIcon, XMarkIcon } from "@heroicons/react/24/outline";
import { useEffect, useState } from "react";
import { fetchWalletPass, inAppBrowser, type walletLinks } from "./walletLinks";

const steps = ["Validating order", "Checking ticket details", "Issuing tickets", "Done"];

function WalletTimeline({ step }: { step: number }) {
  return (
    <ol className="relative mt-6 space-y-5 text-sm">
      {steps.map((label, index) => {
        const complete = index < step || step === steps.length - 1;
        const active = index === step;
        return (
          <li key={label} aria-current={active ? "step" : undefined} className="relative flex items-center gap-3">
            {index < steps.length - 1 && (
              <span className={`absolute left-3 top-5 h-7 w-px ${index < step ? "bg-black" : "bg-gray-200"}`} />
            )}
            <span aria-hidden="true" className="grid size-6 shrink-0 place-items-center">
              {complete ? (
                <CheckIcon className="size-6 rounded-full bg-black p-1 text-white" strokeWidth={2.5} />
              ) : active ? (
                <span className="size-5 rounded-full border-2 border-gray-200 border-t-black motion-safe:animate-spin" />
              ) : (
                <span className="size-3 rounded-full border border-gray-300 bg-white" />
              )}
            </span>
            <span className={active ? "font-bold" : complete ? "text-gray-700" : "text-gray-500"}>{label}</span>
          </li>
        );
      })}
    </ol>
  );
}

function downloadApplePass(file: Blob) {
  const link = document.createElement("a");
  link.href = URL.createObjectURL(file);
  link.download = file.type.endsWith("pkpasses") ? "sportshub.pkpasses" : "sportshub.pkpass";
  document.body.appendChild(link);
  link.click();
  link.remove();
  window.setTimeout(() => URL.revokeObjectURL(link.href), 60_000);
}

export default function WalletBadges({ passes }: { passes: ReturnType<typeof walletLinks> }) {
  const [pending, setPending] = useState("");
  const [seconds, setSeconds] = useState(0);
  const [status, setStatus] = useState<"idle" | "ready" | "failed">("idle");
  const userAgent = typeof navigator === "undefined" ? "" : navigator.userAgent;
  // The endpoint reports completion only. Time the first three steps while the request runs.
  const step = status === "ready" ? 3 : seconds >= 6 ? 2 : seconds >= 2 ? 1 : 0;

  useEffect(() => {
    if (!pending) return;
    const controller = new AbortController();
    const timer = window.setInterval(() => setSeconds((value) => value + 1), 1000);
    let handoff: number;

    fetchWalletPass(pending, controller.signal)
      .then((pass) => {
        if (controller.signal.aborted) return;
        window.clearInterval(timer);
        setStatus("ready");
        handoff = window.setTimeout(() => {
          setPending("");
          if (typeof pass === "string") {
            window.location.assign(pass);
          } else {
            downloadApplePass(pass);
          }
        }, 600);
      })
      .catch(() => {
        if (controller.signal.aborted) return;
        setPending("");
        setStatus("failed");
      });

    return () => {
      controller.abort();
      window.clearInterval(timer);
      window.clearTimeout(handoff);
    };
  }, [pending]);

  return (
    <>
      {status === "failed" && (
        <p role="alert" className="mt-3 text-sm">We couldn’t load your passes. Select a Wallet button to try again.</p>
      )}
      <div className="mt-5 flex flex-wrap items-center gap-2.5">
        {passes.map(({ label, href, badge, width }) => {
          const image = <Image src={badge} alt={label} width={width} height={40} className="h-10 w-auto" unoptimized />;
          // Keep the badge visible until Google Wallet is ready.
          if (new URL(href).searchParams.get("platform") === "google") {
            return (
              <button key={label} type="button" disabled className="inline-flex min-h-11 items-center">
                {image}
              </button>
            );
          }
          return (
            <a
              key={label}
              href={href}
              referrerPolicy="no-referrer"
              onClick={(event) => {
                if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
                event.preventDefault();
                setSeconds(0);
                setStatus("idle");
                setPending(href);
              }}
              className="inline-flex min-h-11 items-center rounded-lg focus-visible:outline-2 focus-visible:outline-offset-2"
            >
              {image}
            </a>
          );
        })}
      </div>
      {inAppBrowser(userAgent) && (
        <p className="mt-2 text-xs text-gray-500">
          Open order in {/Android/i.test(userAgent) ? "Chrome" : "Safari"} to add your tickets to Wallet.
        </p>
      )}
      <Dialog open={Boolean(pending)} onClose={() => setPending("")} className="relative z-[100]">
        <DialogBackdrop className="fixed inset-0 bg-black/20 backdrop-blur-sm" />
        <div className="fixed inset-0 grid place-items-center p-5">
          <DialogPanel className="relative w-full max-w-sm rounded-2xl bg-white p-6 text-black shadow-xl">
            <button
              type="button"
              aria-label="Cancel Wallet request"
              onClick={() => setPending("")}
              className="absolute right-2 top-2 grid size-11 place-items-center rounded-full text-gray-500 hover:text-black"
            >
              <XMarkIcon className="size-5" />
            </button>
            <DialogTitle className="pr-8 text-lg font-bold tracking-tight">Preparing your Wallet passes</DialogTitle>
            <p className="mt-1 text-sm text-gray-600">
              {status === "ready"
                ? "Your passes are ready."
                : seconds < 30 ? "This can take up to 30 seconds." : "This is taking longer than usual."}
            </p>
            <span className="sr-only" role="status">{steps[step]}</span>
            <WalletTimeline step={step} />
          </DialogPanel>
        </div>
      </Dialog>
    </>
  );
}
