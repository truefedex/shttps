package com.phlox.simpleserver;

/**
 * The limits and buffer sizes a user can change, each with its default and the range it is kept in.
 * All of them are read when the server starts. See {@link SHTTPSConfig#getLimit(ServerLimit)}.
 */
public enum ServerLimit {
    /** Connections served at once; each one holds a thread. */
    MAX_CONNECTIONS("max_connections", 256, 8, 2048, false),
    /**
     * How long an idle connection is kept, 0 for not at all. Less than 10 is not offered: a
     * connection is read with a timeout of at least that, so it would be announced but not kept to.
     */
    KEEP_ALIVE_SECONDS("keep_alive_timeout_s", 30, 10, 600, true),
    /** What one request body may take up in memory. Uploaded files are streamed and not concerned. */
    MEMORY_BODY_MB("max_memory_body_mb", 10, 1, 256, false),
    /** How much of a file is read and written at a time, up or down. */
    TRANSFER_BUFFER_KB("transfer_buffer_kb", 16, 8, 1024, false),
    /**
     * Requests kept in the log the application shows, 0 for no log. On top of that the log is held
     * to a share of the memory there is, see {@link com.phlox.simpleserver.utils.ServerLogsCollector}.
     */
    LOG_ENTRIES("log_entries", 1000, 100, 10_000, true),
    /** Up to what size the text body of a request or a response is kept in that log, 0 for none. */
    LOG_BODY_KB("log_body_kb", 16, 1, 256, true);

    /** Under which name it is stored; must not change. */
    public final String key;
    public final int defaultValue;
    public final int min;
    public final int max;
    /** Whether 0 is accepted as well and switches the thing off. */
    public final boolean zeroAllowed;

    ServerLimit(String key, int defaultValue, int min, int max, boolean zeroAllowed) {
        this.key = key;
        this.defaultValue = defaultValue;
        this.min = min;
        this.max = max;
        this.zeroAllowed = zeroAllowed;
    }

    /** {@code value}, or the nearest one that is allowed. */
    public int clamp(int value) {
        if (zeroAllowed && value <= 0) return 0;
        return Math.max(min, Math.min(max, value));
    }
}
