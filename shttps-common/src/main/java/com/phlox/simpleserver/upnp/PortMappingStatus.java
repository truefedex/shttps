package com.phlox.simpleserver.upnp;

import org.jetbrains.annotations.Nullable;

/** How things stand with the port on the router, for showing it to the user. */
public final class PortMappingStatus {
    public enum State {
        /** Nothing is known yet. */
        CHECKING,
        OPEN,
        /**
         * Open, but the router has no address the internet can reach: it is behind another router or
         * the internet provider shares one address between several customers.
         */
        NO_PUBLIC_ADDRESS,
        /** Open, but the router is not connected to the internet. */
        ROUTER_OFFLINE,
        NO_ROUTER,
        /** The port leads to another device or program already. */
        PORT_TAKEN,
        /** For a reason routers do not reliably tell: not allowed, or taken by a rule of its own. */
        REFUSED
    }

    public final State state;
    /** The port on the router. */
    public final int port;
    /** The address of the router on the internet side, if it has told a public one. */
    public final @Nullable String externalAddress;
    /** A check is under way right now. */
    public final boolean busy;

    public PortMappingStatus(State state, int port, @Nullable String externalAddress, boolean busy) {
        this.state = state;
        this.port = port;
        this.externalAddress = externalAddress;
        this.busy = busy;
    }

    public boolean isProblem() {
        return state != State.CHECKING && state != State.OPEN;
    }
}
