package com.phlox.simpleserver.acme;

import com.phlox.simpleserver.SHTTPSConfig;

/** How it is proven to the authority that the domain name is the user's. */
public enum AcmeValidation {
    /** The name is at DuckDNS, deSEC or Cloudflare, and its records can be changed with the token for DDNS. */
    DNS("dns"),
    /** Any name that leads here; port 443 has to be open and to end at this server. */
    PORT_443("port443"),
    /**
     * Any name, without an open port: a CNAME record the user creates once sends the authority on
     * to a name at DuckDNS or deSEC that exists for nothing else.
     */
    CNAME("cname");

    /** The value stored in the config. */
    public final String id;

    AcmeValidation(String id) {
        this.id = id;
    }

    /** What the user has chosen, or what suits the domain name as long as that is nothing. */
    public static AcmeValidation of(SHTTPSConfig config) {
        String id = config.getAcmeValidation();
        for (AcmeValidation validation : values()) {
            if (validation.id.equals(id)) return validation;
        }
        return DnsTxtRecord.isPossible(config) || DnsTxtRecord.getService(config.getExternalHost()) != null ?
                DNS : PORT_443;
    }
}
