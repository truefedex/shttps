package com.phlox.simpleserver.tls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.simpleserver.database.TestDBEnvironment;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

class ServerCertificateTest {
    /** A config in which the user has installed the given key store. */
    private static final class Config extends TestDBEnvironment.Config {
        KeyStore installed;

        @Override public KeyStore getTLSCert() { return installed; }
    }

    private final Config config = new Config();

    private static SelfSignedCertificate make(String... names) throws Exception {
        return SelfSignedCertificate.generate(List.of(names), List.of(InetAddress.getByName("192.168.1.20")),
                Instant.now());
    }

    private static KeyStore keyStore() throws Exception {
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        keyStore.load(null, null);
        return keyStore;
    }

    private static List<Certificate> read(String pem) throws Exception {
        return new ArrayList<>(CertificateFactory.getInstance("X.509")
                .generateCertificates(new ByteArrayInputStream(pem.getBytes(StandardCharsets.US_ASCII))));
    }

    @Test
    void isTheGeneratedOneWhileNoneIsInstalled() throws Exception {
        ServerCertificate certificate = ServerCertificate.of(config);
        assertEquals(ServerKeyStore.Source.SELF_SIGNED, certificate.source);
        assertEquals(GeneratedCertificate.peek(config), certificate.certificate);
        assertEquals(List.of(certificate.certificate), read(certificate.toPem()));
    }

    @Test
    void anInstalledOneIsSavedWithItsWholeChainAndWithoutItsKey() throws Exception {
        SelfSignedCertificate own = make("a.example.org");
        X509Certificate authority = make("ca.example.org").certificate;
        config.installed = KeyStore.getInstance("JKS");//PKCS12 insists on a chain that is really one
        config.installed.load(null, null);
        config.installed.setCertificateEntry("a-trusted-one", make("other.example.org").certificate);
        config.installed.setKeyEntry("server", own.privateKey, "x".toCharArray(),
                new Certificate[]{own.certificate, authority});

        ServerCertificate certificate = ServerCertificate.of(config);
        assertEquals(ServerKeyStore.Source.INSTALLED, certificate.source);
        assertEquals(own.certificate, certificate.certificate);
        assertEquals(SelfSignedCertificate.getFingerprint(own.certificate), certificate.getFingerprint());
        assertNull(GeneratedCertificate.peek(config), "none is needed");

        String pem = certificate.toPem();
        assertEquals(List.of(own.certificate, authority), read(pem));
        assertFalse(pem.contains("PRIVATE"), pem);
        for (String line : pem.split("\n")) assertTrue(line.length() <= 64, line);
    }

    @Test
    void aKeyStoreWithoutAKeyHasNoServerCertificate() throws Exception {
        config.installed = keyStore();
        config.installed.setCertificateEntry("a", make("a.example.org").certificate);
        assertNull(ServerCertificate.of(config));
    }

    /** The case that needs the hint: the certificate was made before the domain name was entered. */
    @Test
    void aDomainNameEnteredLaterIsMissingUntilANewOneIsMade() throws Exception {
        assertNull(ServerCertificate.of(config).getMissingDomainName(config));
        config.setExternalHost("files.example.org");
        assertEquals("files.example.org", ServerCertificate.of(config).getMissingDomainName(config));
        GeneratedCertificate.regenerate(config);
        assertNull(ServerCertificate.of(config).getMissingDomainName(config));
    }

    @Test
    void aNameNoCertificateCanContainIsOnlyMissingInAnInstalledOne() throws Exception {
        config.setExternalHost("my_files.example.org");
        assertNull(ServerCertificate.of(config).getMissingDomainName(config));

        SelfSignedCertificate own = make("a.example.org");
        config.installed = own.toKeyStore("x");
        assertEquals("my_files.example.org", ServerCertificate.of(config).getMissingDomainName(config));
    }

    @Test
    void coversWhatABrowserWouldAccept() throws Exception {
        config.installed = make("example.org", "*.example.org").toKeyStore("x");
        ServerCertificate certificate = ServerCertificate.of(config);
        assertTrue(certificate.covers("example.org"));
        assertTrue(certificate.covers("Files.Example.org"));
        assertTrue(certificate.covers("192.168.1.20"));
        assertFalse(certificate.covers("a.files.example.org"), "a wildcard is one label");
        assertFalse(certificate.covers("badexample.org"));
        assertFalse(certificate.covers("192.168.1.2"));
        assertFalse(certificate.covers("org"));
    }
}
