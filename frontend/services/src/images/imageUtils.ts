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
}): { minWidth: number; minHeight: number } {
  if (displayWidth <= 0 || displayHeight <= 0 || naturalWidth <= 0 || naturalHeight <= 0 || aspect <= 0) {
    return { minWidth: 0, minHeight: 0 };
  }

  const maxCropWidth = Math.min(displayWidth, displayHeight * aspect);
  // Keep both dimensions large enough to grab, while staying resizable on small photos.
  const floorWidth = Math.min(aspect > 1 ? MIN_CROP_HANDLE_PX * aspect : MIN_CROP_HANDLE_PX, maxCropWidth * 0.5);
  const tooSmall = naturalWidth < minNaturalWidth || naturalHeight < minNaturalHeight;

  if (tooSmall) {
    return {
      minWidth: floorWidth,
      minHeight: floorWidth / aspect,
    };
  }

  const scaledMinWidth = minNaturalWidth * (displayWidth / naturalWidth);
  const minWidth = Math.min(Math.max(scaledMinWidth, floorWidth), maxCropWidth);
  return {
    minWidth,
    minHeight: minWidth / aspect,
  };
}
