import "@fontsource-variable/google-sans";
import Image from "@/components/elements/AppImage";
import type { PassPhoto } from "@/services/src/images/passPhoto";
import dynamic from "next/dynamic";
import { QRCodeSVG } from "qrcode.react";
import { type CSSProperties, useState } from "react";
import styles from "./PassPreview.module.css";

const ApplePoster = dynamic(() => import("@tiketo/pkpass-preview").then((module) => module.PKPassPreview), {
  ssr: false,
});

const ticket = {
  event: "Saturday Social",
  venue: "City Sports Centre",
  date: "Aug 7, 2027",
  time: "9:00 AM",
  code: "SPORTSHUB sample ticket for Saturday Social at City Sports Centre. Preview only. Not valid for entry.",
};

function ApplePreview({ photo }: { photo: PassPhoto | null }) {
  const color = photo?.foreground ?? "#ffffff";
  return (
    <div
      className={styles.apple}
      aria-label="Apple Wallet poster preview"
      style={{ "--poster-photo": photo ? `url("${photo.url}")` : "none" } as CSSProperties}
    >
      <ApplePoster
        variant="poster"
        values={{
          "logo.png": color === "#ffffff" ? "/images/wallet/sportshub-wide.png" : "/images/wallet/sportshub-wide-black.png",
          "artwork.png": photo?.url,
          "pass.json": {
            backgroundColor: photo?.background ?? "#13232d",
            foregroundColor: color,
            labelColor: color,
            barcodes: [{ format: "PKBarcodeFormatQR", message: ticket.code, messageEncoding: "iso-8859-1" }],
            posterGeneric: {
              headerFields: [{ key: "date", label: "Date", value: ticket.date }],
              primaryFields: [{ key: "event", value: ticket.event }],
              footerFields: [{ key: "venue", value: ticket.venue }],
            },
          },
        }}
      />
    </div>
  );
}

function GooglePreview({ photo }: { photo: PassPhoto | null }) {
  const color = photo?.foreground ?? "#ffffff";
  return (
    <div className={styles.google} style={{ color }} aria-label="Google Wallet preview">
      <div className={styles.details} style={{ backgroundColor: photo?.background ?? "#13232d" }}>
        <div className="mx-auto grid aspect-square w-[18.5%] place-items-center rounded-full border border-current">
          <Image src="/images/logo.png" alt="" width={60} height={49}
            className={`w-[65%] ${color === "#ffffff" ? "invert" : ""}`} />
        </div>
        <div className="mt-[4%] font-medium">SPORTSHUB</div>
        <div className="my-[2%] text-[9cqw] font-bold leading-tight tracking-tight">{ticket.event}</div>
        General admission
        <QRCodeSVG value={ticket.code} level="Q" className={styles.qr} title="Sample ticket QR code" />
        <dl className="grid grid-cols-2 gap-y-[4cqw] px-[5%] text-left text-[3cqw]">
          <div><dt>Date</dt><dd>{ticket.date}</dd></div>
          <div className="text-right"><dt>Time</dt><dd>{ticket.time}</dd></div>
          <div className="col-span-2"><dt>Venue</dt><dd>{ticket.venue}</dd></div>
        </dl>
      </div>
      <div className={styles.banner} style={{ backgroundImage: photo ? `url("${photo.url}")` : undefined }} />
    </div>
  );
}

export function PassPreview({ photo }: { photo: PassPhoto | null }) {
  const [wallet, setWallet] = useState<"Apple" | "Google">("Apple");
  return (
    <div className="flex min-w-0 flex-col items-center gap-5 rounded-xl bg-surface px-3 py-5 sm:p-6">
      <div role="group" aria-label="Wallet preview" className="flex w-full max-w-[268px] rounded-xl border border-border bg-background p-1">
        {(["Apple", "Google"] as const).map((name) => (
          <button
            key={name}
            type="button"
            aria-pressed={wallet === name}
            onClick={() => setWallet(name)}
            className="flex flex-1 items-center justify-center gap-2 rounded-lg py-1.5 text-sm font-medium text-foreground-muted transition-colors hover:text-foreground aria-pressed:bg-surface-muted aria-pressed:text-foreground aria-pressed:shadow-sm"
          >
            <span aria-hidden className={name === "Apple" ? styles.appleIcon : styles.googleIcon} />
            {name}
          </button>
        ))}
      </div>
      <div className={styles.preview}>
        {wallet === "Apple" ? <ApplePreview photo={photo} /> : <GooglePreview photo={photo} />}
      </div>
    </div>
  );
}
