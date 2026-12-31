package com.phlox.simpleserver.acme;

import org.jetbrains.annotations.Nullable;

/** How things stand with the certificate of Let's Encrypt, for showing it to the user. */
public final class AcmeStatus {
    /** What is being done right now. */
    public enum Step {
        CONNECTING,
        /** The record is written, but not all servers know it yet. Takes a minute or more. */
        WAITING_FOR_DNS,
        VALIDATING,
        ISSUING
    }

    /** Null when nothing is being done. */
    public final @Nullable Step step;
    /** What went wrong the last time, or null. */
    public final @Nullable AcmeError error;
    /** More about the error in the words of the authority, in English, or null. */
    public final @Nullable String detail;
    /** When the next attempt is due after an error, in milliseconds since the epoch; 0 if unknown. */
    public final long nextAttemptAt;
    /** When the certificate is going to be renewed; 0 if there is none. */
    public final long renewAt;
    /** Until when the stored certificate is valid; 0 if there is none. */
    public final long validUntil;
    /** Renewing keeps failing and the certificate is about to expire, or has done so already. */
    public final boolean urgent;

    AcmeStatus(@Nullable Step step, @Nullable AcmeError error, @Nullable String detail, long nextAttemptAt,
               long renewAt, long validUntil, boolean urgent) {
        this.step = step;
        this.error = error;
        this.detail = detail;
        this.nextAttemptAt = nextAttemptAt;
        this.renewAt = renewAt;
        this.validUntil = validUntil;
        this.urgent = urgent;
    }

    public boolean isBusy() {
        return step != null;
    }
}
