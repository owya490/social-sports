"use client";

import { mountLockedLocationMap } from "@/services/src/maps/openMapsService";
import "maplibre-gl/dist/maplibre-gl.css";
import { useEffect, useRef } from "react";
import "./EventLocationMap.css";

interface EventLocationMapCanvasProps {
  lat: number;
  lng: number;
  location: string;
}

export default function EventLocationMapCanvas({ lat, lng, location }: EventLocationMapCanvasProps) {
  const containerRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    const container = containerRef.current;
    if (!container) {
      return;
    }

    return mountLockedLocationMap({
      container,
      coordinates: { lat, lng },
    });
  }, [lat, lng]);

  return (
    <div className="event-location-map h-full w-full">
      <div
        ref={containerRef}
        className="h-full w-full"
        role="region"
        aria-label={location ? `Map showing ${location}` : "Map showing event location"}
      />
    </div>
  );
}
