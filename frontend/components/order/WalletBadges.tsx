"use client";

import Image from "@/components/elements/AppImage";
import { Dialog, DialogBackdrop, DialogPanel, DialogTitle } from "@headlessui/react";
import { XMarkIcon } from "@heroicons/react/24/outline";
import { motion, useReducedMotion } from "framer-motion";
import { useEffect, useState } from "react";
import type { walletLinks } from "./walletLinks";

const WAIT_SECONDS = 30;

export default function WalletBadges({ passes }: { passes: ReturnType<typeof walletLinks> }) {
  const [preparing, setPreparing] = useState(false);
  const reduceMotion = useReducedMotion();

  useEffect(() => {
    if (!preparing) return;

    // Native Wallet links can open another app or download a file without a completion event.
    const dismiss = () => setPreparing(false);
    const timeout = window.setTimeout(dismiss, WAIT_SECONDS * 1000);
    window.addEventListener("pageshow", dismiss);
    window.addEventListener("focus", dismiss);
    document.addEventListener("visibilitychange", dismiss);
    return () => {
      window.clearTimeout(timeout);
      window.removeEventListener("pageshow", dismiss);
      window.removeEventListener("focus", dismiss);
      document.removeEventListener("visibilitychange", dismiss);
    };
  }, [preparing]);

  return (
    <>
      <div className="mt-5 flex flex-wrap items-center gap-2.5">
        {passes.map(({ label, href, badge, width }) => (
          <a
            key={label}
            href={href}
            referrerPolicy="no-referrer"
            onClick={(event) => {
              if (event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
              setPreparing(true);
            }}
            className="inline-flex min-h-11 items-center rounded-lg focus-visible:outline-2 focus-visible:outline-offset-2"
          >
            <Image src={badge} alt={label} width={width} height={40} className="h-10 w-auto" unoptimized />
          </a>
        ))}
      </div>
      <Dialog open={preparing} onClose={setPreparing} className="relative z-[100]">
        <DialogBackdrop className="fixed inset-0 bg-black/20 backdrop-blur-sm" />
        <div className="fixed inset-0 grid place-items-center p-5">
          <DialogPanel className="relative w-full max-w-sm rounded-2xl bg-white p-6 text-black shadow-xl">
            <button
              type="button"
              aria-label="Dismiss loading message"
              onClick={() => setPreparing(false)}
              className="absolute right-2 top-2 grid size-11 place-items-center rounded-full text-gray-500 hover:text-black"
            >
              <XMarkIcon className="size-5" />
            </button>
            <DialogTitle className="pr-8 text-lg font-bold tracking-tight">Preparing your Wallet passes</DialogTitle>
            <p className="mt-1 text-sm text-gray-600">This can take up to {WAIT_SECONDS} seconds.</p>
            <div role="progressbar" aria-label="Preparing Wallet passes" className="mt-5 h-1 overflow-hidden rounded-full bg-gray-200">
              <motion.div
                className="h-full origin-left rounded-full bg-black"
                initial={{ scaleX: reduceMotion ? 0.5 : 0.06 }}
                animate={{ scaleX: reduceMotion ? 0.5 : 0.96 }}
                transition={{ duration: WAIT_SECONDS, ease: [0.12, 0.55, 0.32, 1] }}
              />
            </div>
          </DialogPanel>
        </div>
      </Dialog>
    </>
  );
}
