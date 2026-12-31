package com.phlox.simpleserver.ddns;

/** Who keeps the DNS record, and what it takes to talk to them. */
public enum DdnsProvider {
    DUCKDNS("duckdns", null, false),
    NOIP("noip", "https://dynupdate.no-ip.com/nic/update", true),
    DYN("dyn", "https://members.dyndns.org/nic/update", true),
    DESEC("desec", "https://update.dedyn.io/", false),
    /** Not a DDNS service, but whoever has a domain there can change its records with a token. */
    CLOUDFLARE("cloudflare", null, false),
    /** Any other server speaking the dyndns2 protocol; its address is a setting. */
    DYNDNS2("dyndns2", null, true),
    /** Just a URL to open, with placeholders for the name and the address. */
    CUSTOM_URL("url", null, false);

    static final String DUCKDNS_SUFFIX = ".duckdns.org";

    /** The value stored in the config. */
    public final String id;
    /** Where dyndns2 updates go, or null when the provider has no fixed address for them. */
    final String updateUrl;
    /** Whether the user has to enter a user name. */
    public final boolean needsUsername;

    DdnsProvider(String id, String updateUrl, boolean needsUsername) {
        this.id = id;
        this.updateUrl = updateUrl;
        this.needsUsername = needsUsername;
    }

    /** Whether the user has to enter the address of the update server. */
    public boolean needsServer() {
        return this == DYNDNS2;
    }

    public boolean needsUrl() {
        return this == CUSTOM_URL;
    }

    /** Whether the user has to enter a token or a password. */
    public boolean needsSecret() {
        return this != CUSTOM_URL;
    }

    /** Whether that secret is called a token rather than a password by the provider. */
    public boolean secretIsToken() {
        return this == DUCKDNS || this == DESEC || this == CLOUDFLARE;
    }

    /**
     * DuckDNS itself speaks of "myhome" where the name is myhome.duckdns.org, so that is what people
     * enter.
     */
    public String completeHost(String host) {
        return this == DUCKDNS && !host.isEmpty() && host.indexOf('.') < 0 ? host + DUCKDNS_SUFFIX : host;
    }

    /**
     * What DuckDNS calls a name: "myhome" for myhome.duckdns.org and for everything below it, which
     * all leads to the same address.
     */
    public static String getDuckDnsName(String host) {
        String name = host.substring(0, host.length() - DUCKDNS_SUFFIX.length());
        return name.substring(name.lastIndexOf('.') + 1);
    }

    /** @return the provider stored under {@code id}, or the default one if there is no such. */
    public static DdnsProvider fromId(String id) {
        for (DdnsProvider provider : values()) {
            if (provider.id.equals(id)) return provider;
        }
        return DUCKDNS;
    }
}
