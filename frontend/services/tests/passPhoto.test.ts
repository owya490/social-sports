import imageCompression from "browser-image-compression";
import { getDownloadURL, getMetadata, ref, uploadBytes } from "firebase/storage";
import { loadPhoto, savePhoto } from "../src/images/passPhoto";

jest.mock("@/config/SportsConfig", () => ({ SPORTS_CONFIG: {} }));
jest.mock("../src/firebase", () => ({ storage: {} }));
jest.mock("browser-image-compression", () => jest.fn());
jest.mock("firebase/storage", () => ({
  ref: jest.fn((_, fullPath) => ({ fullPath })),
  getDownloadURL: jest.fn(),
  getMetadata: jest.fn(),
  uploadBytes: jest.fn(),
}));

const path = "users/owner/passes/poster.png";
const file = new File(["photo"], "photo.jpg");
const cache = { match: jest.fn(), put: jest.fn() };
const close = jest.fn();
const drawImage = jest.fn();
let png: Blob;
let pixels: Uint8ClampedArray;

beforeEach(() => {
  jest.clearAllMocks();
  png = new Blob(["poster"]);
  pixels = new Uint8ClampedArray([255, 255, 255, 255]);
  Object.assign(globalThis, {
    caches: { open: jest.fn().mockResolvedValue(cache) },
    createImageBitmap: jest.fn().mockResolvedValue({ close }),
    document: {
      createElement: () => ({
        getContext: () => ({ drawImage, fillRect: jest.fn(), getImageData: () => ({ data: pixels }) }),
        toBlob: (callback: BlobCallback) => callback(png),
      }),
    },
  });
  (uploadBytes as jest.Mock).mockResolvedValue({ metadata: { generation: "2" } });
});

it.each([
  [255, "#ffffff", "#000000"],
  [0, "#000000", "#ffffff"],
])("uploads a PNG with contrasting colours for shade %i", async (shade, background, foreground) => {
  pixels = new Uint8ClampedArray([shade, shade, shade, 255]);
  const result = await savePhoto("owner", file);
  expect(result).toMatchObject({ background, foreground });
  expect(result.source).toBeInstanceOf(File);
  expect(await (result.source as Blob).text()).toBe("poster");
  expect(ref).toHaveBeenCalledWith(expect.anything(), path);
  expect(drawImage).toHaveBeenCalledWith(expect.anything(), 0, 0, 1080, 1350);
  expect(uploadBytes).toHaveBeenCalledWith({ fullPath: path }, result.source, {
    contentType: "image/png",
    cacheControl: "no-cache",
    customMetadata: { background, foreground },
  });
  expect(imageCompression).not.toHaveBeenCalled();
  expect(cache.put.mock.calls[0][1].headers.get("X-Generation")).toBe("2");
  expect(close).toHaveBeenCalled();
});

it("keeps the poster dimensions and uploads the compressed PNG even if it stays above 2 MB", async () => {
  png = new Blob([new Uint8Array(2 * 1024 * 1024)]);
  const compressed = new File([png], "poster.png", { type: "image/png" });
  jest.mocked(imageCompression).mockResolvedValueOnce(compressed);
  await expect(savePhoto("owner", file)).resolves.toMatchObject({ source: compressed });
  expect(imageCompression).toHaveBeenCalledWith(
    expect.any(File),
    expect.objectContaining({ maxSizeMB: 2, alwaysKeepResolution: true, initialQuality: 256 / 4096, useWebWorker: true })
  );
  expect(uploadBytes).toHaveBeenCalledWith({ fullPath: path }, compressed, {
    contentType: "image/png",
    cacheControl: "no-cache",
    customMetadata: { background: "#ffffff", foreground: "#000000" },
  });
  expect(close).toHaveBeenCalled();
});

it("uses the cached preview for the current generation", async () => {
  const customMetadata = { background: "#eeeeee", foreground: "#000000" };
  (getMetadata as jest.Mock).mockResolvedValueOnce({ generation: "2", customMetadata });
  cache.match.mockResolvedValueOnce(new Response(png, { headers: { "X-Generation": "2" } }));
  const result = await loadPhoto("owner");
  expect(result).toMatchObject(customMetadata);
  expect(await (result?.source as Blob).text()).toBe("poster");
  expect(getDownloadURL).not.toHaveBeenCalled();
});

it("distinguishes a missing poster from a read error", async () => {
  (getMetadata as jest.Mock).mockRejectedValueOnce({ code: "storage/object-not-found" }).mockRejectedValueOnce(new Error("Denied"));
  await expect(loadPhoto("owner")).resolves.toBeNull();
  await expect(loadPhoto("owner")).rejects.toThrow("Denied");
});

it("keeps the current preview if the replacement upload fails", async () => {
  (uploadBytes as jest.Mock).mockRejectedValueOnce(new Error("Upload failed"));
  await expect(savePhoto("owner", file)).rejects.toThrow("Upload failed");
  expect(cache.put).not.toHaveBeenCalled();
});

it("replaces the photo at the same path and updates the cached version", async () => {
  (uploadBytes as jest.Mock).mockResolvedValueOnce({ metadata: { generation: "1" } });
  await savePhoto("owner", file);
  png = new Blob(["replacement"]);
  await savePhoto("owner", file);
  expect(jest.mocked(uploadBytes).mock.calls.map(([target]) => target.fullPath)).toEqual([path, path]);
  const [key, response] = cache.put.mock.calls[1];
  expect(key).toBe("/" + path);
  expect(response.headers.get("X-Generation")).toBe("2");
  expect(await response.text()).toBe("replacement");
});
