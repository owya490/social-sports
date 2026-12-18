"use client";

import { BackButton } from "@/components/organiser/wrapped/BackButton";
import { ProgressIndicator } from "@/components/organiser/wrapped/ProgressIndicator";
import { ShareSection } from "@/components/organiser/wrapped/sections/ShareSection";
import { WrappedContent } from "@/components/organiser/wrapped/WrappedContent";
import { WrappedError } from "@/components/organiser/wrapped/WrappedError";
import { WrappedLoading } from "@/components/organiser/wrapped/WrappedLoading";
import { useUser } from "@/components/utility/UserContext";
import { SportshubWrapped } from "@/interfaces/WrappedTypes";
import { Logger } from "@/observability/logger";
import { getWrappedData } from "@/services/src/wrapped/wrappedServices";
import { useEffect, useState } from "react";

const WRAPPED_YEAR = 2025;
const MIN_LOADING_TIME_MS = 10000;

const wrappedPageLogger = new Logger("wrappedPageLogger");

export default function Wrapped2025Page() {
  const { user } = useUser();
  const [isLoading, setIsLoading] = useState(true);
  const [data, setData] = useState<SportshubWrapped | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!user.userId) {
      return;
    }

    let cancelled = false;
    let loadingTimeout: ReturnType<typeof setTimeout> | undefined;

    const fetchWrappedData = async () => {
      const startTime = Date.now();

      try {
        wrappedPageLogger.info(`Fetching wrapped data for user: ${user.userId}, year: ${WRAPPED_YEAR}`);
        const wrappedData = await getWrappedData(user.userId, WRAPPED_YEAR);
        if (!cancelled) {
          setData(wrappedData);
          wrappedPageLogger.info(`Successfully fetched wrapped data for user: ${user.userId}, year: ${WRAPPED_YEAR}`);
        }
      } catch (err) {
        if (!cancelled) {
          wrappedPageLogger.error(`Failed to fetch wrapped data: ${err}`);
          setError("2025 Wrapped is not available for your account.");
        }
      } finally {
        if (!cancelled) {
          const elapsed = Date.now() - startTime;
          const remainingTime = Math.max(0, MIN_LOADING_TIME_MS - elapsed);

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
  }, [user.userId]);

  if (isLoading) {
    return <WrappedLoading year={WRAPPED_YEAR} />;
  }

  if (error || !data) {
    return (
      <WrappedError
        message={error || "2025 Wrapped is not available for your account."}
        linkHref="/organiser/v2/dashboard"
        linkText="Return to Dashboard"
      />
    );
  }

  return (
    <WrappedContent
      data={data}
      year={WRAPPED_YEAR}
      headerElements={
        <>
          <BackButton />
          <ProgressIndicator />
        </>
      }
      footerSection={
        <ShareSection
          organiserName={data.organiserName || "Organiser"}
          year={data.year || WRAPPED_YEAR}
          wrappedId={data.wrappedId || ""}
        />
      }
    />
  );
}
