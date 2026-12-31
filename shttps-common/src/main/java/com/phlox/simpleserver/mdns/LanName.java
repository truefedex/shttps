package com.phlox.simpleserver.mdns;

import com.phlox.simpleserver.SHTTPSConfig;

import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.regex.Pattern;

/** The name of this server in the local network, such as "myservice.local". */
public final class LanName {
    private static final String SUFFIX = ".local";
    private static final Pattern LABEL = Pattern.compile("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?");

    private LanName() {}

    /**
     * Turns what the user has typed into a name; ".local" may be left out.
     *
     * @return an empty string for empty input, null for what cannot be one: other endings are left
     * to the DNS by every device, and further dots by some.
     */
    public static @Nullable String normalize(@Nullable String input) {
        String name = input == null ? "" : input.trim().toLowerCase(Locale.ROOT);
        if (name.isEmpty()) return "";
        int scheme = name.indexOf("://");
        if (scheme >= 0) name = name.substring(scheme + 3);
        name = name.replaceFirst("(:\\d*)?(/.*)?$", "");
        if (name.endsWith(".")) name = name.substring(0, name.length() - 1);
        if (name.endsWith(SUFFIX)) name = name.substring(0, name.length() - SUFFIX.length());
        return LABEL.matcher(name).matches() ? name + SUFFIX : null;
    }

    /** @return the URL to open in the local network, or null without a name. */
    public static @Nullable String getUrl(SHTTPSConfig config) {
        String name = config.getLanName();
        if (name.isEmpty()) return null;
        boolean tls = config.getUseTLS();
        int port = config.getPort();
        return (tls ? "https://" : "http://") + name + (port == (tls ? 443 : 80) ? "" : ":" + port);
    }
}
