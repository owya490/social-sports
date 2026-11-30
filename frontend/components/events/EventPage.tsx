"use client";

import EventBanner from "@/components/events/EventBanner";
import { EventDetails } from "@/components/events/EventDetails";
import EventImage from "@/components/events/EventImage";
import EventLocationMap from "@/components/events/location-map/EventLocationMap";
import RecommendedEvents from "@/components/events/RecommendedEvents";
import Loading from "@/components/loading/Loading";
import { EmptyEventData, EventData, EventId } from "@/interfaces/EventTypes";
import { Tag, TagId } from "@/interfaces/TagTypes";
import { URL } from "@/interfaces/Types";
import { Logger } from "@/observability/logger";
import { getEventById, incrementEventAccessCountById } from "@/services/src/events/eventsService";
import { getTagById } from "@/services/src/tagService";
import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";

type EventPageProps = {
  eventId: EventId;
};

const eventPageLogger = new Logger("EventPage");

export default function EventPage({ eventId }: EventPageProps) {
  const [loading, setLoading] = useState(true);
  const [eventData, setEventData] = useState<EventData>(EmptyEventData);
  const [eventTags, setEventTags] = useState<Tag[]>([]);
  const [bannerVacancy, setBannerVacancy] = useState(0);
  const router = useRouter();

  useEffect(() => {
    let isActive = true;

    if (eventId === "404") {
      router.push("/not-found");
      return;
    }

    const loadEvent = async () => {
      try {
        const event = await getEventById(eventId);
        if (!isActive) {
          return;
        }

        setEventData(event);
        setBannerVacancy(event.vacancy);

        if (Array.isArray(event.eventTags) && event.eventTags.length > 0) {
          const tagResults = await Promise.allSettled(event.eventTags.map((tagId) => getTagById(tagId as TagId)));
          if (!isActive) {
            return;
          }

          setEventTags(
            tagResults.flatMap((result) => {
              return result.status === "fulfilled" ? [result.value] : [];
            })
          );
        } else {
          setEventTags([]);
        }

        void incrementEventAccessCountById(eventId, 1, event.isActive, event.isPrivate).catch((error) => {
          eventPageLogger.warn(`Failed to increment event access count for ${eventId}: ${error}`);
        });
      } catch {
        if (!isActive) {
          return;
        }
        router.push("/error");
      } finally {
        if (isActive) {
          setLoading(false);
        }
      }
    };

    void loadEvent();

    return () => {
      isActive = false;
    };
  }, [eventId, router]);

  return loading ? (
    <Loading />
  ) : (
    <>
      {/* Hero Image Section */}
      <div className="w-full">
        <div className="flex justify-center">
          <div className="w-full md:screen-width-primary">
            <div className="px-4 py-4 md:px-0 md:py-6">
              <div className="rounded-xl md:rounded-2xl overflow-hidden shadow-sm md:mx-12">
                {/* <EventImage imageSrc={eventData.image as URL} /> */}
                <EventImage imageSrc={eventData.image as URL} />
              </div>
            </div>
          </div>
        </div>
      </div>

      {/* Event Banner with title and organiser info */}
      <EventBanner
        name={eventData.name}
        startDate={eventData.startDate}
        organiser={eventData.organiser}
        vacancy={bannerVacancy}
        hideVacancy={eventData.hideVacancy}
      />

      {/* Event Details */}
      <div className="mt-1 mb-10">
        <EventDetails
          eventData={eventData}
          eventTags={eventTags}
          setLoading={setLoading}
          onEffectiveVacancyChange={setBannerVacancy}
        />
        <EventLocationMap location={eventData.location} locationLatLng={eventData.locationLatLng} />
        {/* Stub for Orgnaiser on Event Page
        <div className="w-full flex justify-center">
          <div className="md:screen-width-primary">Owen</div>
        </div> */}
        <RecommendedEvents eventData={eventData} />
      </div>
      {/* SPORTSHUB-194 Mobile Event footer will be re-enabled post MVP
      <div className="lg:hidden">
        <MobileEventDetailFooter date={eventData.startDate} />
      </div> */}
    </>
  );
}
