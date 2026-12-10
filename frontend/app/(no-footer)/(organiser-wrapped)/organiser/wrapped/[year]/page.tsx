"use client";

import { BackButton } from "@/components/organiser/wrapped/BackButton";
import { ProgressIndicator } from "@/components/organiser/wrapped/ProgressIndicator";
import { ShareSection } from "@/components/organiser/wrapped/sections/ShareSection";
import { WrappedSlideshow } from "@/components/organiser/wrapped/slideshow/WrappedSlideshow";
import { WrappedContent } from "@/components/organiser/wrapped/WrappedContent";
import { WrappedError } from "@/components/organiser/wrapped/WrappedError";
import { WrappedLoading } from "@/components/organiser/wrapped/WrappedLoading";
import { useUser } from "@/components/utility/UserContext";
import { SportshubWrapped } from "@/interfaces/WrappedTypes";
import { Logger } from "@/observability/logger";
import { getWrappedData } from "@/services/src/wrapped/wrappedServices";
import { parseWrappedYear, usesWrappedSlideshow } from "@/services/src/wrapped/wrappedUtils";
import { useParams } from "next/navigation";
import { useEffect, useState } from "react";

const LEGACY_MIN_LOADING_TIME_MS = 10000;
const SLIDESHOW_MIN_LOADING_TIME_MS = 3500;

const wrappedPageLogger = new Logger("wrappedPageLogger");

export default function WrappedPage() {
  const params = useParams<{ year: string }>();
  const year = parseWrappedYear(params?.year);

  if (year === null) {
    return (
      <WrappedError
        message="Invalid wrapped year."
        linkHref="/organiser/v2/dashboard"
        linkText="Return to Dashboard"
        className="-mt-[var(--navbar-height)]"
      />
    );
  }

  return <WrappedPageContent key={year} year={year} />;
}

function WrappedPageContent({ year }: { year: number }) {
  const { user } = useUser();
  const [isLoading, setIsLoading] = useState(true);
  const [data, setData] = useState<SportshubWrapped | null>(null);
  const [error, setError] = useState<string | null>(null);
  const isSlideshow = usesWrappedSlideshow(year);

  useEffect(() => {
    if (!user.userId) {
      return;
    }

    let cancelled = false;
    let loadingTimeout: ReturnType<typeof setTimeout> | undefined;
    const minLoadingTimeMs = isSlideshow ? SLIDESHOW_MIN_LOADING_TIME_MS : LEGACY_MIN_LOADING_TIME_MS;

    const fetchWrappedData = async () => {
      const startTime = Date.now();

      try {
        wrappedPageLogger.info(`Fetching wrapped data for user: ${user.userId}, year: ${year}`);
        const wrappedData = await getWrappedData(user.userId, year);
        if (!cancelled) {
          setData(wrappedData);
          wrappedPageLogger.info(`Successfully fetched wrapped data for user: ${user.userId}, year: ${year}`);
        }
      } catch (err) {
        if (!cancelled) {
          wrappedPageLogger.error(`Failed to fetch wrapped data: ${err}`);
          setError("Failed to load your wrapped data. Please try again later.");
        }
      } finally {
        if (!cancelled) {
          const elapsed = Date.now() - startTime;
          const remainingTime = Math.max(0, minLoadingTimeMs - elapsed);

          loadingTimeout = setTimeout(() => {
            if (!cancelled) {
              setIsLoading(false);
            }
          }, remainingTime);
        }
      }
    };

    fetchWrappedData();

    return () => {
      cancelled = true;
      if (loadingTimeout) {
        clearTimeout(loadingTimeout);
      }
    };
  }, [user.userId, year, isSlideshow]);

  if (isLoading) {
    return <WrappedLoading year={year} />;
  }

  if (error || !data) {
    return (
      <WrappedError
        message={error || "Failed to load your wrapped data. Please try again later."}
        linkHref="/organiser/v2/dashboard"
        linkText="Return to Dashboard"
        className="-mt-[var(--navbar-height)]"
      />
    );
  }

  if (isSlideshow) {
    return (
      <WrappedSlideshow
        data={data}
        year={year}
        mode="private"
        username={user.username}
        className="-mt-[var(--navbar-height)]"
      />
    );
  }

  return (
    <WrappedContent
      data={data}
      year={year}
      className="-mt-[var(--navbar-height)]"
      headerElements={
        <>
          <BackButton />
          <ProgressIndicator />
        </>
      }
      footerSection={
        <ShareSection
          organiserName={data.organiserName || "Organiser"}
          year={data.year || year}
          wrappedId={data.wrappedId || ""}
        />
      }
    />
  );
}
