"use client";
import FilterBanner from "@/components/Filter/FilterBanner";
import { MaintenanceBanner } from "@/components/MaintenanceBanner";
import FeaturedEvent, { getFeaturedEvent } from "@/components/home/FeaturedEvent";
import EventCard from "@/components/events/EventCard";
import { UserCard } from "@/components/users/UserCard";
import { EmptyEventData, EventData, SearchType } from "@/interfaces/EventTypes";
import { PublicUserData, UserId } from "@/interfaces/UserTypes";
import { Logger } from "@/observability/logger";
import noSearchResultLineDrawing from "@/public/images/no-search-result-line-drawing.jpg";
import { getAllEvents, searchEventsByKeyword } from "@/services/src/events/eventsService";
import { getErrorUrl } from "@/services/src/urlUtils";
import {
  getAllPublicUsers,
  getPublicUserById,
  getUsernameMapping,
  searchUserByKeyword,
} from "@/services/src/users/usersService";
import { Timestamp } from "firebase/firestore";
import { Alert } from "@material-tailwind/react";
import Image from "@/components/elements/AppImage";
import { useRouter, useSearchParams } from "next/navigation";
import { Suspense, useEffect, useLayoutEffect, useState } from "react";

const SPORTSHUB_ORGANISER_ID = "ZzuRS5v8hhWonnp2qdIOZG8R7f12";
const logger = new Logger("DashboardLogger");

export default function Dashboard() {
  return (
    <Suspense fallback={<div className="min-h-[60vh]" />}>
      <DashboardContent />
    </Suspense>
  );
}

function DashboardContent() {
  const [loading, setLoading] = useState<boolean>(true);
  const [allEventsDataList, setAllEventsDataList] = useState<EventData[]>([]);
  const [eventDataList, setEventDataList] = useState<EventData[]>([
    EmptyEventData,
    EmptyEventData,
    EmptyEventData,
    EmptyEventData,
    EmptyEventData,
    EmptyEventData,
    EmptyEventData,
    EmptyEventData,
  ]);
  const [searchDataList, setSearchDataList] = useState<EventData[]>([]);
  const [showLoginSuccess, setShowLoginSuccess] = useState(false);
  const router = useRouter();
  const searchParams = useSearchParams();
  const [_srcLocation, setSrcLocation] = useState<string>("");
  const [triggerFilterApply, setTriggerFilterApply] = useState<boolean | undefined>(undefined);
  const [endLoading, setEndLoading] = useState<boolean | undefined>(undefined);
  const [publicUserDataList, setPublicUserDataList] = useState<PublicUserData[]>([]);
  const [searchType, setSearchType] = useState<SearchType>(SearchType.EVENT);

  const getQueryParams = () => {
    // if (typeof window === "undefined") {
    if (window === undefined) {
      // Return some default or empty values when not in a browser environment
      return { event: null, location: null, user: null };
    }
    const searchParams = new URLSearchParams(window.location.search);
    return {
      event: searchParams.get("event"),
      location: searchParams.get("location"),
      user: searchParams.get("user"),
    };
  };

  useLayoutEffect(() => {
    window.scrollTo(0, 0);
  });

  function determineSearchType(
    eventParameter: string | null,
    locationParameter: string | null,
    userParameter: string | null
  ): SearchType {
    let type = SearchType.EVENT;
    if (eventParameter !== null) {
      type = SearchType.EVENT;
    } else if (userParameter !== null) {
      type = SearchType.USER;
    } else {
      type = SearchType.EVENT;
    }
    setSearchType(type);
    return type;
  }

  useEffect(() => {
    const fetchSearch = async () => {
      setLoading(true);
      const { event, location, user } = getQueryParams();
      const type = determineSearchType(event, location, user);
      switch (type) {
        case SearchType.EVENT:
          await fetchEvents(event || "", location || "");
          return;
        case SearchType.USER:
          await fetchUsers(user || "");
          return;
        default:
          await fetchEvents(event || "", location || "");
          return;
      }
    };

    const fetchEvents = async (event: string, location: string) => {
      if (event === "UNDEFINED") {
        return false;
      }

      if (typeof event === "string" && typeof location === "string") {
        if (event.trim() === "") {
          const events = await getAllEvents();
          setEventDataList(events);
          setSearchDataList(events);
          setAllEventsDataList(events);
          setPublicUserDataList([]);
        } else {
          try {
            const events = await searchEventsByKeyword(event, location);
            setEventDataList(events);
            setSearchDataList(events);
            setPublicUserDataList([]);
          } catch (error) {
            logger.error(`Error: ${error}`);
            router.push(getErrorUrl(error));
          }
        }
      }
      setSrcLocation(location);
      if (location.trim() !== "") {
        if (triggerFilterApply === undefined) {
          setTriggerFilterApply(false);
        } else {
          setTriggerFilterApply(!triggerFilterApply);
        }
      } else {
        setLoading(false);
      }
    };

    const fetchUsers = async (user: string) => {
      try {
        if (typeof user === "string") {
          // if the search is empty, get everyone and display
          if (user.trim() === "") {
            const users = await getAllPublicUsers();
            setPublicUserDataList(users);
          } else {
            // the search is not empty
            // 1. try search the user up by username and if so add it to the first element of the list
            let users: PublicUserData[] = [];
            try {
              const { userId } = await getUsernameMapping(user);
              users.push(await getPublicUserById(userId));
            } catch {
              // no-op - this is fine, just search normally
            }
            // 2. if it doesn't exist, try do token search and dedupe the list by userId
            const dedupedUsers = (await searchUserByKeyword(user)).filter(
              (user) => !users.some((u) => u.userId === user.userId)
            );
            users = [...users, ...dedupedUsers];
            setPublicUserDataList(users);
          }
        }
      } catch (error) {
        logger.error(`Error: ${error}`);
        router.push(getErrorUrl(error));
      }
      setEventDataList([]);
      setLoading(false);
    };
    setLoading(true);
    fetchSearch();
  }, [searchParams]);

  // useEffect listener for when filtering finishes
  useEffect(() => {
    if (endLoading !== undefined) {
      setLoading(false);
    }
  }, [endLoading]);

  useEffect(() => {
    const login = searchParams?.get("login");
    if (login === "success") {
      setShowLoginSuccess(true);

      router.replace("/");
    }
  }, [router]);

  useEffect(() => {
    let timer: number | undefined;

    if (showLoginSuccess) {
      timer = window.setTimeout(() => {
        setShowLoginSuccess(false);
      }, 3000);
    }

    return () => {
      if (timer) {
        clearTimeout(timer);
      }
    };
  }, [showLoginSuccess]);

  const featured =
    !loading && searchType === SearchType.EVENT
      ? getFeaturedEvent(eventDataList, Timestamp.now().toMillis())
      : undefined;
  const remainingEvents = eventDataList.filter((event) => !featured || event.eventId !== featured.eventId);

  return (
    <>
      <MaintenanceBanner />
      <div className="mx-auto max-w-[1320px] px-4 pt-2 md:pt-6 sm:px-8 lg:px-12 lg:pt-9">
        <h1
          className={
            searchType === SearchType.EVENT && !searchParams?.get("event")
              ? "sr-only md:not-sr-only md:text-4xl md:font-bold md:tracking-tight"
              : "text-3xl font-bold tracking-tight md:text-4xl"
          }
        >
          {searchType === SearchType.USER ? "Users" : searchParams?.get("event") ? "Event results" : "Upcoming events"}
        </h1>
        <div className={searchType === SearchType.USER ? "hidden" : "md:mt-3 md:mb-6"}>
          <FilterBanner
            eventDataList={searchDataList}
            allEventsDataList={allEventsDataList}
            setEventDataList={setEventDataList}
            // srcLocation={srcLocation} // DISABLED LOCATION SEARCH FOR NOW
            srcLocation={""}
            setSrcLocation={setSrcLocation}
            triggerFilterApply={triggerFilterApply}
            endLoading={endLoading}
            setEndLoading={setEndLoading}
          />
        </div>
        <div className="absolute ml-auto mr-auto left-0 right-0 top-32 w-fit z-50">
          <Alert open={showLoginSuccess} color="green">
            Successfully logged in!
          </Alert>
        </div>
        <div className="flex flex-col items-center w-full min-h-[60vh] mt-4 pb-10">
          {loading === false &&
            ((searchType === SearchType.EVENT && eventDataList.length === 0) ||
              (searchType === SearchType.USER && publicUserDataList.length === 0)) && (
              <div className="flex flex-col justify-center items-center w-full">
                <div>
                  <Image
                    src={noSearchResultLineDrawing}
                    alt="noSearchResultLineDrawing"
                    width={500}
                    height={300}
                    className="opacity-60"
                  />
                  <div className="text-gray-600 font-medium text-lg sm:text-2xl text-center">
                    Sorry, we couldn&apos;t find any results
                  </div>
                </div>
              </div>
            )}
          {featured && (
            <div className="w-full">
              <FeaturedEvent event={featured} />
              {remainingEvents.length > 0 && (
                <h2 className="mb-3 mt-4 border-t border-border pt-4 text-xl md:mb-5 md:mt-8 md:pt-6 md:text-2xl font-bold tracking-tight">
                  More sessions
                </h2>
              )}
            </div>
          )}
          <div
            className={
              searchType === SearchType.USER
                ? "grid w-full gap-6 md:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4"
                : "grid w-full grid-cols-2 gap-x-4 gap-y-7 sm:grid-cols-3 lg:grid-cols-4 xl:grid-cols-5 xl:gap-x-6"
            }
          >
            {searchType === SearchType.USER
              ? publicUserDataList
                  .filter((user) => user.isSearchable)
                  .map((user, userIdx) => {
                    return (
                      <UserCard
                        key={userIdx}
                        userId={user.userId as UserId}
                        firstName={user.firstName}
                        surname={user.surname}
                        username={user.username}
                        email={user.publicContactInformation.email}
                        image={user.profilePicture}
                        description={user.bio}
                        loading={loading}
                      />
                    );
                  })
              : remainingEvents
                  .sort((a, b) => {
                    const aIsNonSportHub = a.organiserId !== SPORTSHUB_ORGANISER_ID;
                    const bIsNonSportHub = b.organiserId !== SPORTSHUB_ORGANISER_ID;
                    // Non-SportHub clubs first
                    if (aIsNonSportHub && !bIsNonSportHub) return -1;
                    if (!aIsNonSportHub && bIsNonSportHub) return 1;
                    // Same group: sort by closest date (ascending)
                    const aTime = a.startDate?.toMillis?.() ?? 0;
                    const bTime = b.startDate?.toMillis?.() ?? 0;
                    if (aTime !== bTime) return aTime - bTime;
                    // Same date: sort by accessCount descending
                    return b.accessCount - a.accessCount;
                  })
                  .map((event, eventIdx) => {
                    return (
                      <EventCard
                        eventId={event.eventId}
                        image={event.image}
                        thumbnail={event.thumbnail}
                        name={event.name}
                        organiser={event.organiser}
                        startTime={event.startDate}
                        location={event.location}
                        price={event.price}
                        vacancy={event.vacancy}
                        loading={loading}
                        key={loading ? eventIdx : event.eventId}
                        compact
                      />
                    );
                  })}
          </div>
        </div>
      </div>
    </>
  );
}
