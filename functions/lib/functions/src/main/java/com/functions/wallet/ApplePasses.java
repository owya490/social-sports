package com.functions.wallet;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.functions.global.handlers.Global;
import com.functions.tickets.models.Ticket;
import com.functions.users.services.Users;
import com.functions.utils.UrlUtils;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.bouncycastle.asn1.ASN1ObjectIdentifier;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x500.style.BCStyle;
import org.bouncycastle.cert.jcajce.JcaCertStore;
import org.bouncycastle.cms.CMSProcessableByteArray;
import org.bouncycastle.cms.CMSSignedDataGenerator;
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder;

record ApplePasses(PrivateKey key, X509Certificate certificate, X509Certificate intermediate) {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);
    private static final DateTimeFormatter SCHEDULE = DateTimeFormatter.ofPattern("EEE d MMM yyyy, h:mm a", Locale.ENGLISH);

    static ApplePasses configured() throws Exception {
        char[] password = Global.getEnv("APPLE_WALLET_CERT_PASSWORD").toCharArray();
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(decoded("APPLE_WALLET_CERT_P12_BASE64"), password);
        for (String alias : Collections.list(store.aliases())) {
            if (!store.isKeyEntry(alias)) continue;
            X509Certificate certificate = (X509Certificate) store.getCertificate(alias);
            certificate.checkValidity();
            X509Certificate intermediate = loadIntermediate();
            intermediate.checkValidity();
            certificate.verify(intermediate.getPublicKey());
            return new ApplePasses((PrivateKey) store.getKey(alias, password), certificate, intermediate);
        }
        throw new IllegalStateException("Missing pass certificate");
    }

    static X509Certificate loadIntermediate() throws Exception {
        try (var pem = ApplePasses.class.getResourceAsStream("/wallet/AppleWWDRG4.pem")) {
            return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(pem);
        }
    }

    private String subjectAttribute(ASN1ObjectIdentifier type) {
        var subject = X500Name.getInstance(certificate.getSubjectX500Principal().getEncoded());
        var fields = subject.getRDNs(type);
        if (fields.length != 1 || fields[0].isMultiValued()) {
            throw new IllegalStateException("Missing or ambiguous Apple certificate field " + type);
        }
        return fields[0].getFirst().getValue().toString();
    }

    private static ByteArrayInputStream decoded(String name) {
        return new ByteArrayInputStream(Base64.getDecoder().decode(Global.getEnv(name)));
    }

    byte[] download(WalletOrder data) throws Exception {
        String firstName = organiserFirstName(data.event().getOrganiserId());
        var photo = PassPhoto.find(data.event().getOrganiserId());
        var artwork = photo.flatMap(PassPhoto::artwork);
        Map<String, byte[]> bundle = new LinkedHashMap<>();
        for (int index = 0; index < data.tickets().size(); index++) {
            var description = description(data, index, firstName);
            Map<String, byte[]> files = new LinkedHashMap<>();
            if (artwork.isPresent()) {
                addPoster(description, data, photo.orElseThrow());
                files.put("artwork.png", artwork.get());
            }
            byte[] pass = pass(description, files);
            if (data.tickets().size() == 1) return pass;
            bundle.put("ticket-" + (index + 1) + ".pkpass", pass);
        }
        return zip(bundle);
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

    private static void addPoster(Map<String, Object> pass, WalletOrder data, PassPhoto photo) {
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
        if (location != null && !location.isBlank()) semantics.put("venueName", shortVenue(location));
        pass.put("semantics", semantics);
    }

    private byte[] pass(Map<String, Object> description, Map<String, byte[]> files) throws Exception {
        files.put("pass.json", JSON.writeValueAsBytes(description));
        for (String file : List.of("icon.png", "icon@2x.png", "logo.png", "logo@2x.png", "logo@3x.png")) {
            try (var resource = ApplePasses.class.getResourceAsStream("/wallet/" + file)) {
                files.put(file, resource.readAllBytes());
            }
        }
        Map<String, String> hashes = new LinkedHashMap<>();
        // PassKit requires SHA-1 for the file manifest.
        MessageDigest digest = MessageDigest.getInstance("SHA-1");
        files.forEach((name, bytes) -> hashes.put(name, HexFormat.of().formatHex(digest.digest(bytes))));
        byte[] manifest = JSON.writeValueAsBytes(hashes);
        files.put("manifest.json", manifest);
        CMSSignedDataGenerator cms = new CMSSignedDataGenerator();
        cms.addCertificates(new JcaCertStore(List.of(certificate, intermediate)));
        cms.addSignerInfoGenerator(new JcaSignerInfoGeneratorBuilder(new JcaDigestCalculatorProviderBuilder().build())
                .build(new JcaContentSignerBuilder("SHA256withRSA").build(key), certificate));
        files.put("signature", cms.generate(new CMSProcessableByteArray(manifest), false).getEncoded());
        return zip(files);
    }

    private Map<String, Object> description(WalletOrder data, int index, String firstName) {
        var event = data.event();
        var ticket = data.tickets().get(index);
        var start = data.start();
        Map<String, Object> pass = new LinkedHashMap<>();
        pass.put("formatVersion", 1);
        pass.put("passTypeIdentifier", subjectAttribute(BCStyle.UID));
        pass.put("teamIdentifier", subjectAttribute(BCStyle.OU));
        pass.put("serialNumber", ticket.getTicketId());
        pass.put("organizationName", "SPORTSHUB");
        pass.put("description", event.getName());
        pass.put("backgroundColor", "rgb(0, 0, 0)");
        pass.put("foregroundColor", "rgb(255, 255, 255)");
        pass.put("labelColor", "rgb(170, 170, 170)");
        pass.put("relevantDate", start.toInstant().toString());
        pass.put("expirationDate", data.expires().toString());
        pass.put("barcodes", List.of(Map.of("format", "PKBarcodeFormatQR", "message", ticket.getTicketId(),
                "messageEncoding", "iso-8859-1")));
        String profileUrl = null;
        if (event.getOrganiserId() != null && !event.getOrganiserId().isBlank()) {
            profileUrl = UrlUtils.SPORTSHUB_URL + "/user/" + URLEncoder.encode(event.getOrganiserId(), StandardCharsets.UTF_8);
            pass.put("featuredActions", List.of(Map.of(
                    "identifier", "organiser-schedule", "type", "viewSchedule", "url", profileUrl)));
        }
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
                "backFields", details(data, ticket, profileUrl)));
        return pass;
    }

    static String shortVenue(String location) {
        // The event form stores the place name followed by a comma and the full address.
        String name = location.split(",", 2)[0].strip();
        if (name.isEmpty()) return location.strip();
        // Older addresses can include the city and postcode without commas.
        return name.replaceFirst("(?i)\\s+[0-9]{4}(?:\\s+Australia)?$", "")
                .replaceFirst("(?i)(?<!\\b(?:North|South|East|West))\\s+Sydney(?:\\s+NSW)?(?:\\s+Australia)?$", "");
    }

    private static List<Map<String, String>> details(WalletOrder data, Ticket ticket, String profileUrl) {
        var event = data.event();
        var end = data.end();
        String schedule = SCHEDULE.format(data.start()) + (end == null ? "" : " – " + SCHEDULE.format(end));
        var details = new ArrayList<Map<String, String>>();
        details.add(field("event name", event.getName()));
        details.add(field("schedule", schedule));
        if (event.getLocation() != null && !event.getLocation().isBlank()) {
            details.add(field("location", event.getLocation()));
            details.add(link("directions", "Open in Apple Maps", "https://maps.apple.com/?q="
                    + URLEncoder.encode(event.getLocation(), StandardCharsets.UTF_8)));
        }
        if (profileUrl != null) {
            details.add(link("organiser profile", "View organiser profile", profileUrl));
        }
        details.add(field("ticket", WalletOrder.ticketType(ticket)));
        details.add(field("sport", event.getSport()));
        details.add(field("order ID", data.order().getOrderId()));
        details.add(field("ticket ID", ticket.getTicketId()));
        return details;
    }

    private static Map<String, String> link(String key, String text, String url) {
        var link = new LinkedHashMap<>(field(key, url));
        link.put("attributedValue", "<a href=\"" + url + "\">" + text + "</a>");
        return link;
    }

    private static Map<String, String> field(String key, String value) {
        return Map.of("key", key, "label", key.toUpperCase(Locale.ROOT), "value", value == null ? "" : value);
    }

    private static byte[] zip(Map<String, byte[]> files) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (var file : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(file.getKey()));
                zip.write(file.getValue());
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
