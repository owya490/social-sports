"use client";

import { PublicFooterSection } from "@/components/organiser/wrapped/sections/PublicFooterSection";
import { WrappedContent } from "@/components/organiser/wrapped/WrappedContent";
import { WrappedError } from "@/components/organiser/wrapped/WrappedError";
import { WrappedLoading } from "@/components/organiser/wrapped/WrappedLoading";
import { SportshubWrapped } from "@/interfaces/WrappedTypes";
import { Logger } from "@/observability/logger";
import { getUsernameMapping } from "@/services/src/users/usersService";
import { getWrappedData } from "@/services/src/wrapped/wrappedServices";
import { useParams, useSearchParams } from "next/navigation";
import { Suspense, useEffect, useState } from "react";

const WRAPPED_YEAR = 2025;
const MIN_LOADING_TIME_MS = 10000;

const publicWrappedPageLogger = new Logger("publicWrappedPageLogger");

export default function PublicWrapped2025Page() {
  return (
    <Suspense fallback={<WrappedLoading year={WRAPPED_YEAR} />}>
      <PublicWrapped2025PageContent />
    </Suspense>
  );
}

function PublicWrapped2025PageContent() {
  const params = useParams<{ id: string }>();
  const username = params.id;
  const searchParams = useSearchParams();
  const wrappedId = searchParams.get("wrappedId");

  if (!wrappedId) {
    return <WrappedError message="Invalid share link - missing wrappedId" />;
  }

  return (
    <PublicWrapped2025View
      key={`${username}:${wrappedId}`}
      username={username}
      wrappedId={wrappedId}
    />
  );
}

function PublicWrapped2025View({ username, wrappedId }: { username: string; wrappedId: string }) {
  const [isLoading, setIsLoading] = useState(true);
  const [data, setData] = useState<SportshubWrapped | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    let loadingTimeout: ReturnType<typeof setTimeout> | undefined;

    const fetchWrappedData = async () => {
      const startTime = Date.now();

      try {
        publicWrappedPageLogger.info(`Fetching public wrapped data for username: ${username}, year: ${WRAPPED_YEAR}`);

        const usernameMapping = await getUsernameMapping(username);
        const organiserId = usernameMapping.userId;

        const wrappedData = await getWrappedData(organiserId, WRAPPED_YEAR, wrappedId);
        if (!cancelled) {
          setData(wrappedData);
          publicWrappedPageLogger.info(
            `Successfully fetched public wrapped data for username: ${username}, year: ${WRAPPED_YEAR}`
          );
        }
      } catch (err) {
        if (!cancelled) {
          publicWrappedPageLogger.error(`Failed to fetch public wrapped data: ${err}`);
          setError("This wrapped link is invalid or has expired.");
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
  }, [username, wrappedId]);

  if (isLoading) {
    return <WrappedLoading year={WRAPPED_YEAR} />;
  }

  if (error || !data) {
    return <WrappedError message={error || "Something went wrong"} />;
  }

  return (
    <WrappedContent
      data={data}
      year={WRAPPED_YEAR}
      footerSection={
        <PublicFooterSection
          organiserName={data.organiserName || "Organiser"}
          year={data.year || WRAPPED_YEAR}
          username={username}
        />
      }
    />
  );
}
