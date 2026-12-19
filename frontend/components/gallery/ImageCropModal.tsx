"use client";
import { InvertedHighlightButton } from "@/components/elements/HighlightButton";
import { LoadingSpinner } from "@/components/loading/LoadingSpinner";
import { ImageConfig, ImageOrientation, ImageType } from "@/interfaces/ImageTypes";
import {
  drawCrop,
  getInitialCrop,
  getMinCropDimensions,
  switchableOrientations,
  switchOrientation,
} from "@/services/src/images/imageUtils";
import { ArrowPathIcon } from "@heroicons/react/24/outline";
import { useCallback, useEffect, useRef, useState } from "react";
import ReactCrop, { PercentCrop } from "react-image-crop";
import "react-image-crop/dist/ReactCrop.css";

interface ImageCropModalProps {
  isOpen: boolean;
  onClose: () => void;
  onCropComplete: (croppedFile: File) => void;
  imageFile: File;
  cropType: ImageType;
}

function readImageSize(img: HTMLImageElement) {
  const rect = img.getBoundingClientRect();
  return {
    width: rect.width || img.width,
    height: rect.height || img.height,
    naturalWidth: img.naturalWidth,
    naturalHeight: img.naturalHeight,
  };
}

export const ImageCropModal = ({ isOpen, onClose, onCropComplete, imageFile, cropType }: ImageCropModalProps) => {
  const [crop, setCrop] = useState<PercentCrop>();
  const hasValidCrop = !!crop && crop.width > 0 && crop.height > 0;
  const [isProcessing, setIsProcessing] = useState(false);
  const imgRef = useRef<HTMLImageElement>(null);
  const [imageSrc, setImageSrc] = useState<string>("");
  const [orientation, setOrientation] = useState<ImageOrientation>(ImageOrientation.LANDSCAPE);
  const [isMobile, setIsMobile] = useState(false);
  const [imageSize, setImageSize] = useState<ReturnType<typeof readImageSize>>();
  const config = ImageConfig[cropType];
  const orientationConfig = config.orientationConfigs[orientation];
  const currentAspectRatio = orientationConfig?.aspectRatio ?? config.defaultAspectRatio;

  function cropLimits(size: ReturnType<typeof readImageSize>, direction: ImageOrientation) {
    const settings = config.orientationConfigs[direction];
    return getMinCropDimensions({
      displayWidth: size.width,
      displayHeight: size.height,
      naturalWidth: size.naturalWidth,
      naturalHeight: size.naturalHeight,
      aspect: settings?.aspectRatio ?? config.defaultAspectRatio,
      minNaturalWidth: settings?.minCropWidth ?? 200,
      minNaturalHeight: settings?.minCropHeight ?? 200,
    });
  }

  // Detect if device is mobile
  useEffect(() => {
    const checkMobile = () => {
      setIsMobile(window.innerWidth <= 768);
    };
    checkMobile();
    window.addEventListener("resize", checkMobile);
    return () => window.removeEventListener("resize", checkMobile);
  }, []);

  // Keep imageSize synced with the rendered <img> box so minWidth/minHeight never exceed it
  // after layout shifts (such as the minimum-size alert) or viewport resizes.
  useEffect(() => {
    const img = imgRef.current;
    if (!isOpen || !imageSrc || !img || typeof ResizeObserver === "undefined") return;

    const syncSize = () => {
      const next = readImageSize(img);
      if (next.width <= 0 || next.height <= 0 || next.naturalWidth <= 0 || next.naturalHeight <= 0) return;
      setImageSize((prev) =>
        prev &&
        prev.width === next.width &&
        prev.height === next.height &&
        prev.naturalWidth === next.naturalWidth &&
        prev.naturalHeight === next.naturalHeight
          ? prev
          : next
      );
    };

    const observer = new ResizeObserver(syncSize);
    observer.observe(img);
    return () => observer.disconnect();
  }, [isOpen, imageSrc]);

  function initializeCrop(image: HTMLImageElement, direction: ImageOrientation) {
    const size = readImageSize(image);
    if (!size.width || !size.height || !size.naturalWidth || !size.naturalHeight) return;
    const aspect = config.orientationConfigs[direction]?.aspectRatio ?? config.defaultAspectRatio;
    const { minWidth } = cropLimits(size, direction);
    setImageSize(size);
    setOrientation(direction);
    setCrop(getInitialCrop(size, aspect, (minWidth / size.width) * 100, isMobile));
  }

  // Reset state when modal opens/closes
  useEffect(() => {
    setImageSrc("");
    setCrop(undefined);
    setImageSize(undefined);
    setIsProcessing(false);
    setOrientation(config.allowedOrientations[0]);
    if (!isOpen || !imageFile) return;

    const reader = new FileReader();
    reader.onload = () => setImageSrc(reader.result as string);
    reader.readAsDataURL(imageFile);
    return () => reader.abort();
  }, [imageFile, isOpen, config]);

  const getCroppedImg = useCallback(
    (image: HTMLImageElement, selection: PercentCrop): Promise<File> => {
      const canvas = document.createElement("canvas");
      drawCrop(canvas, image, selection);

      return new Promise((resolve, reject) => {
        // Use quality 1.0 to maintain maximum image quality
        canvas.toBlob(
          (blob) => {
            if (!blob) {
              return reject(new Error("Canvas is empty"));
            }
            const file = new File([blob], imageFile.name, {
              type: imageFile.type,
              lastModified: Date.now(),
            });
            resolve(file);
          },
          imageFile.type,
          1.0
        );
      });
    },
    [imageFile]
  );

  const toggleOrientation = () => {
    if (imgRef.current) initializeCrop(imgRef.current, switchOrientation(orientation));
  };

  const handleCropAccept = async () => {
    if (!hasValidCrop || !imgRef.current) {
      alert("Please select a crop area before proceeding.");
      return;
    }

    setIsProcessing(true);
    try {
      const croppedFile = await getCroppedImg(imgRef.current, crop);
      onCropComplete(croppedFile);
      onClose();
    } catch (error) {
      console.error("Error cropping image:", error);
      alert("Error processing the cropped image. Please try again.");
    } finally {
      setIsProcessing(false);
    }
  };

  if (!isOpen) return null;

  const limits = imageSize && cropLimits(imageSize, orientation);

  return (
    <div className="fixed inset-0 bg-black bg-opacity-50 flex items-center justify-center z-50 p-2 sm:p-4">
      <div className="bg-white rounded-lg p-3 sm:p-6 max-w-4xl w-full max-h-[95vh] sm:max-h-[90vh] flex flex-col">
        <div className="flex justify-between items-center mb-2 sm:mb-4 flex-shrink-0">
          <h2 className="text-lg sm:text-xl font-semibold text-core-text">
            Crop{" "}
            {config.displayName} ({orientationConfig?.aspectText ?? config.aspectText})
          </h2>
          <button
            onClick={onClose}
            className="text-gray-500 hover:text-gray-700 text-2xl font-bold"
            disabled={isProcessing}
          >
            ×
          </button>
        </div>

        {imageSrc && (
          <div className="mb-2 sm:mb-4 flex-1 min-h-0">
            <div className="bg-gray-50 p-2 sm:p-4 rounded-lg border border-gray-200 h-full flex flex-col">
              <div className="mb-2 sm:mb-3 flex-shrink-0 flex flex-col sm:flex-row justify-between items-start sm:items-center gap-2">
                <p className="text-xs sm:text-sm text-gray-600">
                  Drag the corners to adjust the crop area. The aspect ratio is locked to{" "}
                  {orientationConfig?.aspectText ?? config.aspectText}.
                </p>
                {switchableOrientations(cropType) && (
                  <button
                    onClick={toggleOrientation}
                    className="flex items-center gap-2 px-3 py-1 text-sm bg-blue-100 hover:bg-blue-200 text-blue-700 rounded-md transition-colors whitespace-nowrap"
                    disabled={isProcessing}
                  >
                    <ArrowPathIcon className="w-4 h-4" />
                    Rotate
                  </button>
                )}
              </div>
              {limits?.tooSmall && orientationConfig ? (
                <p role="alert" className="mb-2 text-xs sm:text-sm text-danger">
                  We recommend at least {orientationConfig.minCropWidth}×{orientationConfig.minCropHeight} pixels. Smaller
                  images may look blurry.
                </p>
              ) : null}
              <div className="flex-1 min-h-0 flex items-center justify-center overflow-hidden">
                <ReactCrop
                  crop={crop}
                  onChange={(_, percentCrop) => setCrop(percentCrop)}
                  aspect={currentAspectRatio}
                  locked={false}
                  minWidth={limits?.minWidth}
                  minHeight={limits?.minHeight}
                  keepSelection={true}
                  ruleOfThirds={true}
                  circularCrop={false}
                  className="max-h-full"
                  style={{ touchAction: "none" }}
                >
                  <img
                    ref={imgRef}
                    alt="Crop preview"
                    src={imageSrc}
                    onLoad={(event) => initializeCrop(event.currentTarget, orientation)}
                    className="max-w-full max-h-full object-contain"
                    style={{
                      userSelect: "none",
                      maxHeight: isMobile ? "calc(95vh - 200px)" : "calc(90vh - 240px)",
                      touchAction: "none", // Prevent default touch behaviors
                    }}
                    draggable={false}
                  />
                </ReactCrop>
              </div>
            </div>
          </div>
        )}

        <div className="flex justify-end space-x-2 sm:space-x-4 flex-shrink-0">
          <button
            onClick={onClose}
            className="px-3 sm:px-4 py-2 text-sm sm:text-base text-gray-600 border border-gray-300 rounded-md hover:bg-gray-50 transition-colors"
            disabled={isProcessing}
          >
            Cancel
          </button>
          <InvertedHighlightButton
            text={isProcessing ? "Processing..." : cropType === ImageType.PASS ? "Preview passes" : "Upload Image"}
            onClick={handleCropAccept}
            disabled={!hasValidCrop || isProcessing}
          />
        </div>

        {isProcessing && (
          <div className="flex justify-center mt-4">
            <LoadingSpinner />
          </div>
        )}
      </div>
    </div>
  );
};
