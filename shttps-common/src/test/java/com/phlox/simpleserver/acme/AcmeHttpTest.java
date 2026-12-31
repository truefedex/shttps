package com.phlox.simpleserver.acme;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** The real thing over a real connection: what the platform's client makes of these requests. */
class AcmeHttpTest {
    private final AcmeHttp http = new AcmeHttp.Default();
    private HttpServer server;
    private String url;
    private int code = 200;
    private String answer = "";
    private String method, received, contentType;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        url = "http://localhost:" + server.getAddress().getPort() + "/";
        server.createContext("/", exchange -> {
            method = exchange.getRequestMethod();
            contentType = exchange.getRequestHeaders().getFirst("Content-Type");
            received = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("replay-nonce", "abc");
            exchange.getResponseHeaders().add("Retry-After", "5");
            exchange.getResponseHeaders().add("Location", "https://elsewhere.test/");
            if (code == 401) exchange.getResponseHeaders().add("WWW-Authenticate", "Token");
            byte[] body = answer.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(code, body.length == 0 || method.equals("HEAD") ? -1 : body.length);
            if (body.length > 0 && !method.equals("HEAD")) exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void sendsBodiesAndReadsHeaders() throws Exception {
        for (String verb : new String[]{"POST", "PUT"}) {
            answer = "{\"a\":\"ü\"}";
            AcmeHttp.Response response = http.send(verb, url, Map.of("Content-Type", "application/jose+json"), "{\"b\":1}");
            assertEquals(verb, method);
            assertEquals("{\"b\":1}", received);
            assertEquals("application/jose+json", contentType);
            assertEquals(answer, response.body);
            assertEquals("abc", response.headers.get("Replay-Nonce"));
            assertEquals(5000, response.getRetryAfter());
        }
        assertEquals("abc", http.send("HEAD", url, Map.of(), null).headers.get("Replay-Nonce"));
        assertEquals("HEAD", method);
    }

    @Test
    void errorsAndRedirectsAreAnswersToo() throws Exception {
        answer = "{\"type\":\"x\"}";
        for (int status : new int[]{302, 400, 401, 403, 404, 429, 500, 503}) {
            code = status;
            AcmeHttp.Response response = http.send("POST", url, Map.of(), "{}");
            assertEquals(status, response.code);
            assertEquals(answer, response.body);
            assertEquals("https://elsewhere.test/", response.headers.get("Location"));
        }
        answer = "";
        code = 500;
        assertEquals("", http.send("GET", url, Map.of(), null).body);
    }

    @Test
    void aChainOfCertificatesFitsButNotJustAnything() throws Exception {
        answer = "x".repeat(20_000);
        assertEquals(answer, http.send("GET", url, Map.of(), null).body);
        answer = "x".repeat(300_000);
        assertThrows(IOException.class, () -> http.send("GET", url, Map.of(), null));
    }

    @Test
    void tokensOnlyTravelEncrypted() {
        assertNull(method);
        assertThrows(IOException.class, () -> http.send("GET", "http://example.org/", Map.of(), null));
    }
}
