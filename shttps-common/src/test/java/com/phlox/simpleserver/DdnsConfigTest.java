package com.phlox.simpleserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.simpleserver.database.TestDBEnvironment;
import com.phlox.simpleserver.ddns.DdnsError;
import com.phlox.simpleserver.ddns.DdnsProvider;
import com.phlox.simpleserver.ddns.DdnsUpdater;
import com.phlox.simpleserver.ddns.DomainNameSettings;
import com.phlox.simpleserver.mdns.LanNameStatus;
import com.phlox.simpleserver.mdns.MdnsResponder;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.EnumSet;

/** The settings of the domain name, and the updater coming and going with the server. */
@Timeout(60)
public class DdnsConfigTest {

    @Test
    void nothingIsSetUpUntilSomeoneDoes() {
        SHTTPSConfig config = new TestDBEnvironment.Config();
        assertEquals("", config.getExternalHost());
        assertEquals(0, config.getExternalPort());
        assertFalse(config.isUpnpEnabled());
        assertFalse(config.isDdnsEnabled());
        assertTrue(config.isDdnsWifiOnly());
        assertEquals(DdnsProvider.DUCKDNS, config.getDdnsProvider());
    }

    @Test
    void theSettingsSurviveAnExportAndImportButTheStateDoesNot() {
        SHTTPSConfig source = new TestDBEnvironment.Config();
        source.setExternalHost("a.example.org");
        source.setExternalPort(443);
        source.setUpnpEnabled(true);
        source.setDdnsEnabled(true);
        source.setDdnsProvider(DdnsProvider.DYNDNS2);
        source.setDdnsServer("ddns.example.org");
        source.setDdnsUsername("me");
        source.setDdnsSecret("secret");
        source.setDdnsUrl("https://example.org/?ip={ip}");
        source.setDdnsWifiOnly(false);
        source.setDdnsState("{}");

        JSONObject exported = source.serializeAll();
        assertFalse(exported.has(SHTTPSConfig.KEY_DDNS_STATE));
        SHTTPSConfig restored = new TestDBEnvironment.Config();
        restored.applyAll(new JSONObject(exported.toString()));

        assertEquals("a.example.org", restored.getExternalHost());
        assertEquals(443, restored.getExternalPort());
        assertTrue(restored.isUpnpEnabled());
        assertTrue(restored.isDdnsEnabled());
        assertEquals(DdnsProvider.DYNDNS2, restored.getDdnsProvider());
        assertEquals("ddns.example.org", restored.getDdnsServer());
        assertEquals("me", restored.getDdnsUsername());
        assertEquals("secret", restored.getDdnsSecret());
        assertEquals("https://example.org/?ip={ip}", restored.getDdnsUrl());
        assertFalse(restored.isDdnsWifiOnly());
        assertEquals("", restored.getDdnsState());
    }

    @Test
    void anOlderExportLeavesTheSettingsAlone() {
        SHTTPSConfig config = new TestDBEnvironment.Config();
        config.setExternalHost("a.example.org");
        config.setDdnsSecret("secret");
        config.applyAll(new JSONObject().put(SHTTPSConfig.KEY_PORT, 9090));
        assertEquals("a.example.org", config.getExternalHost());
        assertEquals("secret", config.getDdnsSecret());
    }

    /** With settings that cannot work, so that no test ever asks a real provider for anything. */
    @Test
    void theUpdaterComesAndGoesWithTheServer(@TempDir Path temp) throws Exception {
        try (LiveServer server = LiveServer.start(temp, config -> config.setDdnsEnabled(true))) {
            SHTTPSApp app = SHTTPSApp.getInstance();
            DdnsUpdater first = app.getDdnsUpdater();
            assertNotNull(first);
            assertTrue(LiveServer.eventually(() -> app.getDdnsStatus().error == DdnsError.BAD_HOST));

            server.config.setExternalHost("a.duckdns.org");
            app.onDomainNameSettingsChanged(EnumSet.of(DomainNameSettings.Change.DDNS));
            assertNotSame(first, app.getDdnsUpdater());
            assertTrue(app.isServerRunning(), "the server has nothing to do with it");
            assertTrue(LiveServer.eventually(() -> app.getDdnsStatus().error == DdnsError.BAD_SETTINGS));

            server.config.setDdnsEnabled(false);
            app.onDomainNameSettingsChanged(EnumSet.of(DomainNameSettings.Change.DDNS));
            assertNull(app.getDdnsUpdater());

            server.config.setDdnsEnabled(true);
            app.onDomainNameSettingsChanged(EnumSet.of(DomainNameSettings.Change.DDNS));
            assertNotNull(app.getDdnsUpdater());
            app.stopServer();
            assertNull(app.getDdnsUpdater());
            app.onDomainNameSettingsChanged(EnumSet.of(DomainNameSettings.Change.DDNS));
            assertNull(app.getDdnsUpdater(), "without a server there is nothing to point at");
        }
    }

    /** On no network at all, so that no test ever sends anything into a real one. */
    @Test
    void theNameInTheLocalNetworkComesAndGoesWithTheServer(@TempDir Path temp) throws Exception {
        try (LiveServer server = LiveServer.start(temp, config -> {
            config.setAllowedNetworkInterfaces(new String[]{"none"});
            config.setLanName("files.local");
        })) {
            SHTTPSApp app = SHTTPSApp.getInstance();
            MdnsResponder first = app.getLanNameResponder();
            assertNotNull(first);
            assertTrue(LiveServer.eventually(() -> app.getLanNameStatus() == LanNameStatus.NO_NETWORK));

            server.config.setLanName("other.local");
            app.onDomainNameSettingsChanged(EnumSet.of(DomainNameSettings.Change.LAN_NAME));
            assertNotSame(first, app.getLanNameResponder());
            assertEquals("other.local", app.getLanNameResponder().getName());
            assertTrue(app.isServerRunning(), "the server has nothing to do with it");

            app.stopServer();
            assertNull(app.getLanNameStatus());
        }
    }
}
