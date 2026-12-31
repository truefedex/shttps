package com.phlox.simpleserver.ddns;

import com.phlox.server.HostVerifier;
import com.phlox.simpleserver.SHTTPSConfig;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The setting "Verify host http header": which names requests may be for. Those of the domain name screen
 * and the addresses in the local network need not be entered, so mostly nothing has to be.
 */
public final class HostVerification {
    private HostVerification() {}

    /** @return null if requests for any name are answered */
    public static @Nullable HostVerifier of(SHTTPSConfig config) {
        if (!config.getVerifyHost()) return null;
        List<String> names = getAdditionalNames(config);
        names.addAll(getOwnNames(config));
        return new HostVerifier(names);
    }

    /** The names from the domain name screen, which are accepted without being entered again. */
    public static List<String> getOwnNames(SHTTPSConfig config) {
        List<String> names = new ArrayList<>();
        if (!config.getExternalHost().isEmpty()) names.add(config.getExternalHost());
        if (!config.getLanName().isEmpty()) names.add(config.getLanName());
        return names;
    }

    /** What the user has entered. Until 3.5.0 that was a single name, stored as it was typed. */
    public static List<String> getAdditionalNames(SHTTPSConfig config) {
        return parseAll(config.getHost());
    }

    private static List<String> parseAll(@Nullable String text) {
        Set<String> names = new LinkedHashSet<>();
        for (String entry : split(text)) {
            String name = parse(entry);
            if (name != null) names.add(name);
        }
        return new ArrayList<>(names);
    }

    /** @return the first entry that is neither a name nor an address, or null if all are fine */
    public static @Nullable String findInvalid(@Nullable String names) {
        for (String entry : split(names)) {
            if (parse(entry) == null) return entry;
        }
        return null;
    }

    /** Stores what the user has entered; to be followed by SHTTPSApp.onHostVerificationChanged(). */
    public static void save(SHTTPSConfig config, boolean enabled, @Nullable String names) {
        List<String> tidy = parseAll(names);
        config.setHost(tidy.isEmpty() ? null : String.join(", ", tidy));
        config.setVerifyHost(enabled);
    }

    /** Whether to recommend the check: with a name, nobody has to use the external address. */
    public static boolean isRecommended(SHTTPSConfig config, @Nullable String externalHost) {
        return !config.getVerifyHost() && externalHost != null && !externalHost.isEmpty();
    }

    /**
     * Whether the external URL cannot work because it consists of an address.
     *
     * @param address the one the router reports; null while that is not known
     */
    public static boolean isExternalAddressRejected(SHTTPSConfig config, @Nullable String address) {
        if (!config.getVerifyHost()) return false;
        List<String> names = getAdditionalNames(config);
        return address == null ? names.isEmpty() : !names.contains(address);
    }

    private static List<String> split(@Nullable String names) {
        List<String> result = new ArrayList<>();
        if (names == null) return result;
        for (String entry : names.split("[\\s,;]+")) {
            if (!entry.isEmpty()) result.add(entry);
        }
        return result;
    }

    /** A whole URL will do, and a port does not matter. */
    private static @Nullable String parse(String entry) {
        int scheme = entry.indexOf("://");
        String host = (scheme < 0 ? entry : entry.substring(scheme + 3)).split("[/?#]", 2)[0];
        int bracket = host.startsWith("[") ? host.indexOf(']') : -1;
        String address = bracket < 0 ? host : host.substring(1, bracket);
        if (HostVerifier.parseIPv6(address) != null) return address;
        String name = ExternalHost.normalize(host.replaceFirst(":\\d*$", ""));
        return name == null || name.isEmpty() ? null : name;
    }
}
