package com.functions.wallet;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.functions.global.handlers.Global;
import com.functions.tickets.models.Ticket;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.format.DateTimeFormatter;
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
        Map<String, byte[]> bundle = new LinkedHashMap<>();
        for (Ticket ticket : data.tickets()) {
            int number = bundle.size() + 1;
            byte[] pass = pass(data, ticket, number);
            if (data.tickets().size() == 1) return pass;
            bundle.put("ticket-" + number + ".pkpass", pass);
        }
        return zip(bundle);
    }

    private byte[] pass(WalletOrder data, Ticket ticket, int number) throws Exception {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("pass.json", JSON.writeValueAsBytes(description(data, ticket, number)));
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

    private Map<String, Object> description(WalletOrder data, Ticket ticket, int number) {
        var event = data.event();
        var date = DateTimeFormatter.ofPattern("EEE d MMM yyyy, h:mm a", Locale.ENGLISH);
        String time = date.format(data.start()) + (data.end() == null ? "" : " – " + date.format(data.end()));
        Map<String, Object> pass = new LinkedHashMap<>();
        pass.put("formatVersion", 1);
        pass.put("passTypeIdentifier", subjectAttribute(BCStyle.UID));
        pass.put("teamIdentifier", subjectAttribute(BCStyle.OU));
        pass.put("serialNumber", ticket.getTicketId());
        pass.put("organizationName", "SPORTSHUB");
        pass.put("description", event.getName());
        pass.put("backgroundColor", "rgb(9, 9, 9)");
        pass.put("foregroundColor", "rgb(255, 255, 255)");
        pass.put("labelColor", "rgb(170, 170, 170)");
        pass.put("relevantDate", data.start().toInstant().toString());
        pass.put("expirationDate", data.expires().toString());
        pass.put("barcodes", List.of(Map.of("format", "PKBarcodeFormatQR", "message", ticket.getTicketId(),
                "messageEncoding", "iso-8859-1")));
        pass.put("eventTicket", Map.of(
                "headerFields", List.of(Map.of("key", "pass", "value", number + " of " + data.tickets().size())),
                "primaryFields", List.of(Map.of("key", "event", "value", event.getName())),
                "secondaryFields", List.of(
                        field("date", data.start().format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH))),
                        field("start time", data.start().format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)))),
                "auxiliaryFields", List.of(field("venue", event.getLocation()),
                        secondRow("ticket", WalletOrder.ticketType(ticket)),
                        secondRow("purchaser", data.order().getFullName())),
                "backFields", List.of(field("order ID", data.order().getOrderId()), field("ticket ID", ticket.getTicketId()),
                        field("sport", event.getSport()), field("schedule", time), field("location", event.getLocation()))));
        return pass;
    }

    private static Map<String, String> field(String key, String value) {
        return Map.of("key", key, "label", key.toUpperCase(Locale.ROOT), "value", value == null ? "" : value);
    }

    private static Map<String, Object> secondRow(String key, String value) {
        Map<String, Object> field = new LinkedHashMap<>(field(key, value));
        field.put("row", 1);
        return field;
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
