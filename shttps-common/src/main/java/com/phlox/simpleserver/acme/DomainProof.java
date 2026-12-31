package com.phlox.simpleserver.acme;

import java.io.IOException;
import java.security.GeneralSecurityException;

/** One way of showing to the authority that a domain name is the user's. */
interface DomainProof {
    /** What the authority calls it. */
    String getType();

    /** @param digest see {@link AcmeAccountKey#getProof} */
    void publish(byte[] digest) throws IOException, AcmeException, GeneralSecurityException;

    /** Called after every {@link #publish}, even if that has failed. */
    void withdraw(byte[] digest) throws IOException, AcmeException;

    /**
     * How long it takes until everybody can see it.
     *
     * @param failedBefore whether the authority has not found it the last time
     */
    long getDelayMs(boolean failedBefore);
}
