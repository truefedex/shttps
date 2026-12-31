package com.phlox.simpleserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.server.handlers.router.Router;
import com.phlox.server.handlers.router.middleware.Middleware;
import com.phlox.server.responses.Response;
import com.phlox.server.responses.TextResponse;
import com.phlox.simpleserver.utils.ServerLogsCollector;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/** A request that ends in an error of the server's own making is in the log like any other, once. */
@Timeout(60)
public class FailedRequestsInTheLogTest {

    /** Sends the request and checks that the log says of it what the client was told. */
    private static ServerLogsCollector.LogEntry check(LiveServer server, int code, String request, String body) throws Exception {
        ServerLogsCollector collector = SHTTPSApp.getInstance().logsCollector;
        collector.clear();
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String status = server.exchange(request + " HTTP/1.1\r\nHost: x\r\nContent-Type: application/json\r\n" +
                "Content-Length: " + bytes.length + "\r\n\r\n", bytes);
        assertTrue(status.startsWith("HTTP/1.1 " + code), request + ": " + status);
        assertEquals(1, collector.logs.size(), request);
        ServerLogsCollector.LogEntry entry = collector.logs.getFirst();
        assertEquals(code, entry.responseCode, request);
        assertEquals(request, entry.method + " " + entry.path);
        return entry;
    }

    @Test
    public void everyWayToFailIsLoggedOnce(@TempDir Path temp) throws Exception {
        try (LiveServer server = LiveServer.start(temp, config -> { })) {
            SHTTPSApp app = SHTTPSApp.getInstance();
            app.stopServer();
            app.callback = new SHTTPSApp.Callback() {
                @Override public void onRouterPrepared(Router router, List<Middleware> middlewares) {
                    router.addRoute("/refused", Set.of("GET"), (context, request) -> {
                        throw new SecurityException("not for you");
                    });
                    router.addRoute("/refused-at-length", Set.of("GET"), (context, request) -> {
                        throw new SecurityException("no ".repeat(1000));
                    });
                    router.addRoute("/no-body", Set.of("GET"), (context, request) ->
                            new Response(200, "OK", new InputStream() {
                                @Override public int read() throws IOException {
                                    throw new IOException("the source is gone");
                                }
                            }));
                    router.addRoute("/bad-head", Set.of("GET"), (context, request) -> {
                        Response response = new TextResponse("fine");
                        response.headers.put("X-Broken", "a\r\nb");
                        return response;
                    });
                }
            };
            app.startServer();

            //not the JSON the handler expects
            ServerLogsCollector.LogEntry thrown = check(server, 500, "DELETE /api/file/delete", "{\"a\":1}");
            assertEquals("{\"a\":1}", thrown.requestBodyText);
            assertEquals("Internal Server Error", thrown.responseBodyText);
            assertEquals("not for you", check(server, 403, "GET /refused", "").responseBodyText);
            //compressed by the time the log is told: a note, not gzip taken for text
            app.logsCollector.clear();
            String head = server.exchangeHead("GET /refused-at-length HTTP/1.1\r\nHost: x\r\n" +
                    "Accept-Encoding: gzip\r\n\r\n", new byte[0]);
            assertEquals("gzip", LiveServer.header(head, "Content-Encoding"));
            ServerLogsCollector.LogEntry compressed = app.logsCollector.logs.getFirst();
            assertEquals(403, compressed.responseCode);
            assertNull(compressed.responseBodyText);
            assertTrue(compressed.responseBodyNote.contains("compressed"), compressed.responseBodyNote);
            check(server, 500, "GET /no-body", "");
            check(server, 500, "GET /bad-head", "");
            check(server, 404, "GET /nowhere", "");
            check(server, 200, "GET /", "");
        }
    }
}
