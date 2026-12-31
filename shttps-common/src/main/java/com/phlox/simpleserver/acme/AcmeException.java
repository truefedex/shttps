package com.phlox.simpleserver.acme;

import org.jetbrains.annotations.Nullable;

/** Someone has said no. A connection that fails is an {@link java.io.IOException} instead. */
final class AcmeException extends Exception {
    final AcmeError error;
    /** The type of the problem the authority has named, without the common prefix. */
    final @Nullable String type;
    /** How long we have been asked to wait, or 0. */
    final long retryAfterMs;

    /** What the authority has said itself, or null. */
    final @Nullable String detail;
    /** Of the answer, or 0 if it was not about that. */
    final int httpCode;

    /** @param detail in the words of the authority */
    AcmeException(AcmeError error, @Nullable String type, @Nullable String detail, long retryAfterMs, int httpCode) {
        super(detail);
        this.error = error;
        this.type = type;
        this.detail = detail;
        this.retryAfterMs = retryAfterMs;
        this.httpCode = httpCode;
    }

    /** @param message only for the log; must not contain anything secret */
    AcmeException(AcmeError error, @Nullable String message) {
        super(message);
        this.error = error;
        this.type = null;
        this.detail = null;
        this.retryAfterMs = 0;
        this.httpCode = 0;
    }

    /** Whether asking for the same again would get the same answer. */
    boolean isDefinitive() {
        return httpCode >= 400 && httpCode < 500 && httpCode != 408 && httpCode != 429 &&
                error != AcmeError.RATE_LIMITED && !"badNonce".equals(type);
    }
}
