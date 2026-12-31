package com.phlox.simpleserver.tls;

import com.phlox.server.utils.SHTTPSLoggerProxy;
import com.phlox.simpleserver.SHTTPSConfig;
import com.phlox.simpleserver.ddns.HostVerification;

import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The certificate the server makes for itself when TLS is on and the user has installed none.
 * It lives in the config, so every profile has its own, and is made on first use.
 * <p>
 * It is replaced when it has expired or cannot be used, and on request - but not when the address of
 * the device changes: browsers would ask their users to accept the new one each time.
 * <p>
 * Synchronized on the class, since the server starts on one thread while a settings screen asks on
 * another, and both must get the same certificate.
 */
public final class GeneratedCertificate {
    private static final SHTTPSLoggerProxy.Logger logger = SHTTPSLoggerProxy.getLogger(GeneratedCertificate.class);

    private static final int MAX_ADDRESSES = 16;
    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");
    private static final Pattern DNS_NAME = Pattern.compile(
            "(?=.{1,253}$)[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)*");

    private GeneratedCertificate() {}

    /** The certificate to serve. May take a while: on Android the key is encrypted. */
    public static synchronized SelfSignedCertificate getOrCreate(SHTTPSConfig config)
            throws GeneralSecurityException, IOException {
        SelfSignedCertificate stored = load(config);
        return stored != null ? stored : regenerate(config);
    }

    /** Replaces the certificate. A running server goes on with the old one until it is restarted. */
    public static synchronized SelfSignedCertificate regenerate(SHTTPSConfig config)
            throws GeneralSecurityException, IOException {
        Set<String> names = new LinkedHashSet<>();
        Set<InetAddress> addresses = new LinkedHashSet<>();
        names.add("localhost");
        for (String name : HostVerification.getOwnNames(config)) addName(name, names, addresses);
        for (String name : HostVerification.getAdditionalNames(config)) addName(name, names, addresses);
        addresses.add(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}));
        addresses.add(InetAddress.getByName("::1"));
        addLocalAddresses(addresses);

        SelfSignedCertificate created = SelfSignedCertificate.generate(names, addresses, Instant.now());
        Base64.Encoder encoder = Base64.getEncoder();
        config.setGeneratedTLSKey(encoder.encodeToString(created.privateKey.getEncoded()));
        config.setGeneratedTLSCert(encoder.encodeToString(created.certificate.getEncoded()));
        logger.i("New self-signed certificate for " + names + " " + addresses);
        return created;
    }

    /**
     * What {@link #getOrCreate} would serve, without creating anything and without touching the key -
     * cheap enough for a user interface.
     *
     * @return null if there is no certificate yet, or the one there is has expired.
     */
    public static @Nullable X509Certificate peek(SHTTPSConfig config) {
        String encoded = config.getGeneratedTLSCert();
        if (encoded == null || encoded.isEmpty()) return null;
        try {
            X509Certificate certificate = SelfSignedCertificate.parse(Base64.getDecoder().decode(encoded));
            //only the end counts. "Not valid yet" is a clock that is behind, as on devices that lose
            //the time without power, and no reason to throw away a good certificate
            return certificate.getNotAfter().toInstant().isAfter(Instant.now()) ? certificate : null;
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            logger.e("The stored self-signed certificate is unreadable", e);
            return null;
        }
    }

    private static @Nullable SelfSignedCertificate load(SHTTPSConfig config) {
        X509Certificate certificate = peek(config);
        if (certificate == null) return null;
        String encodedKey = config.getGeneratedTLSKey();
        if (encodedKey == null || encodedKey.isEmpty()) return null;
        try {
            PrivateKey key = KeyFactory.getInstance(certificate.getPublicKey().getAlgorithm())
                    .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(encodedKey)));
            SelfSignedCertificate stored = new SelfSignedCertificate(certificate, key);
            //the two are stored one after the other, and storing a secret may fail
            if (stored.isKeyMatching()) return stored;
            logger.e("The key of the self-signed certificate belongs to another one");
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            //without the exception: its message may quote the key
            logger.e("The key of the self-signed certificate is unreadable: " + e.getClass().getName());
        }
        return null;
    }

    /** Whether a certificate made now would be valid for this host, once it is in the config. */
    public static boolean canContain(String host) {
        Set<String> names = new LinkedHashSet<>();
        Set<InetAddress> addresses = new LinkedHashSet<>();
        addName(host, names, addresses);
        return !names.isEmpty() || !addresses.isEmpty();
    }

    /** Adds what the user has entered as a host, which may be an address and may have a port. */
    static void addName(@Nullable String host, Collection<String> names, Collection<InetAddress> addresses) {
        if (host == null) return;
        String name = host.trim().toLowerCase(Locale.ROOT);
        int colon = name.indexOf(':');
        if (colon >= 0 && colon == name.lastIndexOf(':')) name = name.substring(0, colon);
        if (IPV4.matcher(name).matches()) {
            byte[] address = new byte[4];
            String[] parts = name.split("\\.");
            for (int i = 0; i < address.length; i++) {
                int part = Integer.parseInt(parts[i]);
                if (part > 255) return;
                address[i] = (byte) part;
            }
            try {
                addresses.add(InetAddress.getByAddress(address));
            } catch (UnknownHostException ignored) {
                //only for a wrong number of bytes
            }
        } else if (DNS_NAME.matcher(name).matches()) {
            names.add(name);
        }
    }

    /**
     * The IPv4 addresses in the local networks. Not the IPv6 ones, most of which are replaced every
     * day, and not those of point-to-point links: mobile data and VPNs.
     */
    private static void addLocalAddresses(Collection<InetAddress> addresses) {
        try {
            for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!network.isUp() || network.isLoopback() || network.isPointToPoint()) continue;
                for (InetAddress address : Collections.list(network.getInetAddresses())) {
                    if (addresses.size() >= MAX_ADDRESSES) return;
                    if (address instanceof Inet4Address && !address.isLinkLocalAddress()) addresses.add(address);
                }
            }
        } catch (SocketException | NullPointerException e) {
            //no interfaces at all is null on Android; the certificate is as good without them
            logger.w("Can't list the network interfaces for the certificate", e);
        }
    }
}
