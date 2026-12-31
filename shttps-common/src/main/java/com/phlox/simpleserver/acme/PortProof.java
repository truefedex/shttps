package com.phlox.simpleserver.acme;

import com.phlox.simpleserver.tls.SelfSignedCertificate;

import org.jetbrains.annotations.Nullable;

import java.io.Closeable;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.time.Instant;

/**
 * The authority connects to port 443 of the name and asks for a protocol of its own (RFC 8737). It
 * is this server that answers, with a certificate that is good for nothing else; everybody else goes
 * on getting the usual one.
 */
final class PortProof implements DomainProof {
    private static final String PROTOCOL = "acme-tls/1";
    /** The key store is never written anywhere, so this protects nothing. */
    private static final String IN_MEMORY_PASSWORD = "in-memory";

    private final String host;
    private final AcmeUpdater.Host server;
    private final Instant now;
    private @Nullable Closeable answering;

    PortProof(String host, AcmeUpdater.Host server, Instant now) {
        this.host = host;
        this.server = server;
        this.now = now;
    }

    @Override
    public String getType() {
        return "tls-alpn-01";
    }

    @Override
    public void publish(byte[] digest) throws IOException, AcmeException, GeneralSecurityException {
        answering = server.answerProtocol(PROTOCOL, SelfSignedCertificate.forValidation(host, digest, now)
                .toKeyStore(IN_MEMORY_PASSWORD), IN_MEMORY_PASSWORD);
        if (answering == null) throw new AcmeException(AcmeError.PORT_UNSUPPORTED, null);
    }

    @Override
    public void withdraw(byte[] digest) throws IOException {
        if (answering != null) answering.close();
        answering = null;
    }

    @Override
    public long getDelayMs(boolean failedBefore) {
        return 0;
    }
}
