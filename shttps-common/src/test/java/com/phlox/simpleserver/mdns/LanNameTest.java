package com.phlox.simpleserver.mdns;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.server.HostVerifier;
import com.phlox.simpleserver.SHTTPSConfig;
import com.phlox.simpleserver.database.TestDBEnvironment;
import com.phlox.simpleserver.ddns.DomainNameSettings;
import com.phlox.simpleserver.ddns.DomainNameSettings.Change;
import com.phlox.simpleserver.ddns.DomainNameSettings.Problem;
import com.phlox.simpleserver.ddns.HostVerification;
import com.phlox.simpleserver.tls.GeneratedCertificate;
import com.phlox.simpleserver.tls.ServerCertificate;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.util.EnumSet;

/** The setting, and what else has to know the name. */
public class LanNameTest {
    private final SHTTPSConfig config = new TestDBEnvironment.Config();

    @Test
    void theEndingMayBeLeftOut() {
        assertEquals("myservice.local", LanName.normalize("myservice"));
        assertEquals("myservice.local", LanName.normalize(" MyService.local. "));
        assertEquals("my-service2.local", LanName.normalize("https://my-service2.local:8443/index.html"));
        assertEquals("", LanName.normalize("  "));
        assertEquals("", LanName.normalize(null));
        assertEquals("a".repeat(63) + ".local", LanName.normalize("a".repeat(63)));
    }

    @Test
    void whatDevicesWouldNotLookForIsRefused() {
        for (String name : new String[]{"my.service.local", "myservice.lan", "my_service", "my service", "-a", "a-",
                "сервер", ".local", "192.168.0.5", "a".repeat(64)}) {
            assertNull(LanName.normalize(name), name);
        }
    }

    @Test
    void theUrlLeavesOutTheUsualPort() {
        assertNull(LanName.getUrl(config));
        config.setLanName("files.local");
        config.setUseTLS(false);
        config.setPort(8080);
        assertEquals("http://files.local:8080", LanName.getUrl(config));
        config.setPort(80);
        assertEquals("http://files.local", LanName.getUrl(config));
        config.setUseTLS(true);
        assertEquals("https://files.local:80", LanName.getUrl(config));
        config.setPort(443);
        assertEquals("https://files.local", LanName.getUrl(config));
    }

    /** Nor Let's Encrypt, which forgets its failures with that change. */
    @Test
    void theProviderOfTheDomainNameDoesNotHearOfIt() {
        DomainNameSettings settings = DomainNameSettings.load(config);
        settings.lanName = "Files";
        assertNull(settings.check());
        assertEquals(EnumSet.of(Change.LAN_NAME), settings.save(config));
        assertEquals("files.local", config.getLanName());
        settings.lanName = "files.local";
        assertTrue(settings.save(config).isEmpty());
        settings.lanName = "files.example.org";
        assertEquals(Problem.INVALID_LAN_NAME, settings.check());
    }

    @Test
    void itIsPartOfABackup() {
        config.setLanName("files.local");
        SHTTPSConfig restored = new TestDBEnvironment.Config();
        restored.applyAll(new JSONObject(config.serializeAll().toString()));
        assertEquals("files.local", restored.getLanName());
        restored.applyAll(new JSONObject().put(SHTTPSConfig.KEY_LAN_NAME, "no name"));
        assertEquals("files.local", restored.getLanName());
    }

    @Test
    void requestsForItAreAccepted() throws Exception {
        config.setVerifyHost(true);
        config.setLanName("files.local");
        HostVerifier verifier = HostVerification.of(config);
        assertNotNull(verifier);
        InetAddress local = InetAddress.getByName("192.168.0.5");
        assertTrue(verifier.accepts("files.local:8080", local));
        assertFalse(verifier.accepts("other.local:8080", local));
    }

    @Test
    void theOwnCertificateContainsIt() throws Exception {
        assertNull(ServerCertificate.of(config).getMissingDomainName(config));
        config.setLanName("files.local");
        assertEquals("files.local", ServerCertificate.of(config).getMissingDomainName(config));
        GeneratedCertificate.regenerate(config);
        assertNull(ServerCertificate.of(config).getMissingDomainName(config));
    }
}
