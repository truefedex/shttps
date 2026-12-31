package com.phlox.simpleserver.handlers.files;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

public class StaticFileTypeTest {
    private static final String UNKNOWN = "application/octet-stream";

    @Test
    public void whatTheFileSaysWins() {
        assertEquals("video/mp2ts", StaticFileRequestHandler.typeOf("video/mp2ts", "segment.ts"));
        assertEquals("text/plain", StaticFileRequestHandler.typeOf("text/plain", "app.log"));
    }

    @Test
    public void theNameHelpsWhereTheFileDoesNotKnow() {
        for (String reported : new String[]{null, UNKNOWN}) {
            assertEquals("text/x-log", StaticFileRequestHandler.typeOf(reported, "app.LOG"));
            assertEquals("text/markdown", StaticFileRequestHandler.typeOf(reported, "read.me.md"));
            assertEquals(UNKNOWN, StaticFileRequestHandler.typeOf(reported, "data.unheard-of"));
            assertEquals(UNKNOWN, StaticFileRequestHandler.typeOf(reported, "README"));
            assertEquals(UNKNOWN, StaticFileRequestHandler.typeOf(reported, null));
        }
    }
}
