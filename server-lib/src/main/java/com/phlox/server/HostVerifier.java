package com.phlox.server;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Decides by the Host header whether a request is meant for this server. That turns away scanners,
 * which only know an address, and websites that make the browser of a visitor send requests to the
 * local network (DNS rebinding): those can point a name of their own here, but not change what the
 * browser puts into the header.
 * <p>
 * Accepted are the given names and the address the connection has come to, unless that is a public
 * one: requests for it are just what a scanner sends.
 */
public final class HostVerifier {
    private final Set<String> names = new HashSet<>();

    /** @param names host names and addresses, without a port */
    public HostVerifier(@NotNull Collection<String> names) {
        for (String name : names) this.names.add(canonical(name));
    }

    /**
     * @param hostHeader with or without a port
     * @param localAddress the address of this side of the connection
     */
    public boolean accepts(@Nullable String hostHeader, @NotNull InetAddress localAddress) {
        String host = hostHeader == null ? null : withoutPort(hostHeader.trim());
        if (host == null || host.isEmpty()) return false;
        host = canonical(host);
        if (names.contains(host)) return true;
        if (localAddress.isLoopbackAddress() && host.equals("localhost")) return true;
        return !isPublic(localAddress) && host.equals(textOf(localAddress));
    }

    /** IPv6 addresses come in brackets ("[::1]:8080"), so there the port is what follows those. */
    private static @Nullable String withoutPort(String host) {
        if (host.startsWith("[")) {
            int end = host.indexOf(']');
            return end < 0 ? null : host.substring(1, end);
        }
        int colon = host.indexOf(':');
        return colon < 0 ? host : host.substring(0, colon);
    }

    /** One spelling for everything that means the same. */
    private static String canonical(String host) {
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
        byte[] address = parseIPv6(host);
        if (address != null) {
            try {
                return textOf(InetAddress.getByAddress(address));
            } catch (UnknownHostException e) {
                throw new IllegalStateException(e);//only for a wrong number of bytes
            }
        }
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        return host.toLowerCase(Locale.ROOT);
    }

    private static String textOf(InetAddress address) {
        String text = address.getHostAddress();
        int zone = text.indexOf('%');
        return zone < 0 ? text : text.substring(0, zone);
    }

    private static boolean isPublic(InetAddress address) {
        if (address.isLoopbackAddress() || address.isSiteLocalAddress() || address.isLinkLocalAddress()) return false;
        byte[] bytes = address.getAddress();
        //100.64.0.0/10: behind the NAT of a provider, and VPNs such as Tailscale
        if (address instanceof Inet4Address) return bytes[0] != 100 || (bytes[1] & 0xC0) != 64;
        return (bytes[0] & 0xFE) != 0xFC;//unique local addresses
    }

    /**
     * Not left to InetAddress, which may ask the DNS about what it does not recognize - and this
     * comes from anybody.
     *
     * @return null if this is not an IPv6 address. Those that end like an IPv4 one are not known.
     */
    public static byte @Nullable [] parseIPv6(@NotNull String text) {
        int gap = text.indexOf("::");
        String[] head = groups(gap < 0 ? text : text.substring(0, gap));
        String[] tail = groups(gap < 0 ? "" : text.substring(gap + 2));
        int count = head.length + tail.length;
        if (gap < 0 ? count != 8 : count > 7) return null;
        byte[] result = new byte[16];
        for (int i = 0; i < count; i++) {
            String group = i < head.length ? head[i] : tail[i - head.length];
            if (group.isEmpty() || group.length() > 4) return null;
            int value = 0;
            for (int j = 0; j < group.length(); j++) {
                char c = group.charAt(j);
                int digit = c < 128 ? Character.digit(c, 16) : -1;
                if (digit < 0) return null;
                value = value * 16 + digit;
            }
            int position = i < head.length ? i : 8 - count + i;
            result[position * 2] = (byte) (value >> 8);
            result[position * 2 + 1] = (byte) value;
        }
        return result;
    }

    private static String[] groups(String text) {
        return text.isEmpty() ? new String[0] : text.split(":", -1);
    }
}
