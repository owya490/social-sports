import { INVALID_LAT, INVALID_LNG } from "@/interfaces/EventTypes";
import { renderToStaticMarkup } from "react-dom/server";
import EventLocationMap from "./EventLocationMap";

describe("EventLocationMap", () => {
  it("renders a flat clickable map linking to Google Maps in a new tab", () => {
    const markup = renderToStaticMarkup(
      <EventLocationMap
        location="Sydney Olympic Park"
        locationLatLng={{ lat: -33.8474, lng: 151.0631 }}
      />
    );

    expect(markup).toContain("rounded-xl");
    expect(markup).toContain("cursor-pointer");
    expect(markup).toContain('target="_blank"');
    expect(markup).toContain('rel="noopener noreferrer"');
    expect(markup).toContain('href="https://www.google.com/maps/search/?api=1&amp;query=Sydney%20Olympic%20Park"');
    expect(markup).not.toContain("shadow-sm");
  });

  it("renders nothing when coordinates are invalid", () => {
    const markup = renderToStaticMarkup(
      <EventLocationMap
        location="Unknown Location"
        locationLatLng={{ lat: INVALID_LAT, lng: INVALID_LNG }}
      />
    );

    expect(markup).toBe("");
  });
});
