package com.phlox.simpleserver.tls;

import com.phlox.simpleserver.SHTTPSConfig;

import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.time.Instant;

/**
 * The one place that decides which certificate the server uses: the one the user has installed, else
 * the one of Let's Encrypt if that is wanted and there is a valid one, else the self-signed one.
 */
public final class ServerKeyStore {
    public enum Source {
        /** From a file of the user's. */
        INSTALLED,
        LETS_ENCRYPT,
        /** Made by {@link GeneratedCertificate}. */
        SELF_SIGNED
    }

    /** The key stores made here are never written anywhere, so their password protects nothing. */
    private static final String IN_MEMORY_PASSWORD = "in-memory";

    public final KeyStore keyStore;
    /** Null if the user has installed a certificate without a password, which cannot be served. */
    public final @Nullable String keyPassword;
    public final Source source;

    private ServerKeyStore(KeyStore keyStore, @Nullable String keyPassword, Source source) {
        this.keyStore = keyStore;
        this.keyPassword = keyPassword;
        this.source = source;
    }

    /** Makes a self-signed certificate if it comes to that. Too slow for a UI thread. */
    public static ServerKeyStore of(SHTTPSConfig config) throws GeneralSecurityException, IOException {
        KeyStore installed = config.getTLSCert();
        if (installed != null) {
            String storePassword = config.getTLSKeystorePassword();
            String keyPassword = config.getTLSKeyPassword();
            //for compatibility: a key password that is not set is the same as that of the store
            if (storePassword != null && (keyPassword == null || keyPassword.isEmpty())) keyPassword = storePassword;
            return new ServerKeyStore(installed, storePassword == null ? null : keyPassword, Source.INSTALLED);
        }
        if (config.isAcmeEnabled()) {
            IssuedCertificate issued = IssuedCertificate.load(config);
            //also when it is for another name than the one in the settings now: that name may still
            //lead here, and the self-signed certificate would be no better for the new one
            if (issued != null && !issued.isExpired(Instant.now())) {
                return new ServerKeyStore(issued.toKeyStore(IN_MEMORY_PASSWORD), IN_MEMORY_PASSWORD,
                        Source.LETS_ENCRYPT);
            }
        }
        return new ServerKeyStore(GeneratedCertificate.getOrCreate(config).toKeyStore(IN_MEMORY_PASSWORD),
                IN_MEMORY_PASSWORD, Source.SELF_SIGNED);
    }
}
