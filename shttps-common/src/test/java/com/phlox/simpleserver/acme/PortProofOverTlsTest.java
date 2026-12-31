package com.phlox.simpleserver.acme;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.phlox.server.SimpleHttpServer;
import com.phlox.server.handlers.HttpsRedirectHandler;
import com.phlox.server.request.Request;
import com.phlox.server.request.RequestContext;
import com.phlox.server.responses.Response;
import com.phlox.server.responses.TextResponse;
import com.phlox.simpleserver.database.TestDBEnvironment;
import com.phlox.simpleserver.tls.GeneratedCertificate;
import com.phlox.simpleserver.tls.SelfSignedCertificate;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.Parameter;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedTrustManager;

/**
 * The authority connects to a real server, among its usual clients. Also to one that looks out for
 * clients speaking plain HTTP, as the server of the app does: its sockets are other ones.
 */
@ParameterizedClass
@ValueSource(booleans = {false, true})
class PortProofOverTlsTest {
    private static final String HOST = "www.example.com";
    private static final String PROTOCOL = "acme-tls/1";

    @Parameter boolean answersPlainHttp;

    private final TestDBEnvironment.Config config = new TestDBEnvironment.Config();
    private final List<String> events = Collections.synchronizedList(new ArrayList<>());
    private SimpleHttpServer server;
    private X509Certificate usual;
    private int port;

    @BeforeEach
    void setUp() throws Exception {
        config.setExternalHost(HOST);
        SelfSignedCertificate certificate = GeneratedCertificate.getOrCreate(config);
        usual = certificate.certificate;
        server = new SimpleHttpServer((context, request) -> {
            events.add("request");
            return new TextResponse("hello");
        }, new Callback());
        if (answersPlainHttp) server.plainHttpHandler = new HttpsRedirectHandler(host -> 80);
        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        server.startListen(port, certificate.toKeyStore("x"), "x");
    }

    @AfterEach
    void tearDown() {
        server.stopListen();
    }

    private class Callback implements SimpleHttpServer.Callback {
        @Override public void onServerStarted() { }
        @Override public void onServerStopped() { }
        @Override public void onNewConnection(Socket socket, long id) { }
        @Override public void onConnectionTracked(Socket socket, long id) { events.add("tracked"); }
        @Override public void onConnectionClosed(Socket socket, String reason, long id) { }
        @Override public void onConnectionError(Socket socket, Exception e, long id) { }
        @Override public void onConnectionRequest(RequestContext context, Request request) { }
        @Override public void onConnectionResponse(RequestContext context, Request request, Response response) { }
        @Override public void onConnectionRejected(Socket socket, int reason, long id) { events.add("rejected"); }
    }

    private static final class TrustAll extends X509ExtendedTrustManager {
        @Override public void checkClientTrusted(X509Certificate[] chain, String type) { }
        @Override public void checkServerTrusted(X509Certificate[] chain, String type) { }
        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        @Override public void checkClientTrusted(X509Certificate[] chain, String type, Socket socket) { }
        @Override public void checkServerTrusted(X509Certificate[] chain, String type, Socket socket) { }
        @Override public void checkClientTrusted(X509Certificate[] chain, String type, SSLEngine engine) { }
        @Override public void checkServerTrusted(X509Certificate[] chain, String type, SSLEngine engine) { }
    }

    /** With a context of its own, or the session would be resumed without a certificate. */
    private SSLSocket open(String version, String... protocols) throws Exception {
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, new TrustManager[]{new TrustAll()}, null);
        SSLSocket socket = (SSLSocket) context.getSocketFactory().createSocket("127.0.0.1", port);
        try {
            socket.setSoTimeout(10_000);
            SSLParameters parameters = socket.getSSLParameters();
            parameters.setServerNames(List.of(new SNIHostName(HOST)));
            parameters.setProtocols(new String[]{version});
            parameters.setApplicationProtocols(protocols);
            socket.setSSLParameters(parameters);
            socket.startHandshake();
            return socket;
        } catch (IOException e) {
            socket.close();
            throw e;
        }
    }

    private static X509Certificate certificateOf(SSLSocket socket) throws Exception {
        return (X509Certificate) socket.getSession().getPeerCertificates()[0];
    }

    private X509Certificate validate(String version) throws Exception {
        try (SSLSocket socket = open(version, PROTOCOL)) {
            if (!PROTOCOL.equals(socket.getApplicationProtocol())) throw new IOException("not negotiated");
            assertEquals(-1, socket.getInputStream().read(), "nothing is served there");
            return certificateOf(socket);
        }
    }

    private void checkUsualClients(String version) throws Exception {
        for (String[] protocols : new String[][]{{"h2", "http/1.1"}, {"http/1.0"}, {}}) {
            try (SSLSocket socket = open(version, protocols)) {
                assertEquals(usual, certificateOf(socket));
                socket.getOutputStream().write("GET / HTTP/1.1\r\nHost: x\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                byte[] start = socket.getInputStream().readNBytes(12);
                assertEquals("HTTP/1.1 200", new String(start, StandardCharsets.US_ASCII));
            }
        }
    }

    private Closeable answer() throws Exception {
        return server.answerProtocol(PROTOCOL, SelfSignedCertificate.forValidation(HOST, new byte[32], Instant.now())
                .toKeyStore("y"), "y");
    }

    @Test
    void theAuthorityIsConvincedAndNobodyElseNotices() throws Exception {
        for (String version : new String[]{"TLSv1.2", "TLSv1.3"}) {
            FakeInternet internet = new FakeInternet();
            config.setAcmeDirectory(FakeInternet.DIRECTORY);
            config.setAcmeState(null);
            config.setAcmeCert(null);
            internet.port443 = host -> {
                checkUsualClients(version);
                X509Certificate certificate = validate(version);
                checkUsualClients(version);
                return certificate;
            };
            AcmeUpdater updater = new AcmeUpdater(config, new AcmeUpdater.Host() {
                @Override public void onStatusChanged() { }
                @Override public void onCertificateChanged() { }
                @Override public Closeable answerProtocol(String protocol, KeyStore keyStore, String keyPassword)
                        throws GeneralSecurityException {
                    return server.answerProtocol(protocol, keyStore, keyPassword);
                }
            }, "1.0", internet, new AcmeUpdater.Clock() {
                @Override public long wallMillis() { return System.currentTimeMillis(); }
                @Override public void sleep(long millis) { }
            }, null);
            updater.runCycle();
            assertNull(updater.getStatus().error, version + ": " + updater.getStatus().detail);
            assertEquals(1, internet.issued.size());

            //and afterwards it is a server like any other
            try (SSLSocket socket = open(version, PROTOCOL)) {
                assertEquals(usual, certificateOf(socket));
                assertEquals("", socket.getApplicationProtocol());
            }
        }
    }

    /** The addresses of the authority are not known, and must not be asked about either. */
    @Test
    void clientsThatAreNotAllowedGetNoFurtherThanTheHandshake() throws Exception {
        server.allowedClientAddresses = Set.of(InetAddress.getByName("192.0.2.1"));
        try (Closeable ignored = answer()) {
            assertNotEquals(usual, validate("TLSv1.3"));
            assertEquals(List.of(), events);
            assertThrows(Throwable.class, () -> checkUsualClients("TLSv1.3"));
            waitForEvents(1);
            assertEquals(List.of("rejected"), events);
        }
        assertThrows(Exception.class, () -> validate("TLSv1.3"));
        waitForEvents(2);
        assertEquals(List.of("rejected", "rejected"), events);
    }

    private void waitForEvents(int count) throws InterruptedException {
        for (int i = 0; i < 100 && events.size() < count; i++) Thread.sleep(20);
    }

    /** Of two servers in a row, say, the first one is late with it. */
    @Test
    void onlyTheOwnAnswerIsTakenBack() throws Exception {
        Closeable first = answer();
        Closeable second = answer();
        first.close();
        assertNotEquals(usual, validate("TLSv1.3"));
        second.close();
        try (SSLSocket socket = open("TLSv1.3", PROTOCOL)) {
            assertEquals(usual, certificateOf(socket));
        }
    }

    @Test
    void aSilentClientHoldsUpNobody() throws Exception {
        server.connectionMinimalReadTimeoutMilliseconds = 1_000;
        try (Closeable ignored = answer(); Socket silent = new Socket("127.0.0.1", port)) {
            checkUsualClients("TLSv1.3");
            silent.setSoTimeout(10_000);
            silent.getInputStream().readAllBytes();//an alert at most, and then it is closed
        }
    }
}
