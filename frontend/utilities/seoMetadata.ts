import type { Metadata } from "next";

export const SITE_URL = "https://www.sportshub.net.au";

export const DEFAULT_OG_IMAGE = {
  url: `${SITE_URL}/images/logo.png`,
  width: 300,
  height: 243,
  alt: "SPORTSHUB Logo",
};

interface PublicPageMetadataOptions {
  title: string;
  description: string;
  path: string;
}

/** Builds consistent Next.js page metadata so child routes keep Open Graph and Twitter defaults. */
export function buildPublicPageMetadata({ title, description, path }: PublicPageMetadataOptions): Metadata {
  const canonicalUrl = path === "/" ? `${SITE_URL}/` : `${SITE_URL}${path}`;
  return {
    title,
    description,
    alternates: {
      canonical: path,
    },
    openGraph: {
      title,
      description,
      url: canonicalUrl,
      siteName: "SPORTSHUB",
      images: [DEFAULT_OG_IMAGE],
      type: "website",
    },
    twitter: {
      card: "summary_large_image",
      title,
      description,
      images: [DEFAULT_OG_IMAGE.url],
    },
  };
}
