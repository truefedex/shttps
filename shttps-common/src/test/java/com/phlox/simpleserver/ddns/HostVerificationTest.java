package com.phlox.simpleserver.ddns;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.server.HostVerifier;
import com.phlox.simpleserver.SHTTPSConfig;
import com.phlox.simpleserver.database.TestDBEnvironment;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.util.List;

public class HostVerificationTest {
    private final SHTTPSConfig config = new TestDBEnvironment.Config();

    private boolean accepts(String host) throws Exception {
        HostVerifier verifier = HostVerification.of(config);
        return verifier == null || verifier.accepts(host, InetAddress.getByName("192.168.0.5"));
    }

    @Test
    void withoutAnythingEnteredOnlyTheLocalNetworkIsLeft() throws Exception {
        assertNull(HostVerification.of(config));
        HostVerification.save(config, true, "");
        assertNull(config.getHost());
        assertTrue(accepts("192.168.0.5:8080"));
        assertFalse(accepts("home.example.com"));
        assertFalse(accepts("203.0.113.7"));
    }

    @Test
    void theDomainNameNeedNotBeEntered() throws Exception {
        config.setExternalHost("home.example.com");
        HostVerification.save(config, true, null);
        assertTrue(accepts("home.example.com:8443"));
        assertTrue(accepts("192.168.0.5"));
        assertFalse(accepts("203.0.113.7"));
    }

    @Test
    void namesAreStoredTidily() throws Exception {
        HostVerification.save(config, true, " My-PC:8080,https://proxy.example.org/x ; [fd00::1]:80 fd00::2\nmy-pc ");
        assertEquals("my-pc, proxy.example.org, fd00::1, fd00::2", config.getHost());
        assertEquals(List.of("my-pc", "proxy.example.org", "fd00::1", "fd00::2"),
                HostVerification.getAdditionalNames(config));
        assertTrue(accepts("my-pc:80"));
        assertTrue(accepts("[fd00::2]:80"));
        HostVerification.save(config, false, config.getHost());
        assertEquals("my-pc, proxy.example.org, fd00::1, fd00::2", config.getHost(), "for the next time");
        assertNull(HostVerification.of(config));
    }

    /** Android has stored whatever was typed, and a port made the server reject everything. */
    @Test
    void theNameOfAnOlderVersionGoesOnWorking() throws Exception {
        config.setVerifyHost(true);
        config.setHost("Example.com:8080");
        assertTrue(accepts("example.com:8080"));
        assertTrue(accepts("example.com"));
        config.setHost("not a_name!");
        assertFalse(accepts("example.com"));
        assertTrue(accepts("192.168.0.5"));
    }

    @Test
    void mistakesAreNamed() {
        assertNull(HostVerification.findInvalid(null));
        assertNull(HostVerification.findInvalid(" , "));
        assertNull(HostVerification.findInvalid("a.example.org, 10.0.0.1:80,[::1]:80"));
        assertEquals("b..org", HostVerification.findInvalid("a.example.org, b..org, -c"));
        assertEquals("[::1", HostVerification.findInvalid("[::1"));
        assertEquals("host:port", HostVerification.findInvalid("host:port"));
    }

    @Test
    void theScreenOfTheDomainNameKnowsWhatToSay() {
        assertTrue(HostVerification.isRecommended(config, "home.example.com"));
        assertFalse(HostVerification.isRecommended(config, ""), "the external address would be rejected");
        assertFalse(HostVerification.isRecommended(config, null));
        assertFalse(HostVerification.isExternalAddressRejected(config, null));
        HostVerification.save(config, true, null);
        assertFalse(HostVerification.isRecommended(config, "home.example.com"));
        assertTrue(HostVerification.isExternalAddressRejected(config, null));
        assertTrue(HostVerification.isExternalAddressRejected(config, "203.0.113.7"));
        HostVerification.save(config, true, "203.0.113.7");
        assertFalse(HostVerification.isExternalAddressRejected(config, "203.0.113.7"));
        assertTrue(HostVerification.isExternalAddressRejected(config, "203.0.113.8"));
        assertFalse(HostVerification.isExternalAddressRejected(config, null), "it may be the one entered");
    }
}
