package com.phlox.simpleserver.ddns;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.simpleserver.SHTTPSConfig;
import com.phlox.simpleserver.database.TestDBEnvironment;
import com.phlox.simpleserver.upnp.PortMappingStatus;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.security.KeyStore;
import java.util.EnumSet;

public class ExternalHostTest {
    private final SHTTPSConfig config = new TestDBEnvironment.Config();

    @ParameterizedTest
    @CsvSource({
            "MyHome.DuckDNS.org,                  myhome.duckdns.org",
            "'  myhome.duckdns.org. ',            myhome.duckdns.org",
            "http://myhome.duckdns.org/some?x#y,  myhome.duckdns.org",
            "203.0.113.7,                         203.0.113.7",
            "дім.укр,                             xn--d1aq1f.xn--j1amh",
            "myhome,                              myhome",
            "'',                                  ''",
            "'   ',                               ''",
    })
    void whatPeoplePasteBecomesAName(String input, String expected) {
        assertEquals(expected, ExternalHost.normalize(input));
    }

    @ParameterizedTest
    @ValueSource(strings = {"my home.org", "a..b", ".a", "-a.org", "a-.org", "host:8080", "http://", "a@b.org",
            "http://user@b.org/", "[2001:db8::1]"})
    void anythingElseIsRefused(String input) {
        assertNull(ExternalHost.normalize(input));
    }

    @Test
    void overlongNamesAreRefused() {
        String label = "a".repeat(64);
        assertNull(ExternalHost.normalize(label + ".org"));
        assertNull(ExternalHost.normalize(("a".repeat(60) + ".").repeat(5) + "org"));
    }

    @Test
    void theUrlLeavesOutTheDefaultPort() {
        assertNull(ExternalHost.getUrl(config, null), "no name, no URL");
        config.setPort(8080);
        PortMappingStatus open = new PortMappingStatus(PortMappingStatus.State.OPEN, 8080, "203.0.113.7", false);
        assertEquals("http://203.0.113.7:8080", ExternalHost.getUrl(config, open));
        config.setExternalHost("a.example.org");
        assertEquals("http://a.example.org:8080", ExternalHost.getUrl(config, open));
        assertEquals("http://a.example.org:8080", ExternalHost.getUrl(config, null));
        config.setExternalPort(80);
        assertEquals("http://a.example.org", ExternalHost.getUrl(config, null));
        config.setUseTLS(true);
        assertEquals("https://a.example.org:80", ExternalHost.getUrl(config, null));
        config.setExternalPort(443);
        assertEquals("https://a.example.org", ExternalHost.getUrl(config, null));
    }

    @Test
    void warningsFollowTheSettings() {
        assertEquals(EnumSet.of(ExternalHost.Warning.NO_AUTHENTICATION, ExternalHost.Warning.NO_TLS),
                ExternalHost.getWarnings(config));
        config.setAuthMode(SHTTPSConfig.AuthMode.WEB);
        config.setUseTLS(true);
        assertEquals(EnumSet.of(ExternalHost.Warning.SELF_SIGNED_CERTIFICATE),
                ExternalHost.getWarnings(config));
    }

    @Test
    void aCertificateOfOnesOwnNeedsNoWarningAndIsNotOpened() {
        SHTTPSConfig withCertificate = new TestDBEnvironment.Config() {
            @Override public byte[] getTLSCertBytes() { return new byte[]{1}; }
            @Override public KeyStore getTLSCert() { throw new AssertionError("takes too long for the UI thread"); }
        };
        withCertificate.setAuthMode(SHTTPSConfig.AuthMode.WEB);
        withCertificate.setUseTLS(true);
        assertEquals(EnumSet.noneOf(ExternalHost.Warning.class), ExternalHost.getWarnings(withCertificate));
    }

    @ParameterizedTest
    @ValueSource(strings = {"8.8.8.8", " 37.53.123.154\n", "100.63.0.1", "100.128.0.1", "172.15.0.1",
            "172.32.0.1", "198.20.0.1", "223.255.255.1"})
    void publicAddresses(String text) {
        assertEquals(text.trim(), PublicIPv4.parse(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "10.0.0.1", "192.168.0.161", "172.16.0.1", "172.31.255.255", "127.0.0.1",
            "0.0.0.0", "169.254.1.1", "100.64.0.1", "100.127.255.255", "224.0.0.1", "255.255.255.255",
            "198.18.0.1", "1.2.3", "1.2.3.4.5", "1.2.3.256", "1.2.3.-4", "1.2.3.", "2001:db8::1",
            "<html>login</html>", "example.org", "1.2.3.4 5.6.7.8"})
    void everythingElseIsNotAPublicAddress(String text) {
        assertNull(PublicIPv4.parse(text));
    }
}
