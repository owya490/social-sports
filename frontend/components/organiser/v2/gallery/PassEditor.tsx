import { ImageCropModal } from "@/components/gallery/ImageCropModal";
import { ImageConfig, ImageType } from "@/interfaces/ImageTypes";
import { loadPhoto, PassPhoto, preparePhoto, savePhoto } from "@/services/src/images/passPhoto";
import { PhotoIcon, QrCodeIcon } from "@heroicons/react/24/outline";
import { useEffect, useState } from "react";

function PassPreview({ photo, google = false }: { photo: PassPhoto | null; google?: boolean }) {
  const background = photo?.background ?? "#17191c";
  const image = (
    <div
      className={`relative grid place-items-center bg-cover bg-center ${google ? "aspect-[18/7]" : "aspect-[4/5]"}`}
      style={{ backgroundImage: photo ? `url("${photo.url}")` : "linear-gradient(145deg,#506471,#263039)" }}
    >
      {!photo && <PhotoIcon className="size-12 text-white/60" aria-hidden />}
      {!google && <div className="absolute inset-x-0 bottom-0 h-1/4" style={{ background: `linear-gradient(transparent, ${background})` }} />}
    </div>
  );
  return (
    <figure className="w-full max-w-[268px]">
      <figcaption className="mb-3 text-center text-sm font-semibold">{google ? "Google" : "Apple"} Wallet</figcaption>
      <div className="relative overflow-hidden rounded-[22px] shadow-lg" style={{ background, color: photo?.foreground ?? "white" }}>
        <div className={`flex items-center justify-between p-4 text-xs font-bold ${google ? "" : "absolute inset-x-0 top-0 z-10 bg-gradient-to-b from-black/70 to-transparent text-white"}`}>
          <span className="italic tracking-tight">SPORTSHUB</span>
          <span>Sat 12 Jul</span>
        </div>
        {!google && image}
        <div className="px-5 pb-5">
          <h3 className="text-xl font-bold tracking-tight">Saturday Social</h3>
          <p className="mt-1 text-sm">City Sports Centre</p>
          <div className="mt-4 flex justify-between text-sm">
            <span><small className="block font-semibold uppercase">Time</small>9:00 am</span>
            <span className="text-right"><small className="block font-semibold uppercase">Ticket</small>1 of 2</span>
          </div>
        </div>
        {google && (
          <>
            <QrCodeIcon aria-hidden className="mx-auto mb-6 size-32 rounded-xl bg-white p-2 text-black" />
            {image}
          </>
        )}
      </div>
    </figure>
  );
}

export function PassEditor({ userId }: { userId: string }) {
  const [photo, setPhoto] = useState<PassPhoto | null>(null);
  const [draft, setDraft] = useState<(Awaited<ReturnType<typeof preparePhoto>> & PassPhoto) | null>(null);
  const [original, setOriginal] = useState<File | null>(null);
  const [file, setFile] = useState<File | null>(null);
  const [busy, setBusy] = useState(true);
  const [error, setError] = useState("");
  const [saved, setSaved] = useState(false);

  useEffect(() => {
    loadPhoto(userId).then(setPhoto).catch(() => setError("Could not load your pass photo.")).finally(() => setBusy(false));
  }, [userId]);

  useEffect(() => {
    if (draft) return () => URL.revokeObjectURL(draft.url);
  }, [draft]);

  async function crop(image: File) {
    setFile(null);
    setBusy(true);
    try {
      const result = await preparePhoto(image);
      setOriginal(file);
      setDraft({ ...result, url: URL.createObjectURL(result.poster) });
    } catch {
      setError("Could not prepare this photo. Try another image.");
    } finally {
      setBusy(false);
    }
  }

  async function save() {
    if (!draft) return;
    setBusy(true);
    setError("");
    try {
      await savePhoto(userId, draft);
      setPhoto(await loadPhoto(userId));
      setSaved(true);
      setOriginal(null);
      setDraft(null);
    } catch {
      setError("Could not confirm your changes. Try again.");
    } finally {
      setBusy(false);
    }
  }

  const preview = draft ?? photo;
  return (
    <section className="grid gap-6 lg:grid-cols-[240px_1fr]">
      <div className="space-y-4 text-sm">
        <div>
          <h2 className="font-semibold">Pass photo</h2>
          <p className="mt-1 text-foreground-secondary">Use one photo for new wallet tickets across all your events.</p>
        </div>
        <label className="relative flex cursor-pointer flex-col items-center rounded-xl border border-dashed border-border bg-surface p-5 hover:bg-surface-hover focus-within:ring-2">
          <PhotoIcon className="mb-2 size-6" aria-hidden />
          <span className="font-semibold">{preview ? "Replace photo" : "Add photo"}</span>
          <span className="mt-1 text-xs text-foreground-muted">JPG or PNG · 4:5 portrait</span>
          <input type="file" accept="image/jpeg,image/png" className="absolute inset-0 w-full cursor-pointer opacity-0"
            disabled={busy} onChange={(event) => {
              const selected = event.target.files?.[0];
              event.target.value = "";
              if (!selected) return;
              if (!ImageConfig[ImageType.PASS].supportedTypes.includes(selected.type)) return setError("Use a JPG or PNG image.");
              setError("");
              setSaved(false);
              setFile(selected);
            }} />
        </label>
        <p className="text-xs leading-5 text-foreground-muted">Use a photo at least 1080 × 1350 px. Keep the action in the centre for the Google Wallet banner.</p>
        {draft && <div className="flex flex-wrap items-center gap-3">
          <button disabled={busy} onClick={save} className="rounded-xl bg-accent px-4 py-2 font-semibold text-accent-contrast disabled:opacity-60">Save photo</button>
          <button disabled={busy} onClick={() => setFile(original)}>Adjust crop</button>
          <button disabled={busy} onClick={() => { setDraft(null); setOriginal(null); setError(""); }}>Cancel</button>
        </div>}
        {saved && <p role="status">Pass photo saved.</p>}
        {busy && <p role="status">Updating photo…</p>}
        {error && <p role="alert">{error}</p>}
      </div>
      <div className="rounded-xl bg-surface p-4 sm:p-6">
        <div className="grid justify-items-center gap-6 sm:grid-cols-2">
          <PassPreview photo={preview} />
          <PassPreview photo={preview} google />
        </div>
        <p className="mt-6 text-center text-xs text-foreground-muted">Sample tickets. Apple Wallet may show a standard ticket on some devices.</p>
      </div>
      {file && <ImageCropModal isOpen imageFile={file} cropType={ImageType.PASS} onClose={() => setFile(null)} onCropComplete={crop} />}
    </section>
  );
}
