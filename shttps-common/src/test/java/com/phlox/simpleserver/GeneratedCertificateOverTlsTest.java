package com.phlox.simpleserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.simpleserver.tls.GeneratedCertificate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.X509Certificate;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;

/** A server with TLS on and no certificate installed, seen by a client that checks what it is given. */
class GeneratedCertificateOverTlsTest {
    @TempDir
    Path temp;

    /** Connects, trusting only {@code trusted} and checking the address, and returns what was served. */
    private static X509Certificate connect(int port, X509Certificate trusted, String protocol) throws Exception {
        KeyStore trust = KeyStore.getInstance("PKCS12");
        trust.load(null, null);
        trust.setCertificateEntry("server", trusted);
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(trust);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, factory.getTrustManagers(), null);
        try (SSLSocket socket = (SSLSocket) context.getSocketFactory().createSocket("127.0.0.1", port)) {
            socket.setSoTimeout(10_000);
            socket.setEnabledProtocols(new String[]{protocol});
            SSLParameters parameters = socket.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            socket.setSSLParameters(parameters);
            socket.getOutputStream().write("GET / HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n"
                    .getBytes(StandardCharsets.US_ASCII));
            String status = new BufferedReader(new InputStreamReader(socket.getInputStream(),
                    StandardCharsets.US_ASCII)).readLine();
            assertTrue(status != null && status.startsWith("HTTP/1.1 200"), status);
            return (X509Certificate) socket.getSession().getPeerCertificates()[0];
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"TLSv1.2", "TLSv1.3"})
    void isServedAndStaysAcrossRestarts(String protocol) throws Exception {
        try (LiveServer server = LiveServer.start(temp, config -> config.setUseTLS(true))) {
            X509Certificate stored = GeneratedCertificate.peek(server.config);
            assertEquals(stored, connect(server.port, stored, protocol));

            SHTTPSApp.getInstance().restartServerIfRunning();
            assertEquals(stored, connect(server.port, stored, protocol));
        }
    }

    @Test
    void aNewOneIsServedAfterARestart() throws Exception {
        try (LiveServer server = LiveServer.start(temp, config -> config.setUseTLS(true))) {
            X509Certificate old = GeneratedCertificate.peek(server.config);
            X509Certificate replaced = GeneratedCertificate.regenerate(server.config).certificate;
            assertNotEquals(old, replaced);
            SHTTPSApp.getInstance().restartServerIfRunning();
            assertEquals(replaced, connect(server.port, replaced, "TLSv1.3"));
            assertThrows(SSLHandshakeException.class, () -> connect(server.port, old, "TLSv1.3"));
        }
    }
}
