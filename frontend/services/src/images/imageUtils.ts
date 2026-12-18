import { centerCrop, convertToPixelCrop, makeAspectCrop, PercentCrop } from "react-image-crop";
import { ImageConfig, ImageOrientation, ImageType } from "../../../interfaces/ImageTypes";

export const determineOrientation = (img: HTMLImageElement): ImageOrientation => {
  return img.naturalWidth > img.naturalHeight ? ImageOrientation.LANDSCAPE : ImageOrientation.PORTRAIT;
};

export const isLandscape = (orientation: ImageOrientation): boolean => {
  return orientation === ImageOrientation.LANDSCAPE;
};

export const switchOrientation = (orientation: ImageOrientation): ImageOrientation => {
  return orientation === ImageOrientation.LANDSCAPE ? ImageOrientation.PORTRAIT : ImageOrientation.LANDSCAPE;
};

export const switchableOrientations = (imageType: ImageType): boolean => {
  return ImageConfig[imageType].allowedOrientations.length > 1;
};

const MIN_CROP_HANDLE_PX = 40;

export function getMinCropDimensions({
  displayWidth,
  displayHeight,
  naturalWidth,
  naturalHeight,
  aspect,
  minNaturalWidth,
  minNaturalHeight,
}: {
  displayWidth: number;
  displayHeight: number;
  naturalWidth: number;
  naturalHeight: number;
  aspect: number;
  minNaturalWidth: number;
  minNaturalHeight: number;
}) {
  if (displayWidth <= 0 || displayHeight <= 0 || naturalWidth <= 0 || naturalHeight <= 0 || aspect <= 0) {
    return { minWidth: 0, minHeight: 0, tooSmall: false };
  }

  const maxCropWidth = Math.min(displayWidth, displayHeight * aspect);
  // Keep both dimensions large enough to grab, while staying resizable on small photos.
  const floorWidth = Math.min(MIN_CROP_HANDLE_PX * Math.max(1, aspect), maxCropWidth / 2);
  const requiredWidth = Math.max(minNaturalWidth, minNaturalHeight * aspect);
  const tooSmall = naturalWidth < requiredWidth || naturalHeight < requiredWidth / aspect;
  const scaledWidth = requiredWidth * (displayWidth / naturalWidth);
  const minWidth = tooSmall ? floorWidth : Math.min(Math.max(scaledWidth, floorWidth), maxCropWidth);

  return { minWidth, minHeight: minWidth / aspect, tooSmall };
}

export function getInitialCrop(
  image: Pick<HTMLImageElement, "naturalWidth" | "naturalHeight">,
  aspect: number,
  minWidthPercent: number,
  isMobile: boolean
) {
  const { naturalWidth, naturalHeight } = image;
  const width = Math.max(isMobile ? 80 : 90, minWidthPercent);
  return centerCrop(
    makeAspectCrop({ unit: "%", width }, aspect, naturalWidth, naturalHeight),
    naturalWidth,
    naturalHeight
  );
}

export function drawCrop(canvas: HTMLCanvasElement, image: HTMLImageElement, selection: PercentCrop) {
  const ctx = canvas.getContext("2d");

  if (!ctx) {
    throw new Error("No 2d context");
  }

  // The display can resize between selection and export.
  const { x, y, width, height } = convertToPixelCrop(selection, image.naturalWidth, image.naturalHeight);
  canvas.width = Math.max(1, Math.round(width));
  canvas.height = Math.max(1, Math.round(height));
  ctx.drawImage(image, x, y, width, height, 0, 0, canvas.width, canvas.height);
}
