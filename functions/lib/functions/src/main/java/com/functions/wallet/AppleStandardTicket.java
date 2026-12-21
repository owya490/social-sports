package com.functions.wallet;

import static com.functions.wallet.ApplePasses.field;
import static com.functions.wallet.ApplePasses.shortVenue;

import com.functions.users.services.Users;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

record AppleStandardTicket(String firstName) implements ApplePasses.Layout {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);

    static AppleStandardTicket forOrganiser(String id) throws InterruptedException {
        return new AppleStandardTicket(organiserFirstName(id));
    }

    private static String organiserFirstName(String id) throws InterruptedException {
        if (id == null || id.isBlank()) return "";
        try {
            var profile = Users.getPublicUserDataById(id);
            return profile == null || profile.getFirstName() == null ? "" : profile.getFirstName().strip();
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            // A profile lookup failure must not prevent ticket downloads.
            return "";
        }
    }

    @Override
    public void apply(Map<String, Object> pass, WalletOrder data, int index, List<Map<String, String>> backFields) {
        var event = data.event();
        var start = data.start();
        pass.put("backgroundColor", "rgb(0, 0, 0)");
        pass.put("foregroundColor", "rgb(255, 255, 255)");
        pass.put("labelColor", "rgb(170, 170, 170)");
        pass.put("relevantDate", start.toInstant().toString());
        var eventField = field("event", event.getName());
        var auxiliary = new ArrayList<Map<String, ?>>();
        if (event.getLocation() != null && !event.getLocation().isBlank()) {
            auxiliary.add(field("venue", shortVenue(event.getLocation())));
        }
        int row = auxiliary.isEmpty() ? 0 : 1;
        auxiliary.add(Map.of("key", "time", "label", "TIME", "value", TIME.format(start),
                "row", row, "textAlignment", "PKTextAlignmentLeft"));
        if (data.tickets().size() > 1) {
            auxiliary.add(Map.of("key", "ticketNumber", "label", "TICKET",
                    "value", (index + 1) + " of " + data.tickets().size(),
                    "row", row, "textAlignment", "PKTextAlignmentRight"));
        }
        pass.put("eventTicket", Map.of(
                "headerFields", List.of(field("date", DATE.format(start))),
                "primaryFields", List.of(firstName.isEmpty() ? eventField : field("organiser", firstName)),
                "secondaryFields", firstName.isEmpty() ? List.of() : List.of(eventField),
                "auxiliaryFields", auxiliary,
                "backFields", backFields));
    }
}
