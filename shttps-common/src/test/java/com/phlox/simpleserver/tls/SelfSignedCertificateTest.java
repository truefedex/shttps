package com.phlox.simpleserver.tls;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetAddress;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

class SelfSignedCertificateTest {
    private static final Instant NOW = Instant.parse("2026-12-29T10:15:30Z");

    private static SelfSignedCertificate generate(List<String> names, String... addresses) throws Exception {
        List<InetAddress> parsed = new ArrayList<>();
        for (String address : addresses) parsed.add(InetAddress.getByName(address));
        return SelfSignedCertificate.generate(names, parsed, NOW);
    }

    private static List<Object> alternativeNames(X509Certificate certificate) throws Exception {
        return certificate.getSubjectAlternativeNames().stream().map(n -> n.get(1)).collect(Collectors.toList());
    }

    @Test
    void isAServerCertificateSignedByItself() throws Exception {
        SelfSignedCertificate generated = generate(List.of("localhost", "a.example.org"),
                "192.168.1.20", "0:0:0:0:0:0:0:1");
        X509Certificate certificate = generated.certificate;

        certificate.verify(certificate.getPublicKey());
        assertTrue(generated.isKeyMatching());
        assertEquals(3, certificate.getVersion());
        assertEquals(certificate.getSubjectX500Principal(), certificate.getIssuerX500Principal());
        assertEquals(-1, certificate.getBasicConstraints(), "must not be able to issue others");
        assertTrue(certificate.getKeyUsage()[0], "digitalSignature");
        assertEquals(List.of("1.3.6.1.5.5.7.3.1"), certificate.getExtendedKeyUsage());
        assertEquals(List.of("localhost", "a.example.org", "192.168.1.20", "0:0:0:0:0:0:0:1"),
                alternativeNames(certificate));
    }

    @Test
    void isValidForNoLongerThanAppleAccepts() throws Exception {
        X509Certificate certificate = generate(List.of("localhost")).certificate;
        assertEquals(NOW.minus(1, ChronoUnit.DAYS), certificate.getNotBefore().toInstant());
        assertEquals(NOW.plus(820, ChronoUnit.DAYS), certificate.getNotAfter().toInstant());
        assertTrue(ChronoUnit.DAYS.between(certificate.getNotBefore().toInstant(),
                certificate.getNotAfter().toInstant()) <= 825);
    }

    /** From 2050 on X.509 writes a date differently, and here one certificate has both kinds. */
    @Test
    void datesAcross2050AreRight() throws Exception {
        Instant now = Instant.parse("2049-06-01T00:00:00Z");
        X509Certificate certificate = SelfSignedCertificate.generate(List.of("localhost"), List.of(), now).certificate;
        assertEquals(now.minus(1, ChronoUnit.DAYS), certificate.getNotBefore().toInstant());
        assertEquals(now.plus(820, ChronoUnit.DAYS), certificate.getNotAfter().toInstant());
    }

    /** The length of an element takes one, two or three bytes. */
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 3, 4, 5, 8, 9, 10, 100, 2500})
    void anyNumberOfNamesFits(int count) throws Exception {
        List<String> names = new ArrayList<>();
        names.add("localhost");
        for (int i = 0; i < count; i++) names.add("host-number-" + i + ".example.org");
        X509Certificate certificate = generate(names).certificate;
        certificate.verify(certificate.getPublicKey());
        assertEquals(names, alternativeNames(certificate));
    }

    @Test
    void noTwoAreAlike() throws Exception {
        SelfSignedCertificate first = generate(List.of("localhost"));
        SelfSignedCertificate second = generate(List.of("localhost"));
        assertNotEquals(first.certificate.getPublicKey(), second.certificate.getPublicKey());
        assertNotEquals(first.certificate.getSerialNumber(), second.certificate.getSerialNumber());
        assertNotEquals(first.certificate.getSubjectX500Principal(), second.certificate.getSubjectX500Principal());
        assertFalse(new SelfSignedCertificate(first.certificate, second.privateKey).isKeyMatching());
    }

    @Test
    void theFingerprintIsTheHashOfTheWholeCertificate() throws Exception {
        X509Certificate certificate = generate(List.of("localhost")).certificate;
        String fingerprint = SelfSignedCertificate.getFingerprint(certificate);
        assertTrue(fingerprint.matches("([0-9A-F]{2}:){31}[0-9A-F]{2}"), fingerprint);
        String[] parts = fingerprint.split(":");
        byte[] parsed = new byte[32];
        for (int i = 0; i < 32; i++) parsed[i] = (byte) Integer.parseInt(parts[i], 16);
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded()), parsed);
    }
}
