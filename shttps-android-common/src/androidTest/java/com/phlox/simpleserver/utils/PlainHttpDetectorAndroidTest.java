package com.phlox.simpleserver.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.annotation.SuppressLint;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.phlox.server.SimpleHttpServer;
import com.phlox.server.handlers.HttpsRedirectHandler;
import com.phlox.server.responses.TextResponse;
import com.phlox.simpleserver.tls.SelfSignedCertificate;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Clients that speak plain HTTP to a TLS server, and the TLS clients next to them. All of it rests
 * on what is below the sockets of the platform, which differs between Android versions, so it is to
 * be run on one before Android 10 and on a recent one.
 */
@RunWith(AndroidJUnit4.class)
public class PlainHttpDetectorAndroidTest {
    private static final String PROTOCOL = "acme-tls/1";
    /** Several times what the socket buffers hold. */
    private static final String LONG_TEXT = String.join("", Collections.nCopies(500_000, "0123456789"));

    private final AtomicInteger requests = new AtomicInteger();
    private SimpleHttpServer server;
    private X509Certificate usual;
    private int port;

    @Before
    public void setUp() throws Exception {
        SelfSignedCertificate certificate = createCertificate("usual.example");
        usual = certificate.certificate;
        server = new SimpleHttpServer((context, request) -> {
            requests.incrementAndGet();
            //what has looked at the connection before is garbage by now, and must not close it
            for (int i = 0; i < 3; i++) {
                System.gc();
                System.runFinalization();
            }
            return new TextResponse(LONG_TEXT);
        }, null);
        server.compressionEnabled = false;
        server.protocolNegotiator = new ProtocolNegotiatorAndroid();
        server.plainHttpDetector = new PlainHttpDetectorAndroid();
        server.plainHttpHandler = new HttpsRedirectHandler(host -> 80);
        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        server.startListen(port, certificate.toKeyStore("x"), "x");
    }

    @After
    public void tearDown() {
        server.stopListen();
    }

    private static SelfSignedCertificate createCertificate(String host) throws Exception {
        return SelfSignedCertificate.forValidation(host, new byte[32], Instant.now());
    }

    private Socket connect() throws IOException {
        Socket socket = new Socket("127.0.0.1", port);
        socket.setSoTimeout(15_000);
        return socket;
    }

    private static String readAll(Socket socket) throws IOException {
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        InputStream input = socket.getInputStream();
        for (int count; (count = input.read(buffer)) >= 0; ) result.write(buffer, 0, count);
        return result.toString("ISO-8859-1");
    }

    private String askPlainly(String... parts) throws Exception {
        try (Socket socket = connect()) {
            for (String part : parts) {
                socket.getOutputStream().write(part.getBytes(StandardCharsets.ISO_8859_1));
                Thread.sleep(100);
            }
            return readAll(socket);
        } catch (SocketException e) {
            return "";//closed with our request unread
        }
    }

    @SuppressLint("CustomX509TrustManager")
    private static final class TrustAll implements X509TrustManager {
        @SuppressLint("TrustAllX509TrustManager")
        @Override public void checkClientTrusted(X509Certificate[] chain, String type) { }
        @SuppressLint("TrustAllX509TrustManager")
        @Override public void checkServerTrusted(X509Certificate[] chain, String type) { }
        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    }

    /** With a context of its own, or the session would be resumed with the certificate from before. */
    private SSLSocket connectWithTls(String protocol) throws Exception {
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, new TrustManager[]{new TrustAll()}, null);
        SSLSocket socket = (SSLSocket) context.getSocketFactory().createSocket("127.0.0.1", port);
        socket.setSoTimeout(15_000);
        if (protocol != null) {
            //there is no public way before Android 10
            byte[] name = protocol.getBytes(StandardCharsets.US_ASCII);
            byte[] list = new byte[name.length + 1];
            list[0] = (byte) name.length;
            System.arraycopy(name, 0, list, 1, name.length);
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                javax.net.ssl.SSLParameters parameters = socket.getSSLParameters();
                parameters.setApplicationProtocols(new String[]{protocol});
                socket.setSSLParameters(parameters);
            } else {
                socket.getClass().getMethod("setAlpnProtocols", byte[].class).invoke(socket, (Object) list);
            }
        }
        socket.startHandshake();
        return socket;
    }

    private static X509Certificate certificateOf(SSLSocket socket) throws Exception {
        return (X509Certificate) socket.getSession().getPeerCertificates()[0];
    }

    private void checkTlsClient() throws Exception {
        try (SSLSocket socket = connectWithTls(null)) {
            assertEquals(usual, certificateOf(socket));
            socket.getOutputStream().write("GET / HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n"
                    .getBytes(StandardCharsets.US_ASCII));
            String response = readAll(socket);
            assertTrue(response.startsWith("HTTP/1.1 200 "));
            assertTrue(response.endsWith("\r\n\r\n" + LONG_TEXT));
        }
    }

    @Test
    public void plainRequestsAreRedirected() throws Exception {
        for (int i = 0; i < 20; i++) {
            String response = askPlainly("GET /a?b=1 HTTP/1.1\r\nHost: h:8080\r\n\r\n");
            assertTrue(response, response.startsWith("HTTP/1.1 307 "));
            assertTrue(response, response.contains("\r\nLocation: https://h:8080/a?b=1\r\n"));
            assertTrue("nothing but the response: " + response, response.endsWith("\r\n\r\n"));
        }
        assertEquals(0, requests.get());
    }

    @Test
    public void aRequestMayComeInPieces() throws Exception {
        String response = askPlainly("G", "ET / HTTP/1.1\r\nHo", "st: h:8080\r\n", "\r\n");
        assertTrue(response, response.startsWith("HTTP/1.1 307 "));
    }

    @Test
    public void uploadsAreRefused() throws Exception {
        String response = askPlainly("PUT /a HTTP/1.1\r\nHost: h:8080\r\nContent-Length: 50000\r\n\r\n" +
                LONG_TEXT.substring(0, 50_000));
        assertTrue(response, response.startsWith("HTTP/1.1 403 "));
        assertEquals(0, requests.get());
    }

    @Test
    public void tlsClientsNoticeNothing() throws Exception {
        checkTlsClient();
        askPlainly("GET / HTTP/1.1\r\nHost: h:8080\r\n\r\n");
        checkTlsClient();
        assertEquals(2, requests.get());
    }

    /** The connection is looked at twice then. */
    @Test
    public void goesTogetherWithAValidationThroughPort443() throws Exception {
        SelfSignedCertificate special = createCertificate("special.example");
        try (Closeable ignored = server.answerProtocol(PROTOCOL, special.toKeyStore("y"), "y")) {
            checkTlsClient();
            try (SSLSocket socket = connectWithTls(PROTOCOL)) {
                assertEquals(special.certificate, certificateOf(socket));
                assertEquals(-1, socket.getInputStream().read());
            }
            String response = askPlainly("GET / HTTP/1.1\r\nHost: h:8080\r\n\r\n");
            assertTrue(response, response.startsWith("HTTP/1.1 307 "));

            server.allowedClientAddresses = Collections.singleton(InetAddress.getByName("192.0.2.1"));
            assertEquals("", askPlainly("GET / HTTP/1.1\r\nHost: h:8080\r\n\r\n"));
            try (SSLSocket socket = connectWithTls(PROTOCOL)) {
                assertNotEquals(usual, certificateOf(socket));
            }
        }
        assertEquals(1, requests.get());
    }

    @Test
    public void silentClientsAreClosed() throws Exception {
        server.connectionMinimalReadTimeoutMilliseconds = 1_000;
        try (Socket silent = connect()) {
            checkTlsClient();
            assertEquals("", readAll(silent));
        }
    }

    /** Somebody else holds a copy of the descriptor, so closing the socket is not enough. */
    @Test
    public void stoppingClosesSilentClients() throws Exception {
        try (Socket silent = connect()) {
            Thread.sleep(300);
            long start = System.nanoTime();
            server.stopListen();
            assertEquals("", readAll(silent));
            assertTrue((System.nanoTime() - start) / 1_000_000 < 3_000);
        }
    }

    @Test
    public void clientsMayGoAtAnyTime() throws Exception {
        for (String begun : Arrays.asList("", "G", "GET / HTTP/1.1\r\nHost: h\r\n\r\n")) {
            for (boolean reset : new boolean[]{false, true}) {
                try (Socket socket = connect()) {
                    if (reset) socket.setSoLinger(true, 0);
                    socket.getOutputStream().write(begun.getBytes(StandardCharsets.US_ASCII));
                }
            }
        }
        for (int i = 0; i < 100 && server.hasOpenConnections(); i++) Thread.sleep(50);
        assertTrue(!server.hasOpenConnections());
        checkTlsClient();
    }
}
