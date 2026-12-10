"use client";

import { PublicFooterSection } from "@/components/organiser/wrapped/sections/PublicFooterSection";
import { WrappedContent } from "@/components/organiser/wrapped/WrappedContent";
import { WrappedError } from "@/components/organiser/wrapped/WrappedError";
import { WrappedLoading } from "@/components/organiser/wrapped/WrappedLoading";
import { SportshubWrapped } from "@/interfaces/WrappedTypes";
import { Logger } from "@/observability/logger";
import { getUsernameMapping } from "@/services/src/users/usersService";
import { getWrappedData } from "@/services/src/wrapped/wrappedServices";
import { parseWrappedYear } from "@/services/src/wrapped/wrappedUtils";
import { useParams, useSearchParams } from "next/navigation";
import { Suspense, useEffect, useState } from "react";

const MIN_LOADING_TIME_MS = 10000;

const publicWrappedPageLogger = new Logger("publicWrappedPageLogger");

export default function PublicWrappedPage() {
  return (
    <Suspense fallback={<WrappedLoading />}>
      <PublicWrappedPageContent />
    </Suspense>
  );
}

function PublicWrappedPageContent() {
  const params = useParams<{ id: string; year: string }>();
  const username = params.id;
  const year = parseWrappedYear(params?.year);
  const searchParams = useSearchParams();
  const wrappedId = searchParams.get("wrappedId");

  if (year === null) {
    return <WrappedError message="Invalid wrapped year." className="-mt-[var(--navbar-height)]" />;
  }

  if (!wrappedId) {
    return <WrappedError message="Invalid share link - missing wrappedId" className="-mt-[var(--navbar-height)]" />;
  }

  return (
    <PublicWrappedView
      key={`${username}:${year}:${wrappedId}`}
      username={username}
      year={year}
      wrappedId={wrappedId}
    />
  );
}

function PublicWrappedView({ username, year, wrappedId }: { username: string; year: number; wrappedId: string }) {
  const [isLoading, setIsLoading] = useState(true);
  const [data, setData] = useState<SportshubWrapped | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    let loadingTimeout: ReturnType<typeof setTimeout> | undefined;

    const fetchWrappedData = async () => {
      const startTime = Date.now();

      try {
        publicWrappedPageLogger.info(`Fetching public wrapped data for username: ${username}, year: ${year}`);

        const usernameMapping = await getUsernameMapping(username);
        const organiserId = usernameMapping.userId;

        const wrappedData = await getWrappedData(organiserId, year, wrappedId);
        if (!cancelled) {
          setData(wrappedData);
          publicWrappedPageLogger.info(
            `Successfully fetched public wrapped data for username: ${username}, year: ${year}`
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
  }, [username, year, wrappedId]);

  if (isLoading) {
    return <WrappedLoading year={year} />;
  }

  if (error || !data) {
    return <WrappedError message={error || "Something went wrong"} className="-mt-[var(--navbar-height)]" />;
  }

  return (
    <WrappedContent
      className="-mt-[var(--navbar-height)]"
      data={data}
      year={year}
      footerSection={
        <PublicFooterSection
          organiserName={data.organiserName || "Organiser"}
          year={data.year || year}
          username={username}
        />
      }
    />
  );
}
