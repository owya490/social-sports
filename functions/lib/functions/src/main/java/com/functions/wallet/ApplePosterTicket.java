package com.functions.wallet;

import static com.functions.wallet.ApplePasses.field;
import static com.functions.wallet.ApplePasses.shortVenue;

import java.io.IOException;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

record ApplePosterTicket(PassPhoto photo, byte[] artwork) implements ApplePasses.Layout {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH);

    @Override
    public void addAssets(Map<String, byte[]> assets) throws IOException {
        assets.put("artwork.png", artwork);
        boolean black = !"#ffffff".equals(photo.foreground());
        for (String suffix : List.of(".png", "@2x.png", "@3x.png")) {
            String primary = "primaryLogo" + suffix;
            assets.put(primary, ApplePasses.readAsset(black ? "black/" + primary : primary));
            if (black) assets.put("logo" + suffix, ApplePasses.readAsset("black/logo" + suffix));
        }
    }

    @Override
    public void apply(Map<String, Object> pass, WalletOrder data, int index, List<Map<String, String>> backFields) {
        pass.put("backgroundColor", PassPhoto.rgb(photo.background()));
        pass.put("foregroundColor", PassPhoto.rgb(photo.foreground()));
        pass.put("labelColor", PassPhoto.rgb(photo.foreground()));
        String start = data.start().toInstant().toString();
        String end = (data.end() == null ? data.expires() : data.end().toInstant()).toString();
        pass.put("relevantDates", List.of(Map.of("startDate", start, "endDate", end)));
        String eventName = java.util.Objects.toString(data.event().getName(), "");
        var semantics = new LinkedHashMap<String, Object>();
        semantics.put("eventName", eventName);
        semantics.put("eventType", "PKEventTypeSports");
        semantics.put("eventStartDate", start);
        if (data.end() != null) semantics.put("eventEndDate", end);
        String location = data.event().getLocation();
        String venue = location == null ? "" : shortVenue(location);
        if (!venue.isBlank()) semantics.put("venueName", venue);
        pass.put("semantics", semantics);

        var header = List.of(field("date", DATE.format(data.start())));
        // Wallet uses the first unlabelled primary field as the poster title.
        var title = Map.of("key", "event", "value", eventName);
        var footer = venue.isBlank() ? List.of() : List.of(Map.of("key", "venue", "value", venue));
        pass.put("posterGeneric", Map.of(
                "headerFields", header,
                "primaryFields", List.of(title),
                "footerFields", footer,
                "backFields", backFields));

        // Older Wallet versions ignore posterGeneric and still need a scannable pass.
        pass.put("generic", Map.of(
                "headerFields", header,
                "primaryFields", List.of(field("event", eventName)),
                "secondaryFields", footer,
                "backFields", backFields));
    }
}
