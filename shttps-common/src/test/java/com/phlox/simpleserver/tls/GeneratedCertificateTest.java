package com.phlox.simpleserver.tls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.simpleserver.SHTTPSConfig;
import com.phlox.simpleserver.database.TestDBEnvironment;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

class GeneratedCertificateTest {
    private final SHTTPSConfig config = new TestDBEnvironment.Config();

    private static void store(SHTTPSConfig config, SelfSignedCertificate certificate) throws Exception {
        config.setGeneratedTLSCert(Base64.getEncoder().encodeToString(certificate.certificate.getEncoded()));
        config.setGeneratedTLSKey(Base64.getEncoder().encodeToString(certificate.privateKey.getEncoded()));
    }

    private static SelfSignedCertificate madeAt(Instant time) throws Exception {
        return SelfSignedCertificate.generate(List.of("localhost"), List.of(), time);
    }

    @Test
    void isMadeOnceAndKept() throws Exception {
        assertNull(GeneratedCertificate.peek(config));
        SelfSignedCertificate first = GeneratedCertificate.getOrCreate(config);
        SelfSignedCertificate second = GeneratedCertificate.getOrCreate(config);
        assertEquals(first.certificate, second.certificate);
        assertEquals(first.privateKey, second.privateKey);
        assertEquals(first.certificate, GeneratedCertificate.peek(config));
    }

    @Test
    void everyConfigHasItsOwn() throws Exception {
        assertNotEquals(GeneratedCertificate.getOrCreate(config).certificate,
                GeneratedCertificate.getOrCreate(new TestDBEnvironment.Config()).certificate);
    }

    @Test
    void isReplacedOnRequest() throws Exception {
        X509Certificate old = GeneratedCertificate.getOrCreate(config).certificate;
        X509Certificate replaced = GeneratedCertificate.regenerate(config).certificate;
        assertNotEquals(old, replaced);
        assertEquals(replaced, GeneratedCertificate.getOrCreate(config).certificate);
    }

    @Test
    void isReplacedOnceExpired() throws Exception {
        store(config, madeAt(Instant.now().minus(821, ChronoUnit.DAYS)));
        assertNull(GeneratedCertificate.peek(config));
        X509Certificate replaced = GeneratedCertificate.getOrCreate(config).certificate;
        replaced.checkValidity();
        assertEquals(replaced, GeneratedCertificate.peek(config));
    }

    /** A device whose clock starts in 1970 must not throw its certificate away. */
    @Test
    void isKeptWhileTheClockIsBehind() throws Exception {
        SelfSignedCertificate fromTheFuture = madeAt(Instant.now().plus(1000, ChronoUnit.DAYS));
        store(config, fromTheFuture);
        assertEquals(fromTheFuture.certificate, GeneratedCertificate.getOrCreate(config).certificate);
    }

    @Test
    void whatCannotBeUsedIsReplaced() throws Exception {
        SelfSignedCertificate good = madeAt(Instant.now());

        store(config, new SelfSignedCertificate(good.certificate, madeAt(Instant.now()).privateKey));
        assertReplaced(good, "the key of another certificate");

        store(config, good);
        config.setGeneratedTLSKey(null);
        assertReplaced(good, "no key");

        store(config, good);
        config.setGeneratedTLSKey("not base64!");
        assertReplaced(good, "a broken key");

        store(config, good);
        config.setGeneratedTLSCert("AAAA");
        assertReplaced(good, "a broken certificate");
    }

    private void assertReplaced(SelfSignedCertificate old, String reason) throws Exception {
        SelfSignedCertificate replaced = GeneratedCertificate.getOrCreate(config);
        assertNotEquals(old.certificate, replaced.certificate, reason);
        assertTrue(replaced.isKeyMatching(), reason);
    }

    @Test
    void namesTheServerIsReachedBy() throws Exception {
        config.setExternalHost("files.example.org");
        config.setHost("192.168.77.5:8443, my-pc");
        Set<Object> names = GeneratedCertificate.getOrCreate(config).certificate.getSubjectAlternativeNames()
                .stream().map(n -> n.get(1)).collect(Collectors.toSet());
        assertTrue(names.containsAll(Set.of("localhost", "files.example.org", "192.168.77.5", "my-pc",
                "127.0.0.1", "0:0:0:0:0:0:0:1")), names.toString());
    }

    @Test
    void aHostThatIsNoNameIsLeftOut() throws Exception {
        Set<String> names = new LinkedHashSet<>();
        Set<InetAddress> addresses = new LinkedHashSet<>();
        for (String host : new String[]{null, "", " ", "999.1.1.1", "a b", "-a.org", "a..org", "\u0444.org",
                "under_score.org", "[::1]:80", "a".repeat(64), "a.".repeat(130) + "a"}) {
            GeneratedCertificate.addName(host, names, addresses);
        }
        assertEquals(Set.of(), names);
        assertEquals(Set.of(), addresses);
        GeneratedCertificate.addName(" My-PC.Local:8080 ", names, addresses);
        assertEquals(Set.of("my-pc.local"), names);
    }

    @Test
    void travelsWithABackup() throws Exception {
        SelfSignedCertificate original = GeneratedCertificate.getOrCreate(config);
        SHTTPSConfig restored = new TestDBEnvironment.Config();
        X509Certificate before = GeneratedCertificate.getOrCreate(restored).certificate;
        restored.applyAll(new JSONObject(config.serializeAll().toString()));
        assertNotEquals(before, original.certificate);
        assertEquals(original.certificate, GeneratedCertificate.getOrCreate(restored).certificate);
    }

    @Test
    void aBackupWithoutOneLeavesItAlone() throws Exception {
        JSONObject withoutOne = new TestDBEnvironment.Config().serializeAll();
        assertFalse(withoutOne.has(SHTTPSConfig.KEY_TLS_GENERATED_CERT));
        assertFalse(withoutOne.has(SHTTPSConfig.KEY_TLS_GENERATED_KEY));
        X509Certificate own = GeneratedCertificate.getOrCreate(config).certificate;
        config.applyAll(withoutOne);
        assertEquals(own, GeneratedCertificate.getOrCreate(config).certificate);
    }

    /** It must not pass for one the user has installed: the settings and backups tell them apart. */
    @Test
    void isNotAnInstalledCertificate() throws Exception {
        assertNotNull(GeneratedCertificate.getOrCreate(config));
        assertNull(config.getTLSCertBytes());
        assertNull(config.getTLSKeystorePassword());
    }
}
