package com.phlox.simpleserver.ddns;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The real client against a provider on loopback. */
@Timeout(30)
public class DdnsHttpTest {
    private final DdnsHttp http = new DdnsHttp.Default();
    private final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    private HttpServer server;
    private String base;
    private int code = 200;
    private volatile String received;
    private String body = "good 203.0.113.7";

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " " +
                    exchange.getRequestHeaders().getFirst("Authorization") + " " +
                    exchange.getRequestHeaders().getFirst("User-Agent"));
            received = exchange.getRequestHeaders().getFirst("Content-Type") + " " +
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (code == 302) exchange.getResponseHeaders().set("Location", base + "/elsewhere");
            if (code == 429) exchange.getResponseHeaders().set("Retry-After", "600");
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(code, bytes.length == 0 ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void sendsWhatItIsGiven() throws Exception {
        DdnsHttp.Response response = http.get(base + "/nic/update?hostname=a&myip=b", "Agent/1 x@y", "Basic abc");
        assertEquals(200, response.code);
        assertEquals("good 203.0.113.7", response.body);
        assertEquals(List.of("GET /nic/update?hostname=a&myip=b Basic abc Agent/1 x@y"), requests);
    }

    @Test
    void sendsABody() throws Exception {
        assertEquals(200, http.send("POST", base + "/batch", "a", "Bearer abc", "{\"a\":\"ü\"}").code);
        assertEquals(List.of("POST /batch Bearer abc a"), requests);
        assertEquals("application/json {\"a\":\"ü\"}", received);
    }

    @Test
    void theReasonForARefusalIsRead() throws Exception {
        code = 401;
        body = "badauth";
        DdnsHttp.Response response = http.get(base + "/", "a", "Basic abc");
        assertEquals(401, response.code);
        assertEquals("badauth", response.body);
        assertEquals(1, requests.size(), "sent once, without an attempt to authenticate in another way");
    }

    @Test
    void credentialsDoNotFollowARedirect() throws Exception {
        code = 302;
        assertEquals(302, http.get(base + "/", "a", "Basic abc").code);
        assertEquals(1, requests.size());
    }

    @Test
    void retryAfterIsPassedOn() throws Exception {
        code = 429;
        body = "";
        assertEquals("600", http.get(base + "/", "a", null).retryAfter);
    }

    @Test
    void aHugeAnswerIsCutOff() throws Exception {
        body = "x".repeat(1_000_000);
        assertTrue(http.get(base + "/", "a", null).body.length() < 100_000);
    }

    @Test
    void nobodyThere() {
        server.stop(0);
        assertThrows(IOException.class, () -> http.get(base + "/", "a", null));
    }
}
