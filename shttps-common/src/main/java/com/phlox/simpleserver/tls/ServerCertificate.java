package com.phlox.simpleserver.tls;

import com.phlox.simpleserver.SHTTPSConfig;

import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateParsingException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The public part of the certificate the server uses, whoever has made it: what the settings show, and what can be handed to clients that are to trust it.
 */
public final class ServerCertificate {
    private static final int SAN_DNS = 2;
    private static final int SAN_IP = 7;

    /** The certificate of the server itself. */
    public final X509Certificate certificate;
    public final ServerKeyStore.Source source;
    private final List<X509Certificate> chain;

    private ServerCertificate(List<X509Certificate> chain, ServerKeyStore.Source source) {
        this.chain = chain;
        this.certificate = chain.get(0);
        this.source = source;
    }

    /**
     * The certificate a server starting now would use, see {@link ServerKeyStore}. A self-signed one
     * is made if it is needed and there is none yet. Too slow for a UI thread.
     *
     * @return null if there is nothing usable in the key store the user has installed
     */
    public static @Nullable ServerCertificate of(SHTTPSConfig config) throws GeneralSecurityException, IOException {
        ServerKeyStore used = ServerKeyStore.of(config);
        KeyStore keyStore = used.keyStore;
        for (String alias : Collections.list(keyStore.aliases())) {
            if (!keyStore.isKeyEntry(alias)) continue;
            Certificate[] stored = keyStore.getCertificateChain(alias);
            if (stored == null) continue;
            List<X509Certificate> chain = new ArrayList<>();
            for (Certificate c : stored) {
                if (c instanceof X509Certificate) chain.add((X509Certificate) c);
            }
            if (!chain.isEmpty()) return new ServerCertificate(chain, used.source);
        }
        return null;
    }

    public String getFingerprint() throws GeneralSecurityException {
        return SelfSignedCertificate.getFingerprint(certificate);
    }

    /**
     * The certificate and those that issued it, as far as they are known, for a {@code .crt} file.
     * All of them, because a client that is to trust a private authority needs the last one.
     */
    public String toPem() throws GeneralSecurityException {
        Base64.Encoder encoder = Base64.getMimeEncoder(64, new byte[]{'\n'});
        StringBuilder result = new StringBuilder();
        for (X509Certificate c : chain) {
            result.append("-----BEGIN CERTIFICATE-----\n")
                    .append(new String(encoder.encode(c.getEncoded()), StandardCharsets.US_ASCII))
                    .append("\n-----END CERTIFICATE-----\n");
        }
        return result.toString();
    }

    /**
     * The domain name of the server if this certificate is not made out to it, else null. Also null
     * for a name the generated certificate could not contain, since a new one would not help. The name
     * in the local network only counts for a generated one: no authority certifies such names.
     */
    public @Nullable String getMissingDomainName(SHTTPSConfig config) {
        String host = config.getExternalHost();
        boolean generated = source == ServerKeyStore.Source.SELF_SIGNED;
        if (host != null && !host.isEmpty() && !covers(host) &&
                (!generated || GeneratedCertificate.canContain(host))) return host;
        String lanName = config.getLanName();
        return generated && !lanName.isEmpty() && !covers(lanName) ? lanName : null;
    }

    /** Like browsers do it: only the alternative names count, and a wildcard stands for one label. */
    boolean covers(String host) {
        return covers(certificate, host);
    }

    public static boolean covers(X509Certificate certificate, String host) {
        Collection<List<?>> names;
        try {
            names = certificate.getSubjectAlternativeNames();
        } catch (CertificateParsingException e) {
            return false;
        }
        if (names == null) return false;
        String wanted = host.toLowerCase(Locale.ROOT);
        for (List<?> entry : names) {
            int type = (Integer) entry.get(0);
            if (type != SAN_DNS && type != SAN_IP) continue;
            String name = ((String) entry.get(1)).toLowerCase(Locale.ROOT);
            if (name.equals(wanted)) return true;
            int dot = wanted.indexOf('.');
            if (type == SAN_DNS && name.startsWith("*.") && dot > 0
                    && name.substring(1).equals(wanted.substring(dot))) return true;
        }
        return false;
    }
}
