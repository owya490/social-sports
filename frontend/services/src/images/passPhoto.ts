import { PASS_HEIGHT, PASS_WIDTH } from "@/interfaces/ImageTypes";
import imageCompression from "browser-image-compression";
import { getDownloadURL, getMetadata, ref, uploadBytes } from "firebase/storage";
import { storage } from "../firebase";

export type PassPhoto = { url: string; background: string; foreground: string };

const MIN_LUMINANCE_FOR_BLACK_TEXT = 0.6;

function palette(image: ImageBitmap) {
  const canvas = document.createElement("canvas");
  canvas.width = canvas.height = 48;
  const ctx = canvas.getContext("2d")!;
  ctx.drawImage(image, 0, 0, 48, 48);
  const pixels = ctx.getImageData(0, 0, 48, 48).data;
  // Group similar shades and average the most common group.
  const groups = new Map<number, number[]>();
  let main = [0, 0, 0, 0];
  for (let i = 0; i < pixels.length; i += 4) {
    const [r, g, b] = pixels.subarray(i, i + 3);
    const key = ((r >> 5) << 6) | ((g >> 5) << 3) | (b >> 5);
    const group = groups.get(key) ?? [0, 0, 0, 0];
    group[0] += r;
    group[1] += g;
    group[2] += b;
    group[3]++;
    groups.set(key, group);
    if (group[3] > main[3]) main = group;
  }
  const rgb = main.slice(0, 3).map((sum) => Math.round(sum / main[3]));
  const [r, g, b] = rgb.map((value) => {
    const c = value / 255;
    return c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  });
  const luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b;
  return {
    background: "#" + rgb.map((v) => v.toString(16).padStart(2, "0")).join(""),
    foreground: luminance >= MIN_LUMINANCE_FOR_BLACK_TEXT ? "#000000" : "#ffffff",
  };
}

export class PassPhotoTooLargeError extends Error {}

const MAX_POSTER_BYTES = 2_000_000;

async function compressPoster(png: Blob) {
  if (png.size < MAX_POSTER_BYTES) return png;

  // The wallet endpoint checks the exact dimensions. Use an indexed PNG instead of resizing.
  const compressed = await imageCompression(new File([png], "poster.png", { type: "image/png" }), {
    maxSizeMB: 1.9,
    alwaysKeepResolution: true,
    initialQuality: 256 / 4096,
    useWebWorker: true,
  });
  if (compressed.size >= MAX_POSTER_BYTES) throw new PassPhotoTooLargeError("Pass photo exceeds 2 MB");
  return compressed;
}

async function preparePhoto(file: File) {
  const image = await createImageBitmap(file);
  try {
    const canvas = document.createElement("canvas");
    canvas.width = PASS_WIDTH;
    canvas.height = PASS_HEIGHT;
    const ctx = canvas.getContext("2d")!;
    ctx.fillRect(0, 0, PASS_WIDTH, PASS_HEIGHT);
    ctx.drawImage(image, 0, 0, PASS_WIDTH, PASS_HEIGHT);
    const poster = await new Promise<Blob>((resolve, reject) =>
      canvas.toBlob((blob) => blob ? resolve(blob) : reject(new Error("Image export failed")), "image/png")
    );
    return { poster: await compressPoster(poster), ...palette(image) };
  } finally {
    image.close();
  }
}

const posterRef = (id: string) => ref(storage, `users/${id}/passes/poster.png`);

export type SavedPhoto = Omit<PassPhoto, "url"> & { source: Blob | string };

// The static Wallet URL must revalidate. Keep one preview per organiser in the browser.
async function previewSource(id: string, generation: string, poster?: Blob): Promise<Blob | string> {
  const target = posterRef(id);
  const download = async () => (await getDownloadURL(target)) + "&v=" + generation;
  try {
    const cache = await caches.open("pass-previews");
    const key = "/" + target.fullPath;
    if (!poster) {
      const saved = await cache.match(key);
      if (saved?.headers.get("X-Generation") === generation) return await saved.blob();
      const response = await fetch(await download());
      if (!response.ok) return response.url;
      poster = await response.blob();
    }
    await cache.put(key, new Response(poster, { headers: { "X-Generation": generation } }));
    return poster;
  } catch {
    // Storage can be unavailable or full in private browsing.
    return poster ?? download();
  }
}

export async function loadPhoto(id: string): Promise<SavedPhoto | null> {
  const target = posterRef(id);
  try {
    const { customMetadata, generation } = await getMetadata(target);
    return {
      source: await previewSource(id, generation),
      background: customMetadata?.background?.match(/^#[0-9a-f]{6}$/i)?.[0] ?? "#090909",
      foreground: customMetadata?.foreground === "#000000" ? "#000000" : "#ffffff",
    };
  } catch (error) {
    if ((error as { code?: string }).code === "storage/object-not-found") return null;
    throw error;
  }
}

export async function savePhoto(id: string, file: File): Promise<SavedPhoto> {
  const { poster, background, foreground } = await preparePhoto(file);
  const { metadata } = await uploadBytes(posterRef(id), poster, {
    contentType: "image/png",
    cacheControl: "no-cache",
    customMetadata: { background, foreground },
  });
  return { source: await previewSource(id, metadata.generation, poster), background, foreground };
}
