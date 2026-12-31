package com.phlox.simpleserver.ddns;

import org.jetbrains.annotations.Nullable;

/** Tells an address the internet can reach from everything else a server may answer with. */
public final class PublicIPv4 {
    private PublicIPv4() {}

    /**
     * Never resolves a name: {@code InetAddress} would take a word out of an error page for one and
     * ask the DNS about it.
     *
     * @return the address in its canonical form, or null if {@code text} is anything but a public
     * IPv4 address.
     */
    public static @Nullable String parse(@Nullable String text) {
        if (text == null) return null;
        String[] parts = text.trim().split("\\.", -1);
        if (parts.length != 4) return null;
        int[] octets = new int[4];
        for (int i = 0; i < 4; i++) {
            String part = parts[i];
            if (part.isEmpty() || part.length() > 3) return null;
            for (int j = 0; j < part.length(); j++) {
                char c = part.charAt(j);
                if (c < '0' || c > '9') return null;
                octets[i] = octets[i] * 10 + (c - '0');
            }
            if (octets[i] > 255) return null;
        }
        return isPublic(octets[0], octets[1], octets[2]) ?
                octets[0] + "." + octets[1] + "." + octets[2] + "." + octets[3] : null;
    }

    private static boolean isPublic(int a, int b, int c) {
        if (a == 0 || a == 10 || a == 127 || a >= 224) return false;
        if (a == 100 && b >= 64 && b < 128) return false;//carrier grade NAT
        if (a == 169 && b == 254) return false;
        if (a == 172 && b >= 16 && b < 32) return false;
        if (a == 192 && (b == 168 || (b == 0 && c == 0))) return false;
        return a != 198 || (b != 18 && b != 19);//benchmarking
    }
}
