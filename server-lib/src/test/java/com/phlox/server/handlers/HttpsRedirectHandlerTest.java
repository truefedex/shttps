package com.phlox.server.handlers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.phlox.server.request.Request;
import com.phlox.server.request.RequestContext;
import com.phlox.server.responses.Response;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class HttpsRedirectHandlerTest {
    private final HttpsRedirectHandler handler =
            new HttpsRedirectHandler(host -> host.equals("home.example.com") ? 443 : 80);

    private Response ask(String method, String target, String... hosts) {
        Request request = new Request();
        request.method = method;
        request.rawPathAndQuery = target;
        for (String host : hosts) request.headers.add(Request.HEADER_HOST, host);
        return handler.handleRequest(new RequestContext(null), request);
    }

    @ParameterizedTest
    @CsvSource({
            "192.168.1.5:8080, https://192.168.1.5:8080/",
            "my_pc.local:8080, https://my_pc.local:8080/",
            "[fe80::1]:8080, https://[fe80::1]:8080/",
            "example.com:443, https://example.com/",
            //these have come through port 80
            "home.example.com, https://home.example.com/",
            "home.example.com:80, https://home.example.com/",
            "home.example.com:, https://home.example.com/",
            "192.168.1.5, https://192.168.1.5:80/",
            "[::1], https://[::1]:80/",
    })
    void goesToTheSameHostAndTheRightPort(String host, String expected) {
        Response response = ask("GET", "/", host);
        assertEquals(307, response.code);
        assertEquals(expected, response.headers.get("Location"));
    }

    @Test
    void theTargetStaysAsItWasSent() {
        String target = "//evil.example/a%20b/%2e%2e?x=%0d%0a&y={1}";
        assertEquals("https://h:8080" + target, ask("HEAD", target, "h:8080").headers.get("Location"));
    }

    @Test
    void browsersMustNotRememberIt() {
        Response response = ask("GET", "/", "h:8080");
        assertEquals("no-store", response.headers.get("Cache-Control"));
        assertEquals("close", response.headers.get("Connection"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a b", "user@host", "host/path", "host:x", "host:0", "host:99999", "::1", "[::1", "h\u00f6st"})
    void nonsenseIsNotRepeated(String host) {
        Response response = ask("GET", "/", host);
        assertEquals(400, response.code);
        assertNull(response.headers.get("Location"));
    }

    @Test
    void thereHasToBeOneHostAndAPath() {
        assertEquals(400, ask("GET", "/").code);
        assertEquals(400, ask("GET", "/", "a", "b").code);
        assertEquals(400, ask("GET", "http://other.example/", "a").code);
    }

    @ParameterizedTest
    @ValueSource(strings = {"POST", "PUT", "DELETE", "OPTIONS", "PROPFIND"})
    void whatMayCarryDataIsRefused(String method) {
        Response response = ask(method, "/", "h:8080");
        assertEquals(403, response.code);
        assertNull(response.headers.get("Location"));
    }
}
