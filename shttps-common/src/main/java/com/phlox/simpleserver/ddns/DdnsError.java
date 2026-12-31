package com.phlox.simpleserver.ddns;

/** Why a name is not up to date. The user interface has a text for each. */
public enum DdnsError {
    /** No domain name, or one the chosen provider cannot have. */
    BAD_HOST(true),
    /** A field the provider needs is empty, or an address in the settings is not an https one. */
    BAD_SETTINGS(true),
    /** Wrong user name, password or token. */
    BAD_AUTH(true),
    /** The provider does not know the name, or it belongs to someone else. */
    UNKNOWN_HOST(true),
    /** The name has several addresses, and nothing says which one is to be changed. */
    SEVERAL_ADDRESSES(true),
    /** The provider says no without saying why. DuckDNS never says more than this. */
    REJECTED(true),
    /** Blocked for too many updates. */
    BLOCKED(true),
    /** The provider wants a paid account for this. */
    PAID_FEATURE(true),
    /** Trouble on the provider's side. */
    PROVIDER_FAILURE(false),
    RATE_LIMITED(false),
    /** An answer that means nothing to us. */
    UNEXPECTED_ANSWER(false),
    NO_CONNECTION(false),
    /** The device is on a network the settings rule out. */
    WAITING_FOR_WIFI(false);

    /** Trying again cannot help until the user has changed something. */
    public final boolean permanent;

    DdnsError(boolean permanent) {
        this.permanent = permanent;
    }
}
