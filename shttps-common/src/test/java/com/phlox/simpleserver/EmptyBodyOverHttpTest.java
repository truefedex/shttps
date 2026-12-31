package com.phlox.simpleserver;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Requests that say what to do in their body, sent without one: the client's mistake, not a 500. */
@Timeout(30)
public class EmptyBodyOverHttpTest {
    private LiveServer server;

    @BeforeEach
    void setUp(@TempDir Path temp) throws Exception {
        server = LiveServer.start(temp, c -> { });
        Files.writeString(server.root.resolve("a.txt"), "keep");
    }

    @AfterEach
    void tearDown() {
        if (server != null) server.close();
    }

    @Test
    public void delete() throws Exception {
        assertBadRequest("DELETE /api/file/delete", "application/json");
    }

    @Test
    public void move() throws Exception {
        assertBadRequest("POST /api/file/move", "application/json");
    }

    @Test
    public void propPatch() throws Exception {
        assertBadRequest("PROPPATCH /a.txt", "application/xml");
    }

    private void assertBadRequest(String requestLine, String type) throws Exception {
        String head = requestLine + " HTTP/1.1\r\nHost: x\r\nConnection: close\r\nContent-Type: " + type + "\r\n";
        String[][] waysToSendNothing = {
                {"no length", "\r\n", ""},
                {"zero length", "Content-Length: 0\r\n\r\n", ""},
                {"no chunks", "Transfer-Encoding: chunked\r\n\r\n", "0\r\n\r\n"}};
        for (String[] way : waysToSendNothing) {
            String status = server.exchange(head + way[1], way[2].getBytes(StandardCharsets.US_ASCII));
            assertTrue(status.contains(" 400 "), way[0] + ": " + status);
        }
        assertTrue(server.onlyFiles("a.txt"));
    }
}
