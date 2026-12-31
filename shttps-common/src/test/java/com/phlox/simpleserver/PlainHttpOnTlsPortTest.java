package com.phlox.simpleserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.simpleserver.SHTTPSConfig.WhiteListMode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.Set;
import java.util.function.Consumer;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/** Clients that speak plain HTTP to a server with TLS on. */
class PlainHttpOnTlsPortTest {
    @TempDir
    Path temp;

    private LiveServer start(Consumer<SHTTPSConfig> configure) throws Exception {
        return LiveServer.start(temp, config -> {
            config.setUseTLS(true);
            configure.accept(config);
        });
    }

    /** @return all the server sends until it closes the connection */
    private static String ask(LiveServer server, String request) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", server.port)) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(request.getBytes(StandardCharsets.ISO_8859_1));
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
        } catch (SocketException e) {
            return "";//closed with our request unread
        }
    }

    private static String get(LiveServer server, String target, String host) throws IOException {
        return ask(server, "GET " + target + " HTTP/1.1\r\nHost: " + host + "\r\n\r\n");
    }

    private static void assertRedirected(String expected, String response) {
        assertTrue(response.startsWith("HTTP/1.1 307 "), response);
        assertEquals(expected, LiveServer.header(response.replace("\r", ""), "Location"));
    }

    private static String getOverTls(LiveServer server) throws Exception {
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, new TrustManager[]{new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] chain, String type) { }
            @Override public void checkServerTrusted(X509Certificate[] chain, String type) { }
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }}, null);
        try (SSLSocket socket = (SSLSocket) context.getSocketFactory().createSocket("127.0.0.1", server.port)) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write("GET /secret.txt HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n"
                    .getBytes(StandardCharsets.US_ASCII));
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void isRedirectedAndNothingElse() throws Exception {
        try (LiveServer server = start(config -> { })) {
            Files.writeString(server.root.resolve("secret.txt"), "the secret");
            String response = get(server, "/secret.txt?a=b%20c", "127.0.0.1:" + server.port);
            assertRedirected("https://127.0.0.1:" + server.port + "/secret.txt?a=b%20c", response);
            assertFalse(response.contains("the secret"), response);
            assertTrue(getOverTls(server).endsWith("the secret"));
        }
    }

    @Test
    void uploadsAreRefused() throws Exception {
        try (LiveServer server = start(config -> { })) {
            String response = ask(server, "PUT /new.txt HTTP/1.1\r\nHost: 127.0.0.1:" + server.port +
                    "\r\nContent-Length: 100000\r\n\r\n" + "x".repeat(100_000));
            assertTrue(response.startsWith("HTTP/1.1 403 "), response);
            assertFalse(Files.exists(server.root.resolve("new.txt")));
        }
    }

    /** The router leads port 80 here as well, and what is left of that is a Host without a port. */
    @Test
    void theDomainNameLeadsToItsExternalPort() throws Exception {
        try (LiveServer server = start(config -> config.setExternalHost("home.example.com"))) {
            assertRedirected("https://home.example.com:" + server.port + "/", get(server, "/", "Home.example.com")
                    .replace("Home", "home"));
            server.config.setExternalPort(443);
            assertRedirected("https://home.example.com/", get(server, "/", "home.example.com"));
            assertRedirected("https://other.example.com:80/", get(server, "/", "other.example.com"));
        }
    }

    @Test
    void filtersComeFirst() throws Exception {
        try (LiveServer server = start(config -> config.setVerifyHost(true))) {
            assertEquals("", get(server, "/", "evil.example"));
            assertRedirected("https://localhost:" + server.port + "/", get(server, "/", "localhost:" + server.port));
        }
    }

    @Test
    void clientsThatAreNotAllowedGetNoAnswer() throws Exception {
        try (LiveServer server = start(config -> config.setWhiteListMode(Set.of(WhiteListMode.PREDEFINED)))) {
            assertEquals("", get(server, "/", "127.0.0.1:" + server.port));
        }
    }

    @Test
    void whatIsNotHttpEitherIsABadRequest() throws Exception {
        try (LiveServer server = start(config -> { })) {
            assertTrue(ask(server, "SSH-2.0-OpenSSH_9.6\r\n").startsWith("HTTP/1.1 400 "));
        }
    }

    @Test
    void aSilentClientHoldsUpNeitherTheOthersNorTheEnd() throws Exception {
        try (LiveServer server = start(config -> { }); Socket silent = new Socket("127.0.0.1", server.port)) {
            assertRedirected("https://h:1/", get(server, "/", "h:1"));
            assertTimeoutPreemptively(Duration.ofSeconds(5), () -> SHTTPSApp.getInstance().stopServer());
            silent.setSoTimeout(5_000);
            try {
                assertEquals(-1, silent.getInputStream().read());
            } catch (SocketException e) {
                //closed all the same
            }
        }
    }

    /** Without TLS it is what the server speaks anyway. */
    @Test
    void withoutTlsThereIsNoRedirect() throws Exception {
        try (LiveServer server = LiveServer.start(temp, config -> { })) {
            Files.writeString(server.root.resolve("a.txt"), "hello");
            assertTrue(ask(server, "GET /a.txt HTTP/1.1\r\nHost: h\r\nConnection: close\r\n\r\n").endsWith("hello"));
        }
    }
}
