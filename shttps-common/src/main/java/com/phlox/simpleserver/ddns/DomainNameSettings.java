package com.phlox.simpleserver.ddns;

import com.phlox.simpleserver.SHTTPSConfig;
import com.phlox.simpleserver.mdns.LanName;

import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;
import java.util.Set;

/**
 * What the user is editing on the domain name screen: the text of the fields as it is, checked and
 * stored in one go. Shared by the applications so that they agree on what is acceptable.
 */
public final class DomainNameSettings {
    public enum Problem {
        INVALID_HOST,
        INVALID_PORT,
        INVALID_LAN_NAME,
        /** The chosen provider cannot update this name, or there is none. */
        HOST_NOT_FOR_PROVIDER,
        /** A field of the provider is empty, or an address is not an https one. */
        INCOMPLETE
    }

    /** What {@link com.phlox.simpleserver.SHTTPSApp#onDomainNameSettingsChanged} has to start anew. */
    public enum Change { DDNS, PORT_MAPPING, LAN_NAME }

    public String host;
    /** Empty for "the same as the server". */
    public String externalPort;
    /** The name in the local network; ".local" may be left out. */
    public String lanName;
    public boolean upnpEnabled;
    public boolean ddnsEnabled;
    public DdnsProvider provider;
    public String server;
    public String username;
    public String secret;
    public String url;
    public boolean wifiOnly;

    public static DomainNameSettings load(SHTTPSConfig config) {
        DomainNameSettings result = new DomainNameSettings();
        result.host = config.getExternalHost();
        result.externalPort = config.getExternalPort() > 0 ? Integer.toString(config.getExternalPort()) : "";
        result.lanName = config.getLanName();
        result.upnpEnabled = config.isUpnpEnabled();
        result.ddnsEnabled = config.isDdnsEnabled();
        result.provider = config.getDdnsProvider();
        result.server = config.getDdnsServer();
        result.username = config.getDdnsUsername();
        result.secret = config.getDdnsSecret();
        result.url = config.getDdnsUrl();
        result.wifiOnly = config.isDdnsWifiOnly();
        return result;
    }

    /** The host name as it would be stored, or null if the field holds something else. */
    public @Nullable String getNormalizedHost() {
        String normalized = ExternalHost.normalize(host);
        return normalized != null && ddnsEnabled ? provider.completeHost(normalized) : normalized;
    }

    /** The port as it would be stored, 0 for "the same as the server", -1 for nonsense. */
    private int parsePort() {
        String text = externalPort.trim();
        if (text.isEmpty()) return 0;
        try {
            int port = Integer.parseInt(text);
            return port >= 1 && port <= 65535 ? port : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * Whether to point out that port 80 may lead here as well: those who leave out the https then
     * are redirected, see {@link com.phlox.server.handlers.HttpsRedirectHandler}.
     */
    public boolean isPort80Advised(SHTTPSConfig config) {
        String normalizedHost = getNormalizedHost();
        int port = parsePort();
        return config.getUseTLS() && normalizedHost != null && !normalizedHost.isEmpty() &&
                port >= 0 && (port == 0 ? config.getPort() : port) != 80;
    }

    public @Nullable Problem check() {
        String normalizedHost = getNormalizedHost();
        if (normalizedHost == null) return Problem.INVALID_HOST;
        if (parsePort() < 0) return Problem.INVALID_PORT;
        if (LanName.normalize(lanName) == null) return Problem.INVALID_LAN_NAME;
        if (!ddnsEnabled) return null;
        //with a URL of one's own the name does not have to be in it, but there is nothing to show
        //for the updates without one
        if (normalizedHost.isEmpty()) return Problem.HOST_NOT_FOR_PROVIDER;
        DdnsError error = new DdnsRequest(provider, normalizedHost, server, username, secret, url).getProblem();
        if (error == null) return null;
        return error == DdnsError.BAD_HOST ? Problem.HOST_NOT_FOR_PROVIDER : Problem.INCOMPLETE;
    }

    /**
     * Stores what {@link #check()} had nothing against.
     *
     * @return what {@link com.phlox.simpleserver.SHTTPSApp#onDomainNameSettingsChanged} has to be
     * told now, possibly nothing.
     */
    public Set<Change> save(SHTTPSConfig config) {
        String normalizedHost = getNormalizedHost();
        int port = parsePort();
        String normalizedLanName = LanName.normalize(lanName);
        if (normalizedHost == null || port < 0 || normalizedLanName == null) {
            throw new IllegalStateException("Not checked");
        }
        host = normalizedHost;
        lanName = normalizedLanName;
        server = server.trim();
        username = username.trim();
        secret = secret.trim();
        url = url.trim();

        Set<Change> changes = EnumSet.noneOf(Change.class);
        DomainNameSettings old = load(config);
        if (port != config.getExternalPort()) {
            config.setExternalPort(port);
            if (upnpEnabled) changes.add(Change.PORT_MAPPING);
        }
        if (upnpEnabled != old.upnpEnabled) { config.setUpnpEnabled(upnpEnabled); changes.add(Change.PORT_MAPPING); }
        if (!lanName.equals(old.lanName)) { config.setLanName(lanName); changes.add(Change.LAN_NAME); }

        boolean changed = false;
        //one by one: every write is a file on desktop, and encryption for the secrets on Android
        if (!host.equals(old.host)) { config.setExternalHost(host); changed = true; }
        if (provider != old.provider) { config.setDdnsProvider(provider); changed = true; }
        if (!server.equals(old.server)) { config.setDdnsServer(server); changed = true; }
        if (!username.equals(old.username)) { config.setDdnsUsername(username); changed = true; }
        if (!secret.equals(old.secret)) { config.setDdnsSecret(secret); changed = true; }
        if (!url.equals(old.url)) { config.setDdnsUrl(url); changed = true; }
        if (wifiOnly != old.wifiOnly) { config.setDdnsWifiOnly(wifiOnly); changed = true; }
        if (ddnsEnabled != old.ddnsEnabled) { config.setDdnsEnabled(ddnsEnabled); changed = true; }
        if (changed) changes.add(Change.DDNS);
        return changes;
    }
}
