import { PASS_HEIGHT, PASS_WIDTH } from "@/interfaces/ImageTypes";
import { getDownloadURL, getMetadata, ref, uploadBytes } from "firebase/storage";
import { v4 as uuid } from "uuid";
import { storage } from "../firebase";

export type PassPhoto = { url: string; background: string; foreground: string };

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
    foreground: (luminance + 0.05) ** 2 > 0.0525 ? "#000000" : "#ffffff",
  };
}

function render(image: ImageBitmap, height: number, type: string) {
  const canvas = document.createElement("canvas");
  canvas.width = PASS_WIDTH;
  canvas.height = height;
  const ctx = canvas.getContext("2d")!;
  ctx.fillRect(0, 0, PASS_WIDTH, height);
  ctx.drawImage(image, 0, (height - PASS_HEIGHT) / 2, PASS_WIDTH, PASS_HEIGHT);
  return new Promise<Blob>((resolve, reject) =>
    canvas.toBlob((blob) => blob ? resolve(blob) : reject(new Error("Image export failed")), type, 0.94)
  );
}

export async function preparePhoto(file: File) {
  const image = await createImageBitmap(file);
  try {
    const poster = await render(image, PASS_HEIGHT, "image/png");
    const banner = await render(image, 420, "image/jpeg");
    return { poster, banner, ...palette(image) };
  } finally {
    image.close();
  }
}

const posterRef = (id: string) => ref(storage, `users/${id}/passes/poster.png`);

export async function loadPhoto(id: string): Promise<PassPhoto | null> {
  const target = posterRef(id);
  try {
    const { customMetadata, generation } = await getMetadata(target);
    return {
      url: (await getDownloadURL(target)) + "&v=" + generation,
      background: customMetadata?.background?.match(/^#[0-9a-f]{6}$/i)?.[0] ?? "#090909",
      foreground: customMetadata?.foreground === "#000000" ? "#000000" : "#ffffff",
    };
  } catch (error) {
    if ((error as { code?: string }).code === "storage/object-not-found") return null;
    throw error;
  }
}

export async function savePhoto(id: string, photo: Awaited<ReturnType<typeof preparePhoto>>) {
  // Keep previously issued Google tickets linked to their original banner.
  const banner = uuid();
  await uploadBytes(ref(storage, `users/${id}/passes/${banner}.jpg`), photo.banner);
  await uploadBytes(posterRef(id), photo.poster, {
    cacheControl: "no-cache",
    customMetadata: { banner, background: photo.background, foreground: photo.foreground },
  });
}
