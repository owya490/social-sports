"use client";
import { EventId } from "@/interfaces/EventTypes";
import { PublicUserData } from "@/interfaces/UserTypes";
import { timestampToEventCardDateString } from "@/services/src/datetimeUtils";
import { getEventPriceDisplay } from "@/utilities/priceUtils";
import { MapPinIcon } from "@heroicons/react/24/outline";
import { Timestamp } from "firebase/firestore";
import Image from "@/components/elements/AppImage";
import Link from "next/link";
import { useState } from "react";
import LoadingSkeletonEventCard from "../loading/LoadingSkeletonEventCard";
import { UserInlineDisplay } from "../users/UserInlineDisplay";

interface EventCardBaseProps {
  image: string;
  thumbnail: string;
  name: string;
  organiser: PublicUserData;
  startTime: Timestamp;
  location: string;
  price: number;
  vacancy: number;
  loading: boolean;
  compact?: boolean;
}

type ClickableEventCardProps = EventCardBaseProps & {
  eventId: EventId;
  isClickable?: true;
};

type PreviewEventCardProps = EventCardBaseProps & {
  isClickable: false;
  eventId?: never;
};

type EventCardProps = ClickableEventCardProps | PreviewEventCardProps;

export default function EventCard(props: EventCardProps) {
  const { image, thumbnail, name, organiser, startTime, location, price, loading } = props;

  const [imageLoaded, setImageLoaded] = useState(false);
  const isCardClickable = props.isClickable !== false;
  const cardImage = thumbnail || image;

  return (
    <div
      className={`relative bg-white text-left w-full hover:cursor-pointer hover:scale-[1.02] transition-all duration-300 ${props.compact ? "min-w-0" : "md:min-w-72"}`}
    >
      {loading ? (
        <div className="w-full">
          {props.compact ? (
            <div className="aspect-square animate-pulse rounded-2xl bg-surface" />
          ) : (
            <LoadingSkeletonEventCard />
          )}
        </div>
      ) : (
        <>
          <div
            className={`relative w-full overflow-hidden ${
              imageLoaded ? "opacity-100" : "opacity-0"
            } transition-opacity duration-300`}
            style={{
              aspectRatio: "1/1",
              borderRadius: "1rem",
            }}
          >
            {cardImage ? (
              <Image
                src={cardImage}
                alt=""
                fill
                sizes={
                  props.compact
                    ? "(max-width: 639px) 50vw, (max-width: 1023px) 33vw, 25vw"
                    : "(max-width: 767px) 100vw, (max-width: 1023px) 50vw, (max-width: 1279px) 33vw, 25vw"
                }
                className="object-cover object-center"
                onLoad={() => setImageLoaded(true)}
              />
            ) : null}
          </div>
          <div className={props.compact ? "pt-3" : "p-4"}>
            <div className={props.compact ? "flex flex-wrap justify-between gap-x-1" : "flex justify-between"}>
              <h4 className="font-light text-gray-500 text-xs">{timestampToEventCardDateString(startTime)}</h4>
              <h4
                className={props.compact ? "text-gray-800 text-xs font-semibold" : "font-light text-gray-500 text-xs"}
              >
                {getEventPriceDisplay(price)}
              </h4>
            </div>
            <h2
              className={
                props.compact
                  ? "text-base font-semibold mt-1 line-clamp-2 break-words text-core-text"
                  : "text-lg font-semibold mt-0.5 whitespace-nowrap overflow-hidden text-core-text"
              }
            >
              {isCardClickable ? (
                <Link href={`/event/${props.eventId}`} className="after:absolute after:inset-0">
                  {name}
                </Link>
              ) : (
                name
              )}
            </h2>
            <UserInlineDisplay organiser={organiser} />
            <div className="mt-1 space-y-3">
              <div className="flex items-center ml-0.5">
                <MapPinIcon className="w-4 shrink-0" />
                <p className="ml-1 font-light text-core-text text-xs whitespace-nowrap overflow-hidden">{location}</p>
              </div>
            </div>
          </div>
        </>
      )}
    </div>
  );
}
