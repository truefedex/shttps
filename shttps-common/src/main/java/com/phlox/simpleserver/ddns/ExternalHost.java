package com.phlox.simpleserver.ddns;

import com.phlox.simpleserver.SHTTPSConfig;
import com.phlox.simpleserver.tls.IssuedCertificate;
import com.phlox.simpleserver.upnp.PortMappingStatus;

import org.jetbrains.annotations.Nullable;

import java.net.IDN;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/** The name this server has on the internet, and what goes with offering it there. */
public final class ExternalHost {
    private ExternalHost() {}

    /** Things about the settings the user should know before relying on the external URL. */
    public enum Warning {
        NO_AUTHENTICATION,
        NO_TLS,
        /** The certificate this server has made for itself: visitors get a warning from their browser. */
        SELF_SIGNED_CERTIFICATE
    }

    /**
     * Turns what a user typed or pasted - possibly a whole URL - into a host name.
     *
     * @return an empty string for empty input, null for something that is not a host name.
     */
    public static @Nullable String normalize(@Nullable String input) {
        if (input == null) return "";
        String host = input.trim();
        int scheme = host.indexOf("://");
        if (scheme >= 0) host = host.substring(scheme + 3);
        for (int i = 0; i < host.length(); i++) {
            char c = host.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                host = host.substring(0, i);
                break;
            }
        }
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        if (host.isEmpty()) return input.trim().isEmpty() ? "" : null;
        try {
            host = IDN.toASCII(host).toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (host.length() > 253) return null;
        for (String label : host.split("\\.", -1)) {
            if (label.isEmpty() || label.length() > 63) return null;
            if (label.startsWith("-") || label.endsWith("-")) return null;
            for (int i = 0; i < label.length(); i++) {
                char c = label.charAt(i);
                boolean allowed = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '_';
                if (!allowed) return null;
            }
        }
        return host;
    }

    /**
     * @param portMapping what the router says; without a domain name its address has to do
     * @return the URL to open from outside, or null when neither of the two is known.
     */
    public static @Nullable String getUrl(SHTTPSConfig config, @Nullable PortMappingStatus portMapping) {
        String host = config.getExternalHost();
        if (host.isEmpty()) {
            if (portMapping == null || portMapping.externalAddress == null) return null;
            host = portMapping.externalAddress;
        }
        int port = getPort(config);
        boolean tls = config.getUseTLS();
        String url = (tls ? "https://" : "http://") + host;
        return port == (tls ? 443 : 80) ? url : url + ":" + port;
    }

    /** @return the port this server has from outside */
    public static int getPort(SHTTPSConfig config) {
        int port = config.getExternalPort();
        return port > 0 ? port : config.getPort();
    }

    /**
     * What to warn about whatever the name is; see {@link HostVerification} for what depends on it.
     * Only looks whether there is a certificate: opening one takes a second on a slow device.
     */
    public static Set<Warning> getWarnings(SHTTPSConfig config) {
        EnumSet<Warning> result = EnumSet.noneOf(Warning.class);
        if (config.getAuthMode() == SHTTPSConfig.AuthMode.NONE) result.add(Warning.NO_AUTHENTICATION);
        if (!config.getUseTLS()) {
            result.add(Warning.NO_TLS);
        } else if (config.getTLSCertBytes() == null && !IssuedCertificate.isInUse(config)) {
            result.add(Warning.SELF_SIGNED_CERTIFICATE);
        }
        return result;
    }
}
