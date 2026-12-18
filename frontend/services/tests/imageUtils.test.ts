import { containCrop, convertToPixelCrop } from "react-image-crop";
import { drawCrop, getInitialCrop, getMinCropDimensions } from "../src/images/imageUtils";

describe("getMinCropDimensions", () => {
  it("keeps small thumbnails resizable and square inside a 184x260 photo", () => {
    const { minWidth, minHeight } = getMinCropDimensions({
      displayWidth: 184,
      displayHeight: 260,
      naturalWidth: 184,
      naturalHeight: 260,
      aspect: 1,
      minNaturalWidth: 300,
      minNaturalHeight: 300,
    });

    expect(minWidth).toBe(40);
    expect(minHeight).toBe(40);
    expect(minWidth).toBeLessThan(184);

    // Verify react-image-crop allows shrinking below full width while preserving 1:1.
    const shrunk = containCrop(
      { unit: "px", x: 10, y: 40, width: 100, height: 100 },
      1,
      "se",
      184,
      260,
      minWidth,
      minHeight
    );
    expect(shrunk.width).toBeCloseTo(100);
    expect(shrunk.height).toBeCloseTo(100);
  });

  it("keeps tiny photos resizable without exceeding half of the max crop", () => {
    const { minWidth, minHeight } = getMinCropDimensions({
      displayWidth: 60,
      displayHeight: 60,
      naturalWidth: 60,
      naturalHeight: 60,
      aspect: 1,
      minNaturalWidth: 300,
      minNaturalHeight: 300,
    });

    expect(minWidth).toBe(30);
    expect(minHeight).toBe(30);
  });

  it("scales the natural minimum to CSS pixels for large photos scaled down to fit", () => {
    const { minWidth, minHeight } = getMinCropDimensions({
      displayWidth: 150,
      displayHeight: 500,
      naturalWidth: 600,
      naturalHeight: 2000,
      aspect: 1,
      minNaturalWidth: 300,
      minNaturalHeight: 300,
    });

    // 300 natural px at 0.25 display scale is 75 CSS px (resizable up to 150 CSS px).
    expect(minWidth).toBe(75);
    expect(minHeight).toBe(75);
  });

  it("applies a handle floor when very large photos scale the minimum below 40 CSS px", () => {
    const { minWidth, minHeight } = getMinCropDimensions({
      displayWidth: 600,
      displayHeight: 450,
      naturalWidth: 8000,
      naturalHeight: 6000,
      aspect: 1,
      minNaturalWidth: 300,
      minNaturalHeight: 300,
    });

    expect(minWidth).toBe(40);
    expect(minHeight).toBe(40);
  });

  it.each([
    ["16:9 event image", 184, 260, 16 / 9, 320, 180],
    ["16:9 wide short image", 260, 100, 16 / 9, 320, 180],
    ["5:4 form landscape", 184, 260, 5 / 4, 400, 320],
    ["4:5 form portrait", 184, 260, 4 / 5, 320, 400],
  ])("preserves aspect ratio in react-image-crop for %s", (_label, w, h, aspect, minNatW, minNatH) => {
    const { minWidth, minHeight } = getMinCropDimensions({
      displayWidth: w,
      displayHeight: h,
      naturalWidth: w,
      naturalHeight: h,
      aspect,
      minNaturalWidth: minNatW,
      minNaturalHeight: minNatH,
    });

    expect(minWidth / minHeight).toBeCloseTo(aspect, 5);
    expect(minWidth).toBeLessThanOrEqual(w);
    expect(minHeight).toBeLessThanOrEqual(h);

    const contained = containCrop(
      { unit: "px", x: 0, y: 0, width: 10, height: 10 },
      aspect,
      "se",
      w,
      h,
      minWidth,
      minHeight
    );
    expect(contained.width / contained.height).toBeCloseTo(aspect, 3);
    expect(contained.width).toBeLessThanOrEqual(w + 0.001);
    expect(contained.height).toBeLessThanOrEqual(h + 0.001);
  });

  it("returns zeros when dimensions are not yet measured", () => {
    expect(
      getMinCropDimensions({
        displayWidth: 0,
        displayHeight: 0,
        naturalWidth: 184,
        naturalHeight: 260,
        aspect: 1,
        minNaturalWidth: 300,
        minNaturalHeight: 300,
      })
    ).toEqual({ minWidth: 0, minHeight: 0, tooSmall: false });
  });
});

describe("default crop", () => {
  it.each([
    [300, 300, 1],
    [320, 180, 16 / 9],
    [400, 320, 5 / 4],
    [320, 400, 4 / 5],
  ])("uses the full %dx%d image at the minimum size", (naturalWidth, naturalHeight, aspect) => {
    const size = { naturalWidth, naturalHeight };
    const displayWidth = naturalWidth / 2;
    const limits = getMinCropDimensions({
      ...size,
      displayWidth,
      displayHeight: naturalHeight / 2,
      aspect,
      minNaturalWidth: naturalWidth,
      minNaturalHeight: naturalHeight,
    });
    expect(limits.tooSmall).toBe(false);
    for (const mobile of [true, false]) {
      const crop = getInitialCrop(size, aspect, (limits.minWidth / displayWidth) * 100, mobile);
      const pixels = convertToPixelCrop(crop, naturalWidth, naturalHeight);
      expect(pixels.width).toBeCloseTo(naturalWidth);
      expect(pixels.height).toBeCloseTo(naturalHeight);
    }
  });

  it("warns about a small thumbnail and still permits a centered square crop", () => {
    const size = { naturalWidth: 184, naturalHeight: 260 };
    const limits = getMinCropDimensions({
      ...size,
      displayWidth: 184,
      displayHeight: 260,
      aspect: 1,
      minNaturalWidth: 300,
      minNaturalHeight: 300,
    });
    expect(limits.tooSmall).toBe(true);
    const crop = getInitialCrop(size, 1, (limits.minWidth / 184) * 100, false);
    const pixels = convertToPixelCrop(crop, 184, 260);
    expect(pixels.width).toBeCloseTo(165.6);
    expect(pixels.height).toBeCloseTo(pixels.width);
    expect(pixels.y).toBeCloseTo((260 - pixels.height) / 2);
  });
});

it("exports the same source region after the preview resizes", () => {
  const drawImage = jest.fn();
  const canvas = { getContext: () => ({ drawImage }) } as unknown as HTMLCanvasElement;
  const image = { naturalWidth: 1200, naturalHeight: 1200, width: 600, height: 600 } as HTMLImageElement;
  const crop = getInitialCrop(image, 1, 25, false);
  drawCrop(canvas, image, crop);
  image.width = image.height = 300;
  drawCrop(canvas, image, crop);

  expect(canvas.width).toBe(1080);
  expect(canvas.height).toBe(1080);
  expect(drawImage).toHaveBeenCalledWith(image, 60, 60, 1080, 1080, 0, 0, 1080, 1080);
  expect(drawImage.mock.calls[1]).toEqual(drawImage.mock.calls[0]);
});
