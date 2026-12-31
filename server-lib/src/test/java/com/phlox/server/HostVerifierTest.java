package com.phlox.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetAddress;
import java.util.List;

public class HostVerifierTest {
    private final HostVerifier verifier =
            new HostVerifier(List.of("Home.example.com", "203.0.113.9", "[2001:db8::9]", "fd00:0:0::5"));

    @ParameterizedTest
    @CsvSource({
            //the names, whatever address the connection has come to
            "home.example.com,            203.0.113.7,   true",
            "HOME.example.com.:8443,      192.168.0.5,   true",
            "203.0.113.9:80,              192.168.0.5,   true",
            "[2001:DB8:0::9]:80,          192.168.0.5,   true",
            "[fd00::5],                   192.168.0.5,   true",
            "home.example.com.evil.org,   192.168.0.5,   false",
            "evil.org,                    192.168.0.5,   false",
            "evil.org,                    127.0.0.1,     false",
            //the address of this side
            "192.168.0.5:8080,            192.168.0.5,   true",
            "192.168.0.6,                 192.168.0.5,   false",
            "10.1.2.3,                    10.1.2.3,      true",
            "100.100.1.2,                 100.100.1.2,   true",
            "[fe80::1],                   fe80::1%1,     true",
            "[fd12:0:0::0001]:80,         fd12::1,       true",
            "[fd12::2],                   fd12::1,       false",
            "127.0.0.1:8080,              127.0.0.1,     true",
            "[::1]:8080,                  ::1,           true",
            "localhost:8080,              127.0.0.1,     true",
            "LocalHost,                   ::1,           true",
            "localhost,                   192.168.0.5,   false",
            //not a public one, of the router or of this machine
            "203.0.113.7,                 192.168.0.5,   false",
            "203.0.113.7,                 203.0.113.7,   false",
            "100.128.0.1,                 100.128.0.1,   false",
            "[2001:db8::1],               2001:db8::1,   false",
            //nonsense
            "'',                          192.168.0.5,   false",
            ":80,                         192.168.0.5,   false",
            "[::1,                        ::1,           false",
            "::1,                         ::1,           false",
            ",                            192.168.0.5,   false",
    })
    void requestsAreAcceptedByTheirHost(String header, String localAddress, boolean expected) throws Exception {
        assertEquals(expected, verifier.accepts(header, InetAddress.getByName(localAddress)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"::", "::1", "1::", "fe80::1:2", "1:2:3:4:5:6:7:8", "1::8", "ABCD:0:0:0:0:0:0:ef01"})
    void ipv6AddressesAreReadAsTheJdkDoes(String text) throws Exception {
        assertArrayEquals(InetAddress.getByName(text).getAddress(), HostVerifier.parseIPv6(text));
    }

    @Test
    void anythingElseIsNotAnIpv6Address() {
        for (String text : new String[]{"", ":", ":::", "1:2", "1::2::3", "1:2:3:4:5:6:7:8:9", "1:2:3:4::5:6:7:8",
                "12345::", "g::", "-1::", "1:2:3:4:5:6:7:", ":1:2:3:4:5:6:7", "example.com", "192.168.0.1", "\u0661::"}) {
            assertNull(HostVerifier.parseIPv6(text), text);
        }
    }
}
