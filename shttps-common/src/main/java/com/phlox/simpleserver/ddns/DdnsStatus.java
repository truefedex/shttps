package com.phlox.simpleserver.ddns;

import org.jetbrains.annotations.Nullable;

/** How things stand with the DNS record, for showing it to the user. */
public final class DdnsStatus {
    /** The address the name was last pointed at, or null if that has not worked yet. */
    public final @Nullable String address;
    /** When the provider last confirmed it, in milliseconds since the epoch; 0 for never. */
    public final long updatedAt;
    /** What went wrong the last time, or null. */
    public final @Nullable DdnsError error;
    /** A check is under way right now. */
    public final boolean busy;

    DdnsStatus(@Nullable String address, long updatedAt, @Nullable DdnsError error, boolean busy) {
        this.address = address;
        this.updatedAt = updatedAt;
        this.error = error;
        this.busy = busy;
    }
}
