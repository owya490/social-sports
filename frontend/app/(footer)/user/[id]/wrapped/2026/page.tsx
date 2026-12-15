"use client";

import { WrappedCourt } from "@/components/organiser/wrapped/court/WrappedCourt";
import { WrappedError } from "@/components/organiser/wrapped/WrappedError";
import { WrappedLoading } from "@/components/organiser/wrapped/WrappedLoading";
import { SportshubWrapped } from "@/interfaces/WrappedTypes";
import { Logger } from "@/observability/logger";
import { getUsernameMapping } from "@/services/src/users/usersService";
import { getWrappedData } from "@/services/src/wrapped/wrappedServices";
import { useParams, useSearchParams } from "next/navigation";
import { Suspense, useEffect, useState } from "react";

const WRAPPED_YEAR = 2026;

const publicWrappedPageLogger = new Logger("publicWrappedPageLogger");

export default function PublicWrapped2026Page() {
  return (
    <Suspense fallback={<WrappedLoading year={WRAPPED_YEAR} />}>
      <PublicWrapped2026PageContent />
    </Suspense>
  );
}

function PublicWrapped2026PageContent() {
  const params = useParams<{ id: string }>();
  const username = params.id;
  const searchParams = useSearchParams();
  const wrappedId = searchParams.get("wrappedId");

  if (!wrappedId) {
    return <WrappedError message="Invalid share link - missing wrappedId" />;
  }

  return <PublicWrapped2026View key={`${username}:${wrappedId}`} username={username} wrappedId={wrappedId} />;
}

function PublicWrapped2026View({ username, wrappedId }: { username: string; wrappedId: string }) {
  const [isLoading, setIsLoading] = useState(true);
  const [data, setData] = useState<SportshubWrapped | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;

    const fetchWrappedData = async () => {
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
          setIsLoading(false);
        }
      }
    };

    fetchWrappedData();

    return () => {
      cancelled = true;
    };
  }, [username, wrappedId]);

  if (isLoading) {
    return <WrappedLoading year={WRAPPED_YEAR} />;
  }

  if (error || !data) {
    return <WrappedError message={error || "Something went wrong"} />;
  }

  return <WrappedCourt data={data} year={WRAPPED_YEAR} mode="public" username={username} />;
}
