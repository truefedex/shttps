package com.phlox.simpleserver.ddns;

import java.io.IOException;

/**
 * Asks a server on the internet which address our requests come from. Behind a home router that is
 * the address of the router, which no device behind it can look up by itself.
 */
final class ExternalAddressDetector {
    /** Each has an IPv4 address only, so the answer is one as well. */
    static final String[] SERVICES = {
            "https://api.ipify.org",
            "https://checkip.amazonaws.com"
    };

    private final DdnsHttp http;
    private final String userAgent;

    ExternalAddressDetector(DdnsHttp http, String userAgent) {
        this.http = http;
        this.userAgent = userAgent;
    }

    /** @throws IOException when no service came up with a public IPv4 address. */
    String detect() throws IOException {
        for (String service : SERVICES) {
            try {
                DdnsHttp.Response response = http.get(service, userAgent, null);
                //a captive portal answers too, with a page
                String address = response.code == 200 ? PublicIPv4.parse(response.body) : null;
                if (address != null) return address;
            } catch (IOException ignored) {
                //the next one may be reachable
            }
        }
        throw new IOException("No external address");
    }
}
