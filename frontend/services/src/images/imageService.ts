import { SportConfig, SPORTS_CONFIG } from "@/config/SportsConfig";
import { DEFAULT_EVENT_IMAGE_URL } from "@/interfaces/ImageTypes";
import { UserId } from "@/interfaces/UserTypes";
import { Logger } from "@/observability/logger";
import type { Options } from "browser-image-compression";
import { getDownloadURL, getMetadata, listAll, ref, StorageReference, uploadBytes } from "firebase/storage";
import { v4 as uuidv4 } from "uuid";
import { storage } from "../firebase";

export interface AllImageData {
  image: string | undefined;
  thumbnail: string | undefined;
}

export const EVENT_THUMBNAIL_PATH = "/eventThumbnails";
export const EVENT_IMAGE_PATH = "/eventImages";
export const FORM_IMAGE_PATH = "/formImages";
export const PROFILE_PICTURE_PATH = "/profilepicture";

export const imageServiceLogger = new Logger("imageServiceLogger");

interface ImageMetadata {
  url: string;
  timeCreated: number;
}
/**
 * Helper function to fetch image URLs from a storage reference and sort by most recent
 */
async function fetchAndSortImageUrls(storageRef: StorageReference): Promise<string[]> {
  try {
    const res = await listAll(storageRef);

    // Fetch metadata and URLs for each item
    const itemsWithMetadata = await Promise.all(
      res.items.map(async (itemRef): Promise<ImageMetadata | null> => {
        try {
          const metadata = await getMetadata(itemRef);
          const url = await getDownloadURL(itemRef);
          return {
            url,
            timeCreated: new Date(metadata.timeCreated).getTime(),
          };
        } catch (error) {
          imageServiceLogger.error(`Error fetching metadata for image ${itemRef.fullPath} ${error}`);
          return null;
        }
      })
    );

    // Sort by most recent first
    const filteredItemsWithMetadata: ImageMetadata[] = itemsWithMetadata.filter(
      (item): item is ImageMetadata => item !== null
    );
    filteredItemsWithMetadata.sort((a: ImageMetadata, b: ImageMetadata) => b.timeCreated - a.timeCreated);

    return filteredItemsWithMetadata.map((item) => item.url);
  } catch (error) {
    imageServiceLogger.error(`Error fetching images ${error}`);
    return [];
  }
}

export async function getUsersEventThumbnailsUrls(userID: string): Promise<string[]> {
  const userRef = ref(storage, "users/" + userID + EVENT_THUMBNAIL_PATH);
  return await fetchAndSortImageUrls(userRef);
}

export async function getUsersEventImagesUrls(userID: string): Promise<string[]> {
  const userRef = ref(storage, "users/" + userID + EVENT_IMAGE_PATH);
  return await fetchAndSortImageUrls(userRef);
}

export async function getUsersFormImagesUrls(userId: UserId): Promise<string[]> {
  const userRef = ref(storage, "users/" + userId + FORM_IMAGE_PATH);
  return await fetchAndSortImageUrls(userRef);
}

export async function getUsersProfilePhotosUrls(userId: UserId): Promise<string[]> {
  const userRef = ref(storage, "users/" + userId + PROFILE_PICTURE_PATH);
  return await fetchAndSortImageUrls(userRef);
}

export function getThumbnailUrlsBySport(sport: string) {
  const sportConfig: SportConfig = SPORTS_CONFIG[sport];
  if (sportConfig) {
    return sportConfig.defaultThumbnailUrl;
  }
  return "https://firebasestorage.googleapis.com/v0/b/socialsports-44162.appspot.com/o/users%2Fgeneric%2FeventThumbnails%2Fthumbnail-default.jpg?alt=media&token=f58676d3-98b5-47c1-84ef-77dc38ed320e";
}

export function getImageAndThumbnailUrlsWithDefaults(formData: AllImageData & { sport: string }) {
  // If the image field is undefined, it will stay as this default image.
  let imageUrl =
    DEFAULT_EVENT_IMAGE_URL;
  // Otherwise if its a string, which means it is already uploaded, reuse the same imageUrl
  if (formData.image !== undefined && typeof formData.image === "string") {
    imageUrl = formData.image;
  }

  let thumbnailUrl = getThumbnailUrlsBySport(formData.sport);

  // Otherwise if its a string, which means it is already uploaded, reuse the same imageUrl
  if (formData.thumbnail !== undefined && typeof formData.thumbnail === "string") {
    thumbnailUrl = formData.thumbnail;
  }

  return [imageUrl, thumbnailUrl];
}

export async function uploadEventThumbnail(userId: UserId, file: File): Promise<string> {
  return await uploadUserImage(userId, EVENT_THUMBNAIL_PATH, file);
}

export async function uploadEventImage(userId: UserId, file: File): Promise<string> {
  return await uploadUserImage(userId, EVENT_IMAGE_PATH, file);
}

export async function uploadFormImage(userId: UserId, file: File): Promise<string> {
  return await uploadUserImage(userId, FORM_IMAGE_PATH, file);
}

export async function getEventImageLocation(eventID: string): Promise<string[]> {
  const eventRef = ref(storage, "events/" + eventID);
  const itemArray: string[] = [];

  try {
    const res = await listAll(eventRef);
    res.items.forEach((itemRef) => {
      itemArray.push(itemRef.fullPath);
    });
    return itemArray;
  } catch (error) {
    imageServiceLogger.error(`Error fetching images ${error}`);
    return [];
  }
}

export async function getEventImageUrls(eventID: string): Promise<string[]> {
  const eventRef = ref(storage, "events/" + eventID);
  return await fetchAndSortImageUrls(eventRef);
}

export async function uploadProfilePhoto(userID: string, file: File): Promise<string> {
  const imagePath = `users/${userID}${PROFILE_PICTURE_PATH}/${generateImageId()}`;
  const imageRef = ref(storage, imagePath);
  const url = await uploadImage(imageRef, file);

  return url;
}

export async function uploadUserImage(userID: string, path: string, file: File): Promise<string> {
  const imagePath = `users/${userID}${path}/${generateImageId()}`;
  const imageRef = ref(storage, imagePath);
  const url = await uploadImage(imageRef, file);

  return url;
}

// Every upload gets a unique path from generateImageId() and is never overwritten, so browsers
// and shared caches can keep it indefinitely. Without this, Firebase serves
// `private, max-age=0` and each view re-requests the image, costing storage bandwidth.
export const IMAGE_CACHE_CONTROL = "public, max-age=31536000, immutable";

const TARGET_SIZE_MB = 2;

export async function compressImageForUpload(file: File, options: Pick<Options, "alwaysKeepResolution" | "initialQuality"> = {}) {
  if (file.size < TARGET_SIZE_MB * 1024 * 1024) return file;

  const { default: imageCompression } = await import("browser-image-compression");
  return imageCompression(file, { maxSizeMB: TARGET_SIZE_MB, useWebWorker: true, ...options });
}

async function uploadImage(imageRef: StorageReference, file: File): Promise<string> {
  try {
    const compressed = await compressImageForUpload(file);
    await uploadBytes(imageRef, compressed, { cacheControl: IMAGE_CACHE_CONTROL });

    // Get the download URL of the uploaded file
    const url = await getDownloadURL(imageRef);

    return url;
  } catch (error) {
    imageServiceLogger.error(`Error uploading image ${error}`);
    throw error; // Re-throw the error so the caller can handle it
  }
}

function generateImageId(): string {
  const timestamp = Date.now(); // To ensure unique filenames
  const uuid = uuidv4();

  return `${uuid}_${timestamp}`;
}
