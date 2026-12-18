"use client";

import { WrappedCourt } from "@/components/organiser/wrapped/court/WrappedCourt";
import { WrappedError } from "@/components/organiser/wrapped/WrappedError";
import { WrappedLoading } from "@/components/organiser/wrapped/WrappedLoading";
import { useUser } from "@/components/utility/UserContext";
import { SportshubWrapped } from "@/interfaces/WrappedTypes";
import { Logger } from "@/observability/logger";
import { getWrappedData } from "@/services/src/wrapped/wrappedServices";
import { useEffect, useState } from "react";

const WRAPPED_YEAR = 2026;

const wrappedPageLogger = new Logger("wrappedPageLogger");

export default function Wrapped2026Page() {
  const { user } = useUser();
  const [isLoading, setIsLoading] = useState(true);
  const [data, setData] = useState<SportshubWrapped | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!user.userId) {
      return;
    }

    let cancelled = false;

    const fetchWrappedData = async () => {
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
          setError("Failed to load your wrapped data. Please try again later.");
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
  }, [user.userId]);

  if (isLoading) {
    return <WrappedLoading year={WRAPPED_YEAR} />;
  }

  if (error || !data) {
    return (
      <WrappedError
        message={error || "Failed to load your wrapped data. Please try again later."}
        linkHref="/organiser/v2/dashboard"
        linkText="Return to Dashboard"
      />
    );
  }

  return <WrappedCourt data={data} year={WRAPPED_YEAR} mode="private" username={user.username} />;
}
