package com.functions.wallet;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.functions.events.models.EventData;
import com.functions.events.repositories.EventsRepository;
import com.functions.firebase.services.FirebaseService;
import com.functions.global.handlers.Global;
import com.functions.tickets.models.Order;
import com.functions.tickets.models.OrderAndTicketStatus;
import com.functions.tickets.models.Ticket;
import com.functions.tickets.repositories.OrdersRepository;
import com.functions.tickets.repositories.TicketsRepository;
import com.functions.users.models.PublicUserData;
import com.functions.users.services.Users;
import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.functions.HttpRequest;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.cloud.Timestamp;
import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.math.BigInteger;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.*;
import java.util.zip.ZipInputStream;
import javax.security.auth.x500.X500Principal;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.cms.CMSProcessableByteArray;
import org.bouncycastle.cms.CMSSignedData;
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.Test;

public class WalletTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ID = "order12345678";
    private static final Timestamp DATE = Timestamp.parseTimestamp("2099-01-01T08:00:00Z");

    private static WalletOrder sample() {
        Order order = new Order();
        order.setOrderId(ID);
        order.setFullName("Buyer");
        order.setTickets(List.of("first", "second"));
        EventData event = new EventData();
        event.setEventId("event");
        event.setName("Volleyball");
        event.setSport("volleyball");
        event.setLocation("15a Day Road, Cheltenham");
        event.setStartDate(DATE);
        event.setIsActive(true);
        return new WalletOrder(order, event, order.getTickets().stream().map(id -> {
            Ticket ticket = new Ticket();
            ticket.setOrderId(ID);
            ticket.setTicketId(id);
            ticket.setEventId("event");
            return ticket;
        }).toList());
    }

    @Test
    public void emailProofWorksForBothWalletsAndOnlyForTheSignedOrder() {
        String orderLink = "https://example.org/order/" + ID;
        try (var env = mockStatic(Global.class)) {
            assertTrue(WalletLinks.forOrder(ID, orderLink).isEmpty());
            env.when(() -> Global.getEnv("WALLET_LINK_SIGNING_SECRET")).thenReturn(UUID.randomUUID().toString());
            env.when(() -> Global.getEnv("PROJECT_NAME")).thenReturn("socialsports-44162");
            var links = WalletLinks.forOrder(ID, orderLink).orElseThrow();
            assertTrue(links.googleWalletLink().startsWith(
                    "https://australia-southeast1-socialsports-44162.cloudfunctions.net/walletPassEndpoint?"));
            String token = links.orderLink().split("#wallet=")[1];
            assertTrue(links.googleWalletLink().endsWith("token=" + token + "&platform=google"));
            assertTrue(token.matches("[A-Za-z0-9_-]{43}"));
            assertTrue(links.appleWalletLink().endsWith("token=" + token + "&platform=apple"));
            assertEquals(orderLink + "#wallet=" + token, links.orderLink());
            assertTrue(WalletLinks.valid(ID, "google", token));
            assertTrue(WalletLinks.valid(ID, "apple", token));
            assertFalse(WalletLinks.valid(ID + "x", "google", token));
            assertFalse(WalletLinks.valid(ID, "unknown", token));
            assertFalse(WalletLinks.valid(ID, "apple", "4102444800.ag." + token));
            env.when(() -> Global.getEnv("WALLET_LINK_SIGNING_SECRET")).thenReturn(UUID.randomUUID().toString());
            assertFalse(WalletLinks.valid(ID, "apple", token));
        }
    }

    @Test
    public void expiryUsesSydneyCalendarDayAcrossDaylightSavingChanges() {
        assertEquals(Instant.parse("2026-10-04T12:59:59Z"),
                WalletOrder.expiry(Timestamp.parseTimestamp("2026-10-03T15:00:00Z")));
        assertEquals(Instant.parse("2026-04-05T13:59:59Z"),
                WalletOrder.expiry(Timestamp.parseTimestamp("2026-04-04T14:00:00Z")));
    }

    @Test
    public void filtersRejectedTicketsAndRejectsMismatchedOrPendingOrders() {
        var data = sample();
        try (var orders = mockStatic(OrdersRepository.class);
             var tickets = mockStatic(TicketsRepository.class);
             var events = mockStatic(EventsRepository.class)) {
            orders.when(() -> OrdersRepository.getOrderById(ID)).thenReturn(Optional.of(data.order()));
            tickets.when(() -> TicketsRepository.getTicketsByIds(data.order().getTickets())).thenReturn(data.tickets());
            events.when(() -> EventsRepository.getActiveEventById("event")).thenReturn(Optional.of(data.event()));
            data.event().setStartDate(Timestamp.ofTimeSecondsAndNanos(0, 0));
            assertTrue(WalletOrder.load(ID).isEmpty());
            data.event().setStartDate(DATE);
            assertEquals(2, WalletOrder.load(ID).orElseThrow().tickets().size());
            data.tickets().get(1).setStatus(OrderAndTicketStatus.REJECTED);
            assertEquals(1, WalletOrder.load(ID).orElseThrow().tickets().size());
            data.tickets().get(0).setOrderId("another");
            assertTrue(WalletOrder.load(ID).isEmpty());
            data.tickets().get(0).setOrderId(ID);
            data.order().setStatus(OrderAndTicketStatus.PENDING);
            assertTrue(WalletOrder.load(ID).isEmpty());
            data.order().setStatus(OrderAndTicketStatus.REJECTED);
            assertTrue(WalletOrder.load(ID).isEmpty());
        }
    }

    private static Map<String, byte[]> unzip(byte[] bytes) throws Exception {
        var files = new HashMap<String, byte[]>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                files.put(entry.getName(), zip.readAllBytes());
            }
        }
        return files;
    }

    @Test
    public void appleUsesThePlaceNameWhenTheAddressFollowsIt() {
        assertEquals("Blacktown Sports Centre", ApplePasses.shortVenue(
                "Blacktown Sports Centre, 10 Main St, Blacktown NSW 2148, Australia"));
        assertEquals("Court 2 West", ApplePasses.shortVenue(" Court 2 West "));
    }

    @Test
    public void appleShortensCityAndPostcodeSuffixes() {
        assertEquals("15a Day Road Cheltenham", ApplePasses.shortVenue("15a Day Road Cheltenham Sydney NSW 2119"));
        assertEquals("Court 2", ApplePasses.shortVenue("Court 2 Sydney"));
        assertEquals("Blacktown", ApplePasses.shortVenue("Blacktown 2148, Australia"));
        assertEquals("Sydney Olympic Park", ApplePasses.shortVenue("Sydney Olympic Park 2127"));
        assertEquals("North Sydney", ApplePasses.shortVenue("North Sydney 2060"));
    }

    @Test
    public void appleBundleContainsIndividuallySignedPasses() throws Exception {
        var pair = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        var name = new X500Principal("CN=Test,UID=pass.example.test,OU=TEAM123456");
        var cert = new JcaX509CertificateConverter().getCertificate(new JcaX509v3CertificateBuilder(
                name, BigInteger.ONE, new Date(0), DATE.toDate(), name, pair.getPublic())
                .build(new JcaContentSignerBuilder("SHA256withRSA").build(pair.getPrivate())));
        var apple = new ApplePasses(pair.getPrivate(), cert, cert);
        var data = sample();
        data.event().setThumbnail("https://example.org/photo.jpg");
        data.event().setOrganiserId("organiser123");
        var organiser = new PublicUserData();
        organiser.setFirstName("Maya");
        organiser.setSurname("Johnson");
        Map<String, byte[]> bundle;
        try (var users = mockStatic(Users.class); var photos = mockStatic(PassPhoto.class)) {
            photos.when(() -> PassPhoto.find("organiser123")).thenReturn(Optional.empty());
            users.when(() -> Users.getPublicUserDataById("organiser123")).thenReturn(organiser);
            bundle = unzip(apple.download(data));
            users.verify(() -> Users.getPublicUserDataById("organiser123"), times(1));
        }
        assertEquals(2, bundle.size());
        var pass = unzip(bundle.get("ticket-2.pkpass"));
        var description = JSON.readTree(pass.get("pass.json"));
        assertEquals("second", description.at("/barcodes/0/message").asText());
        assertEquals("pass.example.test", description.get("passTypeIdentifier").asText());
        assertEquals("TEAM123456", description.get("teamIdentifier").asText());
        assertEquals("rgb(0, 0, 0)", description.path("backgroundColor").asText());
        assertEquals("rgb(255, 255, 255)", description.path("foregroundColor").asText());
        assertEquals("rgb(170, 170, 170)", description.path("labelColor").asText());
        assertFalse(description.has("posterGeneric"));
        assertFalse(description.toString().contains("Buyer"));
        assertEquals(Set.of("icon.png", "icon@2x.png", "logo.png", "logo@2x.png", "logo@3x.png"),
                pass.keySet().stream().filter(file -> file.endsWith(".png")).collect(java.util.stream.Collectors.toSet()));
        var fields = description.get("eventTicket");
        for (String group : List.of("headerFields", "primaryFields", "secondaryFields")) {
            assertEquals(1, fields.path(group).size());
        }
        assertEquals("DATE", fields.at("/headerFields/0/label").asText());
        assertEquals("1 Jan 2099", fields.at("/headerFields/0/value").asText());
        assertEquals("ORGANISER", fields.at("/primaryFields/0/label").asText());
        assertEquals("Maya", fields.at("/primaryFields/0/value").asText());
        assertEquals("EVENT", fields.at("/secondaryFields/0/label").asText());
        assertEquals("Volleyball", fields.at("/secondaryFields/0/value").asText());
        assertEquals("VENUE", fields.at("/auxiliaryFields/0/label").asText());
        assertEquals("15a Day Road", fields.at("/auxiliaryFields/0/value").asText());
        assertEquals("TIME", fields.at("/auxiliaryFields/1/label").asText());
        assertEquals("7:00 PM", fields.at("/auxiliaryFields/1/value").asText());
        assertEquals(1, fields.at("/auxiliaryFields/1/row").asInt());
        assertEquals(1, fields.at("/auxiliaryFields/2/row").asInt());
        assertEquals("PKTextAlignmentRight", fields.at("/auxiliaryFields/2/textAlignment").asText());
        assertEquals("2 of 2", fields.at("/auxiliaryFields/2/value").asText());
        var first = JSON.readTree(unzip(bundle.get("ticket-1.pkpass")).get("pass.json"));
        assertEquals("1 of 2", first.at("/eventTicket/auxiliaryFields/2/value").asText());
        assertEquals(1, description.path("featuredActions").size());
        assertEquals("viewSchedule", description.at("/featuredActions/0/type").asText());
        assertEquals("https://www.sportshub.net.au/user/organiser123", description.at("/featuredActions/0/url").asText());
        var details = new HashMap<String, String>();
        fields.get("backFields").forEach(item -> details.put(item.get("key").asText(), item.get("value").asText()));
        assertEquals(data.event().getLocation(), details.get("location"));
        assertEquals("https://maps.apple.com/?q=15a+Day+Road%2C+Cheltenham", details.get("directions"));
        assertEquals("https://www.sportshub.net.au/user/organiser123", details.get("organiser profile"));
        assertEquals("General Admission", details.get("ticket"));
        assertEquals("Thu 1 Jan 2099, 7:00 PM", details.get("schedule"));
        assertTrue(ApplePasses.loadIntermediate().getSubjectX500Principal().getName().contains("OU=G4"));
        var cms = new CMSSignedData(new CMSProcessableByteArray(pass.get("manifest.json")), pass.get("signature"));
        assertTrue(cms.getSignerInfos().getSigners().iterator().next()
                .verify(new JcaSimpleSignerInfoVerifierBuilder().build(cert)));
        data.event().setOrganiserId(null);
        data.event().setLocation(" ");
        var single = unzip(apple.download(new WalletOrder(data.order(), data.event(), data.tickets().subList(0, 1))));
        var singlePass = JSON.readTree(single.get("pass.json"));
        assertEquals("Volleyball", singlePass.at("/eventTicket/primaryFields/0/value").asText());
        assertTrue(singlePass.at("/eventTicket/secondaryFields").isEmpty());
        assertFalse(singlePass.has("featuredActions"));
        assertEquals(1, singlePass.at("/eventTicket/auxiliaryFields").size());
        assertEquals("TIME", singlePass.at("/eventTicket/auxiliaryFields/0/label").asText());
        assertFalse(singlePass.at("/eventTicket/backFields").findValuesAsText("key").contains("organiser profile"));
        assertEquals("first", singlePass.path("serialNumber").asText());
    }

    @Test
    public void googleReturnsJsonForTheOrderPageAndRedirectsEmailLinks() throws Exception {
        var request = mock(HttpRequest.class);
        var response = mock(com.google.cloud.functions.HttpResponse.class);
        var data = sample();
        var google = mock(GooglePasses.class);
        String saveUrl = "https://pay.google.com/gp/v/save/test";
        when(request.getMethod()).thenReturn("GET");
        when(request.getFirstQueryParameter("orderId")).thenReturn(Optional.of(ID));
        when(request.getFirstQueryParameter("platform")).thenReturn(Optional.of("google"));
        when(request.getFirstQueryParameter("token")).thenReturn(Optional.of("proof"));
        when(google.saveUrl(data)).thenReturn(saveUrl);
        var endpoint = new WalletPassEndpoint();
        try (var links = mockStatic(WalletLinks.class);
             var orders = mockStatic(WalletOrder.class);
             var provider = mockStatic(GooglePasses.class)) {
            links.when(() -> WalletLinks.valid(ID, "google", "proof")).thenReturn(true);
            orders.when(() -> WalletOrder.load(ID)).thenReturn(Optional.of(data));
            provider.when(GooglePasses::configured).thenReturn(google);

            endpoint.service(request, response);
            verify(response).appendHeader("Location", saveUrl);
            verify(response).setStatusCode(302);

            var page = mock(com.google.cloud.functions.HttpResponse.class);
            var body = new StringWriter();
            var writer = new BufferedWriter(body);
            when(page.getWriter()).thenReturn(writer);
            when(request.getFirstQueryParameter("format")).thenReturn(Optional.of("json"));
            endpoint.service(request, page);
            writer.flush();
            verify(page).appendHeader("Access-Control-Allow-Origin", "*");
            verify(page).setContentType("application/json");
            verify(page, never()).setStatusCode(302);
            assertEquals(saveUrl, JSON.readTree(body.toString()).get("saveUrl").asText());
        }
    }

    @Test
    public void googleUsesFirebaseAdminAccountAndRequiresAnIssuer() throws Exception {
        var firestore = mock(Firestore.class, RETURNS_DEEP_STUBS);
        var admin = mock(ServiceAccountCredentials.class);
        when(firestore.getOptions().getCredentialsProvider().getCredentials()).thenReturn(admin);
        try (var env = mockStatic(Global.class); var firebase = mockStatic(FirebaseService.class)) {
            firebase.when(FirebaseService::getFirestore).thenReturn(firestore);
            try {
                GooglePasses.configured();
                fail("Missing issuer should stop the request before authentication");
            } catch (IllegalStateException expected) {
                firebase.verifyNoInteractions();
            }
            env.when(() -> Global.getEnv("GOOGLE_WALLET_ISSUER_ID")).thenReturn("123456789");
            var google = GooglePasses.configured();
            assertEquals("123456789", google.issuer());
            assertSame(admin, google.account());
        }
    }

    @Test
    public void applePosterUsesMatchingLogosAndColours() throws Exception {
        for (boolean black : List.of(true, false)) {
            var photo = new PassPhoto(null, black ? "#eeeeee" : "#111111", black ? "#000000" : "#ffffff", "");
            var layout = new ApplePosterTicket(photo, new byte[] { 1 });
            var assets = new HashMap<String, byte[]>();
            layout.addAssets(assets);
            assertArrayEquals(layout.artwork(), assets.get("artwork.png"));
            for (String suffix : List.of(".png", "@2x.png", "@3x.png")) {
                assertArrayEquals(ApplePasses.readAsset((black ? "black/" : "") + "primaryLogo" + suffix),
                        assets.get("primaryLogo" + suffix));
                assertEquals(black, assets.containsKey("logo" + suffix));
            }
            var pass = new HashMap<String, Object>();
            layout.apply(pass, sample(), 0, List.of());
            assertEquals(black ? "rgb(0, 0, 0)" : "rgb(255, 255, 255)", pass.get("foregroundColor"));
            assertEquals(pass.get("foregroundColor"), pass.get("labelColor"));
            assertEquals("15a Day Road", JSON.valueToTree(pass).at("/semantics/venueName").asText());
        }
    }

    @Test
    public void applePosterHandlesMissingNameAndVenue() {
        var data = sample();
        data.event().setName(null);
        data.event().setLocation(null);
        var pass = new HashMap<String, Object>();
        new ApplePosterTicket(new PassPhoto(null, "#ffffff", "#000000", ""), new byte[0])
                .apply(pass, data, 0, List.of());
        var result = JSON.valueToTree(pass);
        assertEquals("", result.at("/semantics/eventName").textValue());
        assertEquals("", result.at("/posterGeneric/primaryFields/0/value").textValue());
        assertEquals("", result.at("/generic/primaryFields/0/value").textValue());
        assertFalse(result.path("semantics").has("venueName"));
        assertEquals(List.of(), JSON.convertValue(result.at("/posterGeneric/footerFields"), List.class));
    }

    @Test
    public void googleUsesBlackBackgroundAndWideWordmark() {
        var event = JSON.valueToTree(GooglePasses.eventClass(sample(), "class", false));
        assertEquals("#090909", event.path("hexBackgroundColor").asText());
        assertTrue(event.at("/wideLogo/sourceUri/uri").asText().endsWith("/images/wallet/sportshub-wide.png"));
    }

    @Test
    public void googleTicketUsesFullQrValueAndEndOfDay() {
        var data = sample();
        var object = JSON.valueToTree(GooglePasses.ticketObject(data, data.tickets().get(0), "id", "class"));
        assertEquals("first", object.at("/barcode/value").asText());
        assertEquals("QR_CODE", object.at("/barcode/type").asText());
        assertEquals("2099-01-01T12:59:59Z", object.at("/validTimeInterval/end/date").asText());
    }

    private GooglePasses google(HttpClient client) throws Exception {
        var account = mock(ServiceAccountCredentials.class);
        var scoped = mock(GoogleCredentials.class);
        when(account.createScoped(List.of("https://www.googleapis.com/auth/wallet_object.issuer"))).thenReturn(scoped);
        when(scoped.refreshAccessToken()).thenReturn(new AccessToken("test", DATE.toDate()));
        when(account.getClientEmail()).thenReturn("test@example.org");
        when(account.sign(any())).thenReturn(new byte[256]);
        var response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(409, 200, 409);
        when(client.send(any(), any())).thenReturn(response);
        return new GooglePasses(account, "issuer", client);
    }

    @Test
    public void googleMatchesTheClassLogoToThePhotoOnEveryTicket() throws Exception {
        var data = sample();
        data.event().setOrganiserId("owner");
        for (boolean black : List.of(true, false)) {
            var client = mock(HttpClient.class);
            var photo = new PassPhoto(null, black ? "#fafafa" : "#121212", black ? "#000000" : "#ffffff",
                    "https://example.org/poster.png");
            try (var photos = mockStatic(PassPhoto.class)) {
                photos.when(() -> PassPhoto.find("owner")).thenReturn(Optional.of(photo));
                google(client).saveUrl(data);
            }
            var requests = org.mockito.ArgumentCaptor.forClass(java.net.http.HttpRequest.class);
            verify(client, times(3)).send(requests.capture(), any());
            var bodies = new ArrayList<com.fasterxml.jackson.databind.JsonNode>();
            for (var request : requests.getAllValues()) {
                var subscriber = HttpResponse.BodySubscribers.ofByteArray();
                request.bodyPublisher().orElseThrow().subscribe(new java.util.concurrent.Flow.Subscriber<java.nio.ByteBuffer>() {
                    public void onSubscribe(java.util.concurrent.Flow.Subscription subscription) { subscriber.onSubscribe(subscription); }
                    public void onNext(java.nio.ByteBuffer item) { subscriber.onNext(List.of(item)); }
                    public void onError(Throwable error) { subscriber.onError(error); }
                    public void onComplete() { subscriber.onComplete(); }
                });
                bodies.add(JSON.readTree(subscriber.getBody().toCompletableFuture().get()));
            }
            var event = bodies.get(0);
            assertTrue(event.at("/wideLogo/sourceUri/uri").asText()
                    .endsWith(black ? "/sportshub-wide-black.png" : "/sportshub-wide.png"));
            assertEquals(black ? "issuer.light_event_event" : "issuer.event_event", event.get("id").asText());
            for (var ticket : bodies.subList(1, 3)) {
                assertEquals(event.get("id"), ticket.get("classId"));
                assertEquals(photo.background(), ticket.get("hexBackgroundColor").asText());
                assertEquals(photo.posterUrl(), ticket.at("/heroImage/sourceUri/uri").asText());
            }
        }
    }

    @Test
    public void googleReportsOnlyKnownErrorCodesAndTheFailedOperation() throws Exception {
        var client = mock(HttpClient.class);
        var google = google(client);
        var response = mock(HttpResponse.class);
        when(client.send(any(), any())).thenReturn(response);
        when(response.statusCode()).thenReturn(403, 409, 400, 502);
        when(response.body()).thenReturn(
                """
                {"error":{"status":"PERMISSION_DENIED","message":"private",
                          "details":[{"reason":"SERVICE_DISABLED"}]}}
                """,
                """
                {"error":{"status":"INVALID_ARGUMENT","errors":[{"reason":"private"}]}}
                """,
                "<html>private</html>");

        assertGoogleFailure(google, "operation=eventTicketClass googleHttpStatus=403 reason=SERVICE_DISABLED");
        assertGoogleFailure(google, "operation=eventTicketObject googleHttpStatus=400 reason=INVALID_ARGUMENT");
        assertGoogleFailure(google, "operation=eventTicketClass googleHttpStatus=502 reason=unknown");
    }

    @Test
    public void googleDistinguishesNetworkAndTokenErrorsWithoutLoggingMessages() throws Exception {
        var client = mock(HttpClient.class);
        var google = google(client);
        when(client.send(any(), any())).thenThrow(new java.net.http.HttpTimeoutException("private"));
        assertGoogleFailure(google, "operation=eventTicketClass error=HttpTimeoutException");

        var scoped = google.account().createScoped(List.of("https://www.googleapis.com/auth/wallet_object.issuer"));
        when(scoped.refreshAccessToken()).thenThrow(new IOException("private"));
        assertGoogleFailure(google, "operation=refreshAccessToken error=IOException");
    }

    private void assertGoogleFailure(GooglePasses google, String expected) throws Exception {
        try {
            google.saveUrl(sample());
            fail("Expected Google Wallet to fail");
        } catch (GooglePasses.Failure failure) {
            assertEquals(expected, failure.getMessage());
        }
    }

    @Test
    public void googleReusesExistingResourcesAndSignsReferences() throws Exception {
        var client = mock(HttpClient.class);
        var google = google(client);
        String url = google.saveUrl(sample());
        String[] jwt = url.substring(url.lastIndexOf('/') + 1).split("\\.");
        var claims = JSON.readTree(Base64.getUrlDecoder().decode(jwt[1]));
        assertEquals("test@example.org", claims.get("iss").asText());
        verify(google.account()).sign(any());
        assertEquals("savetowallet", claims.get("typ").asText());
        var objects = claims.at("/payload/eventTicketObjects");
        assertEquals(2, objects.size());
        assertEquals("issuer.ticket_second", objects.get(1).get("id").asText());
        assertEquals(1, objects.get(0).size());
        verify(client, times(3)).send(any(), any());
    }
}
