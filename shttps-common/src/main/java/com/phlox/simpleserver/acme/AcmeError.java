package com.phlox.simpleserver.acme;

/** Why there is no (new) certificate. The user interface has a text for each. */
public enum AcmeError {
    /** Something is missing in the settings, see {@link AcmeSettings#check}. */
    NOT_CONFIGURED,
    /** The DNS service does not accept the token. */
    DNS_AUTH,
    /** The token is fine, but not for this. */
    DNS_FORBIDDEN,
    /** The DNS service does not know the name or rejects the change without saying why. */
    DNS_REJECTED,
    /** Trouble at the DNS service, or it asks for a pause. */
    DNS_FAILURE,
    /** The authority has not seen the proof: the DNS record, or this server behind port 443. */
    VALIDATION_FAILED,
    /** {@link AcmeValidation#PORT_443} is beyond this device. */
    PORT_UNSUPPORTED,
    /** The authority does not issue certificates for this name, or not to this account. */
    REFUSED,
    RATE_LIMITED,
    /** Trouble at the authority, or an answer that means nothing to us. */
    AUTHORITY_FAILURE,
    NO_CONNECTION,
    /** The certificate or its key could not be made or stored on this device. */
    INTERNAL
}
