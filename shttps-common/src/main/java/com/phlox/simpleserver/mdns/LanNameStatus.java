package com.phlox.simpleserver.mdns;

/** How things stand with the name in the local network, for showing it to the user. */
public enum LanNameStatus {
    /** Whether another device has the name is being found out. */
    CHECKING,
    /** The name leads here. */
    ACTIVE,
    /** Another device has it. */
    NAME_TAKEN,
    /** There is no local network to be found in. */
    NO_NETWORK,
    /** The port of the protocol cannot be used; the log has more. */
    FAILED;

    public boolean isProblem() {
        return this != CHECKING && this != ACTIVE;
    }
}
