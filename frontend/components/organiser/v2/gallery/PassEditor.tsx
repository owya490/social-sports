import Image from "@/components/elements/AppImage";
import { ImageCropModal } from "@/components/gallery/ImageCropModal";
import { ImageConfig, ImageType } from "@/interfaces/ImageTypes";
import { loadPhoto, PassPhoto, PassPhotoTooLargeError, SavedPhoto, savePhoto } from "@/services/src/images/passPhoto";
import { PhotoIcon } from "@heroicons/react/24/outline";
import { useCallback, useEffect, useRef, useState } from "react";
import { PassPreview } from "./PassPreview";

const config = ImageConfig[ImageType.PASS];

export function PassEditor({ userId }: { userId: string }) {
  const currentUser = useRef<string | null>(null);
  const [photo, setPhoto] = useState<PassPhoto | null>(null);
  const [file, setFile] = useState<File | null>(null);
  const [status, setStatus] = useState("Loading photo…");
  const [error, setError] = useState("");

  const showPhoto = useCallback((result: SavedPhoto | null) => {
    if (currentUser.current !== userId) return;
    if (!result) return setPhoto(null);
    const { source, background, foreground } = result;
    const url = typeof source === "string" ? source : URL.createObjectURL(source);
    setPhoto({ url, background, foreground });
  }, [userId]);

  useEffect(() => {
    if (!userId) return;
    currentUser.current = userId;
    let active = true;
    loadPhoto(userId)
      .then((result) => {
        if (active) showPhoto(result);
      })
      .catch(() => {
        if (active) setError("Could not load your pass photo.");
      })
      .finally(() => {
        if (active) setStatus("");
      });
    return () => {
      active = false;
      currentUser.current = null;
    };
  }, [userId, showPhoto]);

  useEffect(() => {
    return () => {
      if (photo?.url.startsWith("blob:")) URL.revokeObjectURL(photo.url);
    };
  }, [photo]);

  if (!userId) return null;

  async function upload(image: File) {
    setStatus("Updating photo…");
    try {
      showPhoto(await savePhoto(userId, image));
    } catch (error) {
      setError(error instanceof PassPhotoTooLargeError
        ? "Your pass photo is too large. Choose a simpler or smaller image under 2 MB."
        : "Could not update your pass photo. Try again.");
    } finally {
      setStatus("");
    }
  }

  return (
    <section className="grid gap-6 lg:grid-cols-[240px_1fr]">
      <div className="space-y-4 text-sm">
        <div>
          <h2 className="font-semibold">Pass photo</h2>
          <p className="mt-1 text-foreground-secondary">One photo for wallet tickets across all your events.</p>
        </div>
        <label
          className={`group relative mx-auto flex w-full max-w-[240px] flex-col items-center justify-center overflow-hidden rounded-xl border border-border bg-surface focus-within:ring-2 focus-within:ring-focus ${config.containerAspect} ${photo ? "" : "border-dashed hover:bg-surface-hover"}`}
        >
          {photo ? (
            <>
              <Image src={photo.url} alt="Current pass photo" fill unoptimized className="object-cover" />
              <span className="absolute inset-0 flex items-center justify-center gap-2 bg-black/50 font-semibold text-white opacity-0 transition-opacity group-hover:opacity-100 group-focus-within:opacity-100 [@media(hover:none)]:top-auto [@media(hover:none)]:py-3 [@media(hover:none)]:opacity-100">
                <PhotoIcon className="size-5" aria-hidden />
                Replace photo
              </span>
            </>
          ) : (
            <>
              <PhotoIcon className="mb-2 size-6" aria-hidden />
              <span className="font-semibold">Add photo</span>
              <span className="mt-1 text-xs text-foreground-muted">JPG or PNG · {config.aspectText}</span>
            </>
          )}
          <input
            type="file"
            accept={config.supportedTypes.join(",")}
            aria-label={photo ? "Replace photo" : "Add pass photo"}
            className="absolute inset-0 h-full w-full cursor-pointer opacity-0 disabled:cursor-wait"
            disabled={Boolean(status)}
            onChange={(event) => {
              const selected = event.target.files?.[0];
              event.target.value = "";
              if (!selected) return;
              if (!config.supportedTypes.includes(selected.type)) return setError("Use a JPG or PNG image.");
              setError("");
              setFile(selected);
            }}
          />
        </label>
        {status && <p role="status">{status}</p>}
        {error && <p role="alert">{error}</p>}
      </div>
      <PassPreview photo={photo} />
      {file && (
        <ImageCropModal
          isOpen
          imageFile={file}
          cropType={ImageType.PASS}
          onClose={() => setFile(null)}
          onCropComplete={upload}
        />
      )}
    </section>
  );
}
