package com.phlox.simpleserver.ddns;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

/** Pointing a name at Cloudflare to an address: what is changed, and above all what is not. */
public class CloudflareTest {
    private static final String IP = "203.0.113.7";

    private final FakeCloudflare cloudflare = new FakeCloudflare();
    private String retryAfter = null;

    private final DdnsHttp http = (method, url, userAgent, authorization, json) -> {
        assertEquals("agent", userAgent);
        assertTrue(url.startsWith(FakeCloudflare.API), url);
        assertFalse(url.contains(FakeCloudflare.TOKEN));
        try {
            String body = cloudflare.answer(method, url, authorization, json);
            return new DdnsHttp.Response(cloudflare.lastStatus(), body, retryAfter);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    };

    private static DdnsRequest request(String host, String token) {
        return new DdnsRequest(DdnsProvider.CLOUDFLARE, host, "", "", token, "");
    }

    private DdnsRequest.Outcome update(String host) throws IOException {
        DdnsRequest request = request(host, FakeCloudflare.TOKEN);
        assertNull(request.getProblem());
        return request.send(http, "agent", IP);
    }

    @Test
    void onlyTheAddressOfTheRecordChanges() throws IOException {
        String zone = cloudflare.addZone("example.com", "active");
        JSONObject record = cloudflare.addRecord(zone, "A", "home.example.com", "198.51.100.1")
                .put("proxied", true).put("ttl", 300).put("comment", "mine");
        cloudflare.addRecord(zone, "AAAA", "home.example.com", "2001:db8::1");
        cloudflare.addRecord(zone, "A", "example.com", "198.51.100.1");
        cloudflare.addRecord(zone, "MX", "home.example.com", "mail.example.com");

        assertNull(update("home.example.com").error);
        assertEquals(IP, record.getString("content"));
        assertTrue(record.getBoolean("proxied"));
        assertEquals(300, record.getInt("ttl"));
        assertEquals("mine", record.getString("comment"));
        assertEquals(List.of("198.51.100.1"), cloudflare.contents("A", "example.com"));
        assertEquals(List.of("2001:db8::1"), cloudflare.contents("AAAA", "home.example.com"));
        assertEquals(4, cloudflare.records.size());
        assertEquals(1, cloudflare.writes());

        assertNull(update("home.example.com").error);
        assertEquals(1, cloudflare.writes(), "it is right already");
    }

    @Test
    void aMissingRecordIsCreatedWithoutTheProxy() throws IOException {
        cloudflare.addZone("example.co.uk", "active");
        assertNull(update("a.b.example.co.uk").error);
        assertEquals(List.of(IP), cloudflare.contents("A", "a.b.example.co.uk"));
        assertFalse(cloudflare.records.values().iterator().next().getBoolean("proxied"));
    }

    @Test
    void theClosestDomainThatIsInUseIsTheOne() throws IOException {
        cloudflare.addZone("example.com", "active");
        cloudflare.addZone("sub.example.com", "moved");
        String right = cloudflare.addZone("sub.example.com", "active");
        cloudflare.addZone("sub.example.com", "pending");
        assertNull(update("home.sub.example.com").error);
        assertEquals(right, cloudflare.records.values().iterator().next().getString("zone"));
        assertNull(update("example.com").error);
        assertEquals(List.of(IP), cloudflare.contents("A", "example.com"), "the domain itself");
    }

    @Test
    void oneOfSeveralAddressesIsNotGuessed() throws IOException {
        String zone = cloudflare.addZone("example.com", "active");
        cloudflare.addRecord(zone, "A", "home.example.com", "198.51.100.1");
        cloudflare.addRecord(zone, "A", "home.example.com", "198.51.100.2");
        assertEquals(DdnsError.SEVERAL_ADDRESSES, update("home.example.com").error);
        assertEquals(0, cloudflare.writes());
    }

    @Test
    void refusalsAreToldApart() throws IOException {
        assertEquals(DdnsError.UNKNOWN_HOST, update("home.example.com").error);
        String zone = cloudflare.addZone("example.com", "active");
        assertEquals(DdnsError.BAD_AUTH, request("home.example.com", "another-token").send(http, "agent", IP).error);
        assertEquals(DdnsError.BAD_AUTH, request("home.example.com", "x").send(http, "agent", IP).error, "HTTP 400");
        cloudflare.mayEdit = false;
        assertEquals(DdnsError.BAD_AUTH, update("home.example.com").error);
        cloudflare.mayEdit = true;
        cloudflare.addRecord(zone, "CNAME", "home.example.com", "elsewhere.example.net");
        DdnsRequest.Outcome refused = update("home.example.com");
        assertEquals(DdnsError.REJECTED, refused.error);
        assertEquals("HTTP 400, error 81053", refused.detail);

        cloudflare.status = 502;
        assertEquals(DdnsError.PROVIDER_FAILURE, update("home.example.com").error);
        cloudflare.status = 429;
        retryAfter = "600";
        assertEquals(DdnsError.RATE_LIMITED, update("home.example.com").error);
        assertEquals(600_000, update("home.example.com").delayMs);
    }

    @Test
    void whatIsNotCloudflareIsNotBelieved() throws IOException {
        for (String body : new String[]{"<html>log in to the hotel Wi-Fi</html>", "{}", "{\"success\":true}"}) {
            DdnsHttp portal = (method, url, userAgent, authorization, json) -> new DdnsHttp.Response(200, body, null);
            assertEquals(DdnsError.UNEXPECTED_ANSWER,
                    request("home.example.com", FakeCloudflare.TOKEN).send(portal, "agent", IP).error, body);
        }
    }

    @Test
    void theSettingsNeedAFullNameAndAToken() {
        assertEquals(DdnsError.BAD_HOST, request("home", "t").getProblem());
        assertEquals(DdnsError.BAD_HOST, request("192.0.2.1", "t").getProblem());
        assertEquals(DdnsError.BAD_SETTINGS, request("home.example.com", " ").getProblem());
        assertFalse(request("home.example.com", FakeCloudflare.TOKEN).getStateKey().contains(FakeCloudflare.TOKEN));
        assertEquals(DdnsProvider.CLOUDFLARE, DdnsProvider.fromId("cloudflare"));
    }
}
