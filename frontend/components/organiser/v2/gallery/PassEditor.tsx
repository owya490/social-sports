import { ImageCropModal } from "@/components/gallery/ImageCropModal";
import { ImageConfig, ImageType, PASS_HEIGHT, PASS_WIDTH } from "@/interfaces/ImageTypes";
import { loadPhoto, PassPhoto, preparePhoto, savePhoto } from "@/services/src/images/passPhoto";
import { PhotoIcon } from "@heroicons/react/24/outline";
import { useEffect, useState } from "react";
import { PassPreview } from "./PassPreview";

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
        <p className="text-xs leading-5 text-foreground-muted">Use a photo at least {PASS_WIDTH} × {PASS_HEIGHT} px. Keep the action in the centre for the Google Wallet banner.</p>
        {draft && <div className="flex flex-wrap items-center gap-3">
          <button disabled={busy} onClick={save} className="rounded-xl bg-accent px-4 py-2 font-semibold text-accent-contrast disabled:opacity-60">Save photo</button>
          <button disabled={busy} onClick={() => setFile(original)}>Adjust crop</button>
          <button disabled={busy} onClick={() => { setDraft(null); setOriginal(null); setError(""); }}>Cancel</button>
        </div>}
        {saved && <p role="status">Pass photo saved.</p>}
        {busy && <p role="status">Updating photo…</p>}
        {error && <p role="alert">{error}</p>}
      </div>
      <PassPreview photo={preview} />
      {file && <ImageCropModal isOpen imageFile={file} cropType={ImageType.PASS} onClose={() => setFile(null)} onCropComplete={crop} />}
    </section>
  );
}
