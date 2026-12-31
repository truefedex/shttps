package com.phlox.simpleserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.simpleserver.ddns.ExternalHost;
import com.phlox.simpleserver.tls.EcKeys;
import com.phlox.simpleserver.tls.GeneratedCertificate;
import com.phlox.simpleserver.tls.IssuedCertificate;
import com.phlox.simpleserver.tls.TestAuthority;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;

/** A server that changes its certificate while it runs. */
class IssuedCertificateOverTlsTest {
    private static final String HOST = "home.duckdns.org";

    @TempDir
    Path temp;
    private final TestAuthority authority;

    IssuedCertificateOverTlsTest() throws Exception {
        authority = new TestAuthority();
    }

    private IssuedCertificate issue(Instant until) throws Exception {
        KeyPair keys = EcKeys.generate();
        return new IssuedCertificate(List.of(authority.issue(keys.getPublic(), HOST, Instant.now().minusSeconds(864_000),
                until), authority.certificate), keys.getPrivate(), "https://ca.test/directory");
    }

    private static SSLContext trusting(X509Certificate... certificates) throws Exception {
        KeyStore trust = KeyStore.getInstance("PKCS12");
        trust.load(null, null);
        for (int i = 0; i < certificates.length; i++) trust.setCertificateEntry("c" + i, certificates[i]);
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(trust);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, factory.getTrustManagers(), null);
        return context;
    }

    private static SSLSocket open(SSLContext context, int port) throws Exception {
        SSLSocket socket = (SSLSocket) context.getSocketFactory().createSocket("127.0.0.1", port);
        socket.setSoTimeout(10_000);
        SSLParameters parameters = socket.getSSLParameters();
        parameters.setServerNames(List.of(new SNIHostName(HOST)));
        socket.setSSLParameters(parameters);
        socket.startHandshake();
        return socket;
    }

    private static X509Certificate served(SSLContext context, int port) throws Exception {
        try (SSLSocket socket = open(context, port)) {
            return (X509Certificate) socket.getSession().getPeerCertificates()[0];
        }
    }

    private static String get(SSLSocket socket) throws Exception {
        return get(socket, HOST);
    }

    private static String get(SSLSocket socket, String host) throws Exception {
        socket.getOutputStream().write(("GET / HTTP/1.1\r\nHost: " + host + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        byte[] start = new byte[12];
        assertEquals(start.length, socket.getInputStream().readNBytes(start, 0, start.length));
        return new String(start, StandardCharsets.US_ASCII);
    }

    @Test
    void theSourceCanBeSwitchedWithoutClosingConnections() throws Exception {
        IssuedCertificate issued = issue(Instant.now().plusSeconds(864_000));
        try (LiveServer server = LiveServer.start(temp, config -> config.setUseTLS(true))) {
            X509Certificate own = GeneratedCertificate.peek(server.config);
            try (SSLSocket open = open(trusting(own), server.port)) {
                issued.store(server.config);
                server.config.setAcmeEnabled(true);//without consent, so nothing is sent anywhere
                assertTrue(ExternalHost.getWarnings(server.config).stream()
                        .noneMatch(it -> it == ExternalHost.Warning.SELF_SIGNED_CERTIFICATE));
                SHTTPSApp.getInstance().onCertificateSettingsChanged();
                assertNull(SHTTPSApp.getInstance().getAcmeUpdater());

                //with the chain: a client only knows the authority
                assertEquals(issued.getCertificate(), served(trusting(authority.certificate), server.port));
                assertEquals("HTTP/1.1 200", get(open));
            }
            server.config.setAcmeEnabled(false);
            SHTTPSApp.getInstance().onCertificateSettingsChanged();
            assertEquals(own, served(trusting(own), server.port));
        }
    }

    /** The address the connection has come to is that of the socket below the encryption. */
    @Test
    void theHostIsVerifiedAsWithoutTls() throws Exception {
        try (LiveServer server = LiveServer.start(temp, config -> {
            config.setUseTLS(true);
            config.setVerifyHost(true);
        })) {
            SSLContext context = trusting(GeneratedCertificate.peek(server.config));
            try (SSLSocket socket = open(context, server.port)) {
                assertEquals("HTTP/1.1 200", get(socket, "127.0.0.1:" + server.port));
            }
            try (SSLSocket socket = open(context, server.port)) {
                assertThrows(Throwable.class, () -> get(socket, "evil.example"));
            }
        }
    }

    @Test
    void anExpiredOneIsNotServed() throws Exception {
        IssuedCertificate expired = issue(Instant.now().minusSeconds(60));
        try (LiveServer server = LiveServer.start(temp, config -> {
            config.setUseTLS(true);
            config.setAcmeEnabled(true);
            try {
                expired.store(config);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        })) {
            X509Certificate own = GeneratedCertificate.peek(server.config);
            assertEquals(own, served(trusting(own), server.port));
            assertTrue(ExternalHost.getWarnings(server.config).contains(ExternalHost.Warning.SELF_SIGNED_CERTIFICATE));
        }
    }

    /** Certificate and key are asked for one after the other, so a mix of two would fail here. */
    @Test
    void handshakesSurviveTheChange() throws Exception {
        List<IssuedCertificate> both = List.of(issue(Instant.now().plusSeconds(864_000)),
                issue(Instant.now().plusSeconds(864_000)));
        try (LiveServer server = LiveServer.start(temp, config -> config.setUseTLS(true))) {
            server.config.setAcmeEnabled(true);
            both.get(0).store(server.config);
            SHTTPSApp.getInstance().onCertificateSettingsChanged();
            AtomicBoolean done = new AtomicBoolean();
            ExecutorService clients = Executors.newFixedThreadPool(4);
            try {
                List<Future<Integer>> results = new ArrayList<>();
                for (int i = 0; i < 4; i++) {
                    results.add(clients.submit(() -> {
                        int count = 0;
                        while (!done.get()) {
                            //a context of its own, or the session would be resumed without a certificate
                            served(trusting(authority.certificate), server.port);
                            count++;
                        }
                        return count;
                    }));
                }
                for (int i = 0; i < 60; i++) {
                    both.get(i % 2).store(server.config);
                    SHTTPSApp.getInstance().onCertificateSettingsChanged();
                    Thread.sleep(10);
                }
                done.set(true);
                for (Future<Integer> result : results) assertNotEquals(0, result.get());
            } finally {
                done.set(true);
                clients.shutdownNow();
            }
        }
    }
}
