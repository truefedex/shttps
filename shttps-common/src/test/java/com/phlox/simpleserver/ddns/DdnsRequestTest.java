package com.phlox.simpleserver.ddns;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** What is sent to each provider, and what is made of the answers. */
public class DdnsRequestTest {
    private static final String IP = "203.0.113.7";

    private static DdnsRequest request(DdnsProvider provider, String host) {
        return new DdnsRequest(provider, host, "ddns.example.org", "me", "s3cret+&", "");
    }

    private static DdnsRequest custom(String url) {
        return new DdnsRequest(DdnsProvider.CUSTOM_URL, "home.example.org", "", "", "", url);
    }

    private static DdnsRequest.Outcome answer(DdnsProvider provider, int code, String body) {
        return request(provider, "home.example.org").interpret(new DdnsHttp.Response(code, body, null));
    }

    @Test
    void duckDnsTakesTheNameWithoutItsDomainAndNoCredentialsInAHeader() {
        DdnsRequest request = request(DdnsProvider.DUCKDNS, "myhome.duckdns.org");
        assertNull(request.getProblem());
        assertEquals("https://www.duckdns.org/update?domains=myhome&token=s3cret%2B%26&ip=" + IP,
                request.buildUrl(IP));
        assertNull(request.buildAuthorization());
        assertTrue(request(DdnsProvider.DUCKDNS, "files.myhome.duckdns.org").buildUrl(IP)
                .contains("domains=myhome&"), "a name below another one shares its record");
    }

    @Test
    void dynDns2SendsTheAddressAndTheCredentials() {
        DdnsRequest request = request(DdnsProvider.NOIP, "home.example.org");
        assertNull(request.getProblem());
        assertEquals("https://dynupdate.no-ip.com/nic/update?hostname=home.example.org&myip=" + IP,
                request.buildUrl(IP));
        assertEquals("Basic " + Base64.getEncoder().encodeToString(
                "me:s3cret+&".getBytes(StandardCharsets.UTF_8)), request.buildAuthorization());
    }

    @Test
    void deSecKeepsTheIPv6RecordAndUsesTheNameAsTheUser() {
        DdnsRequest request = request(DdnsProvider.DESEC, "home.dedyn.io");
        assertEquals("https://update.dedyn.io/?hostname=home.dedyn.io&myip=" + IP + "&myipv6=preserve",
                request.buildUrl(IP));
        assertEquals("Basic " + Base64.getEncoder().encodeToString(
                "home.dedyn.io:s3cret+&".getBytes(StandardCharsets.UTF_8)), request.buildAuthorization());
    }

    @ParameterizedTest
    @CsvSource({
            "ddns.example.org,                     https://ddns.example.org/nic/update?hostname=",
            "https://ddns.example.org,             https://ddns.example.org/nic/update?hostname=",
            "https://ddns.example.org/,            https://ddns.example.org/nic/update?hostname=",
            "https://ddns.example.org:8443/up,     https://ddns.example.org:8443/up?hostname=",
            "https://ddns.example.org/up?system=x, https://ddns.example.org/up?system=x&hostname=",
    })
    void theServerMayBeGivenAsABareName(String server, String expectedStart) {
        DdnsRequest request = new DdnsRequest(DdnsProvider.DYNDNS2, "home.example.org", server, "me", "s", "");
        assertNull(request.getProblem());
        assertTrue(request.buildUrl(IP).startsWith(expectedStart), request.buildUrl(IP));
    }

    @Test
    void aCustomUrlGetsItsPlaceholdersFilledIn() {
        DdnsRequest request = custom("https://dynv6.com/api/update?zone={host}&token=t&ipv4={ip}");
        assertNull(request.getProblem());
        assertEquals("https://dynv6.com/api/update?zone=home.example.org&token=t&ipv4=" + IP,
                request.buildUrl(IP));
    }

    @Test
    void credentialsNeverTravelInClearText() {
        assertEquals(DdnsError.BAD_SETTINGS, custom("http://example.org/?ip={ip}").getProblem());
        assertEquals(DdnsError.BAD_SETTINGS, custom("").getProblem());
        assertEquals(DdnsError.BAD_SETTINGS, custom("not a url").getProblem());
        assertEquals(DdnsError.BAD_SETTINGS, new DdnsRequest(DdnsProvider.DYNDNS2, "home.example.org",
                "http://ddns.example.org", "me", "s", "").getProblem());
        assertEquals(DdnsError.BAD_SETTINGS, new DdnsRequest(DdnsProvider.DYNDNS2, "home.example.org",
                "", "me", "s", "").getProblem());
    }

    @Test
    void settingsThatCannotWorkAreNotSent() {
        assertEquals(DdnsError.BAD_HOST, request(DdnsProvider.NOIP, "").getProblem());
        assertEquals(DdnsError.BAD_HOST, request(DdnsProvider.NOIP, "home").getProblem());
        assertEquals(DdnsError.BAD_HOST, request(DdnsProvider.NOIP, IP).getProblem());
        assertEquals(DdnsError.BAD_HOST, request(DdnsProvider.DUCKDNS, "home.example.org").getProblem());
        assertEquals(DdnsError.BAD_SETTINGS,
                new DdnsRequest(DdnsProvider.NOIP, "a.example.org", "", " ", "s", "").getProblem());
        assertEquals(DdnsError.BAD_SETTINGS,
                new DdnsRequest(DdnsProvider.DUCKDNS, "a.duckdns.org", "", "", " ", "").getProblem());
        assertNull(custom("https://example.org/?ip={ip}").getProblem());
    }

    @Test
    void duckDnsReportsAnErrorWithA200() {
        assertNull(answer(DdnsProvider.DUCKDNS, 200, "OK").error);
        assertEquals(DdnsError.REJECTED, answer(DdnsProvider.DUCKDNS, 200, "KO").error);
        assertEquals(DdnsError.UNEXPECTED_ANSWER, answer(DdnsProvider.DUCKDNS, 200, "<html>").error);
        assertEquals(DdnsError.PROVIDER_FAILURE, answer(DdnsProvider.DUCKDNS, 502, "OK").error);
    }

    @ParameterizedTest
    @CsvSource({
            "200, good 203.0.113.7,     ",
            "200, nochg 203.0.113.7,    ",
            "200, good,                 ",
            "401, badauth,              BAD_AUTH",
            "200, badauth,              BAD_AUTH",
            "401, '',                   BAD_AUTH",
            "403, Forbidden,            BAD_AUTH",
            "200, nohost,               UNKNOWN_HOST",
            "404, nohost,               UNKNOWN_HOST",
            "200, notfqdn,              UNKNOWN_HOST",
            "200, abuse,                BLOCKED",
            "200, badagent,             BLOCKED",
            "200, !donator,             PAID_FEATURE",
            "200, 911,                  PROVIDER_FAILURE",
            "500, good,                 PROVIDER_FAILURE",
            "302, '',                   UNEXPECTED_ANSWER",
            "200, <html>,               UNEXPECTED_ANSWER",
            "400, what,                 REJECTED",
    })
    void dynDns2Answers(int code, String body, DdnsError expected) {
        assertEquals(expected, answer(DdnsProvider.NOIP, code, body).error);
    }

    @Test
    void aCustomUrlIsJudgedByItsStatusOnly() {
        assertNull(answer(DdnsProvider.CUSTOM_URL, 204, "").error);
        assertNull(answer(DdnsProvider.CUSTOM_URL, 200, "whatever").error);
        assertEquals(DdnsError.BAD_AUTH, answer(DdnsProvider.CUSTOM_URL, 401, "").error);
        assertEquals(DdnsError.REJECTED, answer(DdnsProvider.CUSTOM_URL, 404, "").error);
        assertEquals(DdnsError.UNEXPECTED_ANSWER, answer(DdnsProvider.CUSTOM_URL, 301, "").error);
    }

    @Test
    void retryAfterIsRespectedWithinReason() {
        DdnsRequest request = request(DdnsProvider.DESEC, "home.dedyn.io");
        assertEquals(DdnsError.RATE_LIMITED, request.interpret(new DdnsHttp.Response(429, "", null)).error);
        assertEquals(300_000, request.interpret(new DdnsHttp.Response(429, "", null)).delayMs);
        assertEquals(300_000, request.interpret(new DdnsHttp.Response(429, "", "5")).delayMs);
        assertEquals(600_000, request.interpret(new DdnsHttp.Response(429, "", "600")).delayMs);
        assertEquals(86_400_000, request.interpret(
                new DdnsHttp.Response(429, "", "9223372036854775807")).delayMs);
        assertEquals(300_000, request.interpret(
                new DdnsHttp.Response(429, "", "Wed, 21 Oct 2026 07:28:00 GMT")).delayMs);
    }

    @ParameterizedTest
    @EnumSource(DdnsProvider.class)
    void theStateKeyHoldsNoSecret(DdnsProvider provider) {
        String key = new DdnsRequest(provider, "home.example.org", "ddns.example.org", "me",
                "s3cret", "https://example.org/?token=s3cret&ip={ip}").getStateKey();
        assertFalse(key.contains("s3cret"), key);
    }

    @ParameterizedTest
    @EnumSource(DdnsProvider.class)
    void aProviderIsFoundByItsId(DdnsProvider provider) {
        assertEquals(provider, DdnsProvider.fromId(provider.id));
    }

    @Test
    void anUnknownProviderIsTheDefaultOne() {
        assertEquals(DdnsProvider.DUCKDNS, DdnsProvider.fromId("gone"));
        assertEquals(DdnsProvider.DUCKDNS, DdnsProvider.fromId(null));
    }
}
