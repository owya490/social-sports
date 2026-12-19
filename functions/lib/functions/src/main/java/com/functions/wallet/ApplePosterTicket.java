package com.functions.wallet;

import static com.functions.wallet.ApplePasses.field;
import static com.functions.wallet.ApplePasses.shortVenue;

import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

record ApplePosterTicket(PassPhoto photo, byte[] artwork) implements ApplePasses.Layout {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH);

    @Override
    public void addAssets(Map<String, byte[]> assets) {
        assets.put("artwork.png", artwork);
        assets.put("eventLogo.png", assets.get("logo.png"));
        assets.put("eventLogo@2x.png", assets.get("logo@2x.png"));
        assets.put("eventLogo@3x.png", assets.get("logo@3x.png"));
    }

    @Override
    public void apply(Map<String, Object> pass, WalletOrder data, int index, List<Map<String, String>> backFields) {
        pass.put("preferredStyleSchemes", List.of("posterEventTicket", "eventTicket"));
        pass.put("backgroundColor", PassPhoto.rgb(photo.background()));
        pass.put("foregroundColor", PassPhoto.rgb(photo.foreground()));
        pass.put("labelColor", PassPhoto.rgb(photo.foreground()));
        String start = data.start().toInstant().toString();
        String end = (data.end() == null ? data.expires() : data.end().toInstant()).toString();
        pass.put("relevantDates", List.of(Map.of("startDate", start, "endDate", end)));
        var semantics = new LinkedHashMap<String, Object>();
        semantics.put("eventName", data.event().getName());
        semantics.put("eventType", "PKEventTypeSports");
        semantics.put("eventStartDate", start);
        if (data.end() != null) semantics.put("eventEndDate", end);
        String location = data.event().getLocation();
        String venue = location == null ? "" : shortVenue(location);
        if (!venue.isBlank()) semantics.put("venueName", venue);
        pass.put("semantics", semantics);

        pass.put("eventTicket", Map.of(
                "headerFields", List.of(field("date", DATE.format(data.start()))),
                "primaryFields", List.of(field("event", data.event().getName())),
                "auxiliaryFields", venue.isBlank() ? List.of() : List.of(field("venue", venue)),
                "backFields", backFields));
    }
}
