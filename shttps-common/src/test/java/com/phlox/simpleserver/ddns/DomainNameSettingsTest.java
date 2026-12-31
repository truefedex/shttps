package com.phlox.simpleserver.ddns;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.simpleserver.SHTTPSConfig;
import com.phlox.simpleserver.database.TestDBEnvironment;
import com.phlox.simpleserver.ddns.DomainNameSettings.Change;
import com.phlox.simpleserver.ddns.DomainNameSettings.Problem;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;

public class DomainNameSettingsTest {
    private final SHTTPSConfig config = new TestDBEnvironment.Config();
    private final DomainNameSettings settings = DomainNameSettings.load(config);

    @Test
    void anUntouchedScreenChangesNothing() {
        assertNull(settings.check());
        assertTrue(settings.save(config).isEmpty());
    }

    @Test
    void aNameAloneIsEnough() {
        settings.host = " http://Home.Example.org/ ";
        settings.externalPort = "443";
        assertNull(settings.check());
        assertEquals(EnumSet.of(Change.DDNS), settings.save(config));
        assertEquals("home.example.org", config.getExternalHost());
        assertEquals(443, config.getExternalPort());
        assertTrue(settings.save(config).isEmpty(), "saved a second time");
    }

    @Test
    void thePortIsNoReasonToSendAnUpdate() {
        settings.externalPort = "80";
        assertTrue(settings.save(config).isEmpty());
        assertEquals(80, config.getExternalPort());
        settings.externalPort = "";
        settings.save(config);
        assertEquals(0, config.getExternalPort());
    }

    @Test
    void port80IsWorthAMentionOnlyWhereItLeadsToTheRedirect() {
        config.setUseTLS(true);
        assertFalse(settings.isPort80Advised(config), "without a name");
        settings.host = "home.example.org";
        assertTrue(settings.isPort80Advised(config));
        settings.externalPort = "443";
        assertTrue(settings.isPort80Advised(config));
        settings.externalPort = "80";
        assertFalse(settings.isPort80Advised(config), "it leads here already");
        settings.externalPort = "";
        config.setPort(80);
        assertFalse(settings.isPort80Advised(config), "it leads here already");
        config.setPort(8080);
        settings.externalPort = "x";
        assertFalse(settings.isPort80Advised(config));
        settings.externalPort = "443";
        config.setUseTLS(false);
        assertFalse(settings.isPort80Advised(config), "there is no redirect without TLS");
    }

    @Test
    void theRouterHearsOfItsPortAndTheProviderDoesNot() {
        settings.upnpEnabled = true;
        assertEquals(EnumSet.of(Change.PORT_MAPPING), settings.save(config));
        assertTrue(config.isUpnpEnabled());
        assertTrue(settings.save(config).isEmpty());
        settings.externalPort = "8443";
        assertEquals(EnumSet.of(Change.PORT_MAPPING), settings.save(config));
        settings.upnpEnabled = false;
        settings.externalPort = "";
        assertEquals(EnumSet.of(Change.PORT_MAPPING), settings.save(config));
    }

    @Test
    void nonsenseIsReported() {
        settings.host = "not a name";
        assertEquals(Problem.INVALID_HOST, settings.check());
        settings.host = "";
        for (String port : new String[] {"0", "65536", "-1", "http"}) {
            settings.externalPort = port;
            assertEquals(Problem.INVALID_PORT, settings.check(), port);
        }
    }

    @Test
    void ddnsNeedsANameOfTheProviderAndItsFields() {
        settings.ddnsEnabled = true;
        assertEquals(Problem.HOST_NOT_FOR_PROVIDER, settings.check());
        settings.host = "home.example.org";
        assertEquals(Problem.HOST_NOT_FOR_PROVIDER, settings.check());
        settings.host = "myhome";
        assertEquals(Problem.INCOMPLETE, settings.check());
        settings.secret = " token ";
        assertNull(settings.check());
        assertEquals(EnumSet.of(Change.DDNS), settings.save(config));
        assertEquals("myhome.duckdns.org", config.getExternalHost());
        assertEquals("token", config.getDdnsSecret());
        assertTrue(config.isDdnsEnabled());

        settings.provider = DdnsProvider.CUSTOM_URL;
        settings.url = "http://example.org/?ip={ip}";
        assertEquals(Problem.INCOMPLETE, settings.check());
        settings.url = "https://example.org/?ip={ip}";
        assertNull(settings.check());
        settings.host = "";
        assertEquals(Problem.HOST_NOT_FOR_PROVIDER, settings.check());
    }

    @Test
    void switchedOffDdnsMayStayHalfFilledIn() {
        settings.host = "home.example.org";
        settings.username = "me";
        assertNull(settings.check());
        assertEquals(EnumSet.of(Change.DDNS), settings.save(config));
        assertEquals("me", config.getDdnsUsername());
    }
}
