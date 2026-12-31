package com.phlox.simpleserver.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.server.request.DefaultRequestBodyConsumer;
import com.phlox.server.request.Request;
import com.phlox.server.request.RequestContext;
import com.phlox.server.responses.Response;
import com.phlox.server.responses.TextResponse;
import com.phlox.server.utils.SizeLimitedByteArrayOutputStream;

import org.junit.jupiter.api.Test;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class ServerLogsCollectorTest {
    private static final int MAX_BODY = 16 * 1024;

    private static Request requestWithBody(String contentType, byte[] bodyBytes) {
        Request request = new Request();
        request.method = Request.METHOD_POST;
        request.path = "/api/test";
        request.contentType = contentType;
        DefaultRequestBodyConsumer.RequestBodyImpl body = new DefaultRequestBodyConsumer.RequestBodyImpl(
                new SizeLimitedByteArrayOutputStream(Integer.MAX_VALUE));
        body.baos.write(bodyBytes, 0, bodyBytes.length);
        request.body = body;
        return request;
    }

    @Test
    public void keepsSmallTextualBody() {
        Request request = requestWithBody("application/json", "{\"key\":\"value\"}".getBytes(StandardCharsets.UTF_8));
        assertEquals("{\"key\":\"value\"}", ServerLogsCollector.takeRequestBodySnapshot(request, MAX_BODY));
    }

    @Test
    public void respectsRequestCharset() {
        Request request = requestWithBody("text/plain", "café".getBytes(StandardCharsets.ISO_8859_1));
        request.charset = "ISO-8859-1";
        assertEquals("café", ServerLogsCollector.takeRequestBodySnapshot(request, MAX_BODY));
    }

    @Test
    public void skipsNonTextualBody() {
        Request request = requestWithBody("application/octet-stream", new byte[]{0, 1, 2, 3});
        assertNull(ServerLogsCollector.takeRequestBodySnapshot(request, MAX_BODY));
    }

    @Test
    public void skipsUnknownContentType() {
        Request request = requestWithBody(null, "text".getBytes(StandardCharsets.UTF_8));
        assertNull(ServerLogsCollector.takeRequestBodySnapshot(request, MAX_BODY));
    }

    @Test
    public void skipsTooLargeBody() {
        byte[] big = new byte[MAX_BODY + 1];
        Arrays.fill(big, (byte) 'a');
        Request request = requestWithBody("text/plain", big);
        assertNull(ServerLogsCollector.takeRequestBodySnapshot(request, MAX_BODY));
    }

    @Test
    public void skipsAbsentBody() {
        Request request = new Request();
        request.contentType = "text/plain";
        assertNull(ServerLogsCollector.takeRequestBodySnapshot(request, MAX_BODY));
    }

    @Test
    public void recognizesTextualContentTypes() {
        assertTrue(ServerLogsCollector.isTextualContentType("text/html"));
        assertTrue(ServerLogsCollector.isTextualContentType("application/json"));
        assertTrue(ServerLogsCollector.isTextualContentType("application/xml"));
        assertTrue(ServerLogsCollector.isTextualContentType("application/x-www-form-urlencoded"));
        assertTrue(ServerLogsCollector.isTextualContentType("application/soap+xml"));
        assertTrue(ServerLogsCollector.isTextualContentType("application/problem+json"));
        assertTrue(ServerLogsCollector.isTextualContentType("TEXT/PLAIN"));
        assertFalse(ServerLogsCollector.isTextualContentType("application/octet-stream"));
        assertFalse(ServerLogsCollector.isTextualContentType("image/png"));
        assertFalse(ServerLogsCollector.isTextualContentType("multipart/form-data"));
        assertFalse(ServerLogsCollector.isTextualContentType(null));
    }

    @Test
    public void logEntrySnapshotsRequestAndResponse() {
        ServerLogsCollector collector = new ServerLogsCollector(10);
        Request request = requestWithBody("text/plain", "hello".getBytes(StandardCharsets.UTF_8));
        request.rawPathAndQuery = "/api/test?x=1";
        request.hostAddress = "192.168.0.2";
        request.connectionId = 42;
        request.headers.put("user-agent", "junit");

        collector.onRequestResolved(new RequestContext(null), request, new Response(200, "OK"));

        ServerLogsCollector.LogEntry entry = collector.logs.peekFirst();
        assertNotNull(entry);
        assertEquals("POST", entry.method);
        assertEquals("/api/test", entry.path);
        assertEquals("/api/test?x=1", entry.rawPathAndQuery);
        assertEquals("192.168.0.2", entry.hostAddress);
        assertEquals(42, entry.connectionId);
        assertEquals("junit", entry.requestHeaders.get("user-agent"));
        assertEquals("hello", entry.requestBodyText);
        assertNull(entry.requestBodyNote);
        assertEquals(200, entry.responseCode);
        assertEquals("OK", entry.responsePhrase);
    }

    @Test
    public void notesBinaryBody() {
        Request request = requestWithBody("image/png", new byte[]{0, 1, 2, 3});
        assertEquals("skipped: binary or non-text content (image/png, 4 bytes)",
                ServerLogsCollector.describeSkippedRequestBody(request, MAX_BODY));
    }

    @Test
    public void notesTooLargeBody() {
        byte[] big = new byte[MAX_BODY + 1];
        Arrays.fill(big, (byte) 'a');
        Request request = requestWithBody("text/plain", big);
        assertEquals("skipped: too large (text/plain, " + big.length + " bytes)",
                ServerLogsCollector.describeSkippedRequestBody(request, MAX_BODY));
    }

    @Test
    public void notesUncapturedBodyByContentLength() {
        Request request = new Request();
        request.method = Request.METHOD_PUT;
        request.contentType = "application/octet-stream";
        request.contentLength = 1048576;
        assertEquals("skipped: not captured (application/octet-stream, 1048576 bytes)",
                ServerLogsCollector.describeSkippedRequestBody(request, MAX_BODY));
    }

    @Test
    public void noNoteWithoutBody() {
        Request request = new Request();
        request.method = Request.METHOD_GET;
        assertNull(ServerLogsCollector.describeSkippedRequestBody(request, MAX_BODY));

        Request emptyPost = new Request();
        emptyPost.method = Request.METHOD_POST;
        emptyPost.contentLength = 0;
        assertNull(ServerLogsCollector.describeSkippedRequestBody(emptyPost, MAX_BODY));
    }

    @Test
    public void capturesInMemoryTextualResponseBody() {
        Response response = new TextResponse("{\"ok\":true}", "application/json");
        assertEquals("{\"ok\":true}", ServerLogsCollector.takeResponseBodySnapshot(response, MAX_BODY));
    }

    @Test
    public void responseBodyCaptureLeavesStreamIntactForClient() throws IOException {
        Response response = new TextResponse("<html>hello</html>", "text/html");
        assertEquals("<html>hello</html>", ServerLogsCollector.takeResponseBodySnapshot(response, MAX_BODY));
        byte[] sentToClient = response.getStream().readAllBytes();
        assertEquals("<html>hello</html>", new String(sentToClient, StandardCharsets.UTF_8));
    }

    @Test
    public void respectsResponseContentTypeParameters() {
        //WebDAV-style content type with charset parameter
        Response response = new TextResponse("café".getBytes(StandardCharsets.ISO_8859_1),
                "application/xml; charset=ISO-8859-1");
        assertEquals("café", ServerLogsCollector.takeResponseBodySnapshot(response, MAX_BODY));
    }

    @Test
    public void notesStreamedResponseBody() {
        Response response = new Response("application/json", 100,
                new BufferedInputStream(new ByteArrayInputStream(new byte[100])));
        assertNull(ServerLogsCollector.takeResponseBodySnapshot(response, MAX_BODY));
        assertEquals("skipped: streamed (application/json, 100 bytes)",
                ServerLogsCollector.describeSkippedResponseBody(response, MAX_BODY));
    }

    @Test
    public void notesBinaryResponseBody() {
        Response response = new Response("image/png", 4, new ByteArrayInputStream(new byte[]{0, 1, 2, 3}));
        assertNull(ServerLogsCollector.takeResponseBodySnapshot(response, MAX_BODY));
        assertEquals("skipped: binary or non-text content (image/png, 4 bytes)",
                ServerLogsCollector.describeSkippedResponseBody(response, MAX_BODY));
    }

    @Test
    public void notesTooLargeResponseBody() {
        byte[] big = new byte[MAX_BODY + 1];
        Arrays.fill(big, (byte) 'a');
        Response response = new TextResponse(big, "text/plain");
        assertNull(ServerLogsCollector.takeResponseBodySnapshot(response, MAX_BODY));
        assertEquals("skipped: too large (text/plain, " + big.length + " bytes)",
                ServerLogsCollector.describeSkippedResponseBody(response, MAX_BODY));
    }

    @Test
    public void noResponseNoteWithoutBody() {
        Response response = new Response(204, "No Content");
        assertNull(ServerLogsCollector.takeResponseBodySnapshot(response, MAX_BODY));
        assertNull(ServerLogsCollector.describeSkippedResponseBody(response, MAX_BODY));
    }

    @Test
    public void logEntryCarriesResponseBody() {
        ServerLogsCollector collector = new ServerLogsCollector(10);
        Request request = new Request();
        request.method = Request.METHOD_GET;
        request.path = "/api/db/query";

        collector.onRequestResolved(new RequestContext(null),
                request, new TextResponse(420, "Method Failure", "no such table: users"));

        ServerLogsCollector.LogEntry entry = collector.logs.peekFirst();
        assertNotNull(entry);
        assertEquals("no such table: users", entry.responseBodyText);
        assertNull(entry.responseBodyNote);
    }

    @Test
    public void logEntryCarriesBodyNoteInsteadOfText() {
        ServerLogsCollector collector = new ServerLogsCollector(10);
        Request request = requestWithBody("application/octet-stream", new byte[]{1, 2, 3});

        collector.onRequestResolved(new RequestContext(null), request, new Response(200, "OK"));

        ServerLogsCollector.LogEntry entry = collector.logs.peekFirst();
        assertNotNull(entry);
        assertNull(entry.requestBodyText);
        assertEquals("skipped: binary or non-text content (application/octet-stream, 3 bytes)",
                entry.requestBodyNote);
    }

    @Test
    public void logEntryUsesOriginalPathWhenRouterRewroteIt() {
        ServerLogsCollector collector = new ServerLogsCollector(10);
        Request request = new Request();
        request.method = Request.METHOD_GET;
        request.path = "/rewritten";
        RequestContext context = new RequestContext(null);
        context.data.put(com.phlox.server.handlers.router.Router.ORIGINAL_PATH, "/original");

        collector.onRequestResolved(context, request, new Response(200, "OK"));

        ServerLogsCollector.LogEntry entry = collector.logs.peekFirst();
        assertNotNull(entry);
        assertEquals("/original", entry.path);
    }

    private static void log(ServerLogsCollector collector, String path, String body) {
        Request request = requestWithBody("text/plain", body.getBytes(StandardCharsets.UTF_8));
        request.path = path;
        collector.onRequestResolved(new RequestContext(null), request, new Response(200, "OK"));
    }

    private static String paths(ServerLogsCollector collector) {
        StringBuilder result = new StringBuilder();
        for (ServerLogsCollector.LogEntry entry : collector.snapshot()) {
            result.append(entry.path).append(' ');
        }
        return result.toString().trim();
    }

    @Test
    public void keepsTheNewestEntriesAndFollowsAChangeOfTheLimit() {
        ServerLogsCollector collector = new ServerLogsCollector(3);
        for (int i = 1; i <= 5; i++) log(collector, "/" + i, "x");
        assertEquals("/5 /4 /3", paths(collector));

        collector.setLimits(2, MAX_BODY);
        assertEquals("/5 /4", paths(collector));
        collector.setLimits(4, MAX_BODY);
        for (int i = 6; i <= 9; i++) log(collector, "/" + i, "x");
        assertEquals("/9 /8 /7 /6", paths(collector));

        collector.clear();
        for (int i = 1; i <= 3; i++) log(collector, "/" + i, "x");
        assertEquals("/3 /2 /1", paths(collector));
    }

    @Test
    public void zeroEntriesSwitchTheLogOff() {
        ServerLogsCollector collector = new ServerLogsCollector(3);
        log(collector, "/1", "x");
        collector.listener = (entry, replaced) -> assertEquals("/3", entry.path);
        collector.setLimits(0, MAX_BODY);
        assertTrue(collector.logs.isEmpty());
        log(collector, "/2", "x");
        assertTrue(collector.logs.isEmpty());
        collector.setLimits(3, MAX_BODY);
        log(collector, "/3", "x");
        assertEquals("/3", paths(collector));
    }

    @Test
    public void bodySizeFollowsTheSetting() {
        ServerLogsCollector collector = new ServerLogsCollector(10);
        collector.setLimits(10, 4);
        log(collector, "/fits", "1234");
        assertEquals("1234", collector.logs.getFirst().requestBodyText);
        log(collector, "/large", "12345");
        assertEquals("skipped: too large (text/plain, 5 bytes)", collector.logs.getFirst().requestBodyNote);
        collector.setLimits(10, 0);
        log(collector, "/off", "1");
        assertNull(collector.logs.getFirst().requestBodyText);
        assertEquals("skipped: bodies are not logged (text/plain, 1 bytes)", collector.logs.getFirst().requestBodyNote);
    }

    @Test
    public void memoryBoundsTheLogBelowTheNumberOfEntries() {
        String body = "x".repeat(10_000);
        ServerLogsCollector ascii = new ServerLogsCollector(1000, 1_000_000, 100_000);
        for (int i = 0; i < 50; i++) log(ascii, "/" + i, body);
        assertEquals(9, ascii.logs.size());
        assertEquals("/49", ascii.logs.getFirst().path);

        //a single character beyond ASCII has the whole text take twice as much
        ServerLogsCollector wide = new ServerLogsCollector(1000, 1_000_000, 100_000);
        for (int i = 0; i < 50; i++) log(wide, "/" + i, body + "\u0416");
        assertEquals(4, wide.logs.size());

        //small ones are let in again once the large ones have gone
        for (int i = 0; i < 300; i++) log(ascii, "/small" + i, "x");
        assertTrue(ascii.logs.size() > 100 && ascii.logs.size() < 200, "" + ascii.logs.size());
        assertEquals("x", ascii.logs.getLast().requestBodyText);

        //one that is larger than all there is replaces the others, but is not lost itself
        log(ascii, "/huge", "x".repeat(200_000));
        assertEquals("/huge", paths(ascii));
        log(ascii, "/next", "x");
        assertEquals("/next", paths(ascii));
    }

    @Test
    public void logsWhatTheClientGotInsteadOfWhatTheHandlerReturned() {
        ServerLogsCollector collector = new ServerLogsCollector(3);
        List<String> told = new ArrayList<>();
        collector.listener = (entry, replaced) ->
                told.add(entry.responseCode + (replaced != null ? " for " + replaced.responseCode : ""));
        Request request = requestWithBody("text/plain", "x".getBytes(StandardCharsets.UTF_8));

        RequestContext thrown = new RequestContext(null);
        thrown.data.put(com.phlox.server.handlers.router.Router.ORIGINAL_PATH, "/original");
        collector.onResponseReady(thrown, request, new Response(500, "Internal Server Error"));
        assertEquals("/original", paths(collector));

        RequestContext fine = new RequestContext(null);
        collector.onRequestResolved(fine, request, new Response(200, "OK"));
        collector.onResponseReady(fine, request, new Response(200, "OK"));
        assertEquals(2, collector.logs.size());

        RequestContext failedLater = new RequestContext(null);
        collector.onRequestResolved(failedLater, request, new Response(200, "OK"));
        collector.onResponseReady(failedLater, request, new Response(500, "Internal Server Error"));
        assertEquals(3, collector.logs.size());
        assertEquals(500, collector.logs.getFirst().responseCode);
        assertEquals(Arrays.asList("500", "200", "200", "500 for 200"), told);

        //the one replaced is off the count as well: three still fit
        for (int i = 0; i < 3; i++) log(collector, "/" + i, "x");
        assertEquals("/2 /1 /0", paths(collector));

        collector.setLimits(0, MAX_BODY);
        collector.onResponseReady(new RequestContext(null), request, new Response(500, "Internal Server Error"));
        assertTrue(collector.logs.isEmpty());
    }

    @Test
    public void longBodiesAreShortenedForDisplay() {
        assertNull(ServerLogsCollector.shortenForDisplay(null));
        String fits = "x".repeat(16 * 1024);
        assertEquals(fits, ServerLogsCollector.shortenForDisplay(fits));
        assertEquals(fits + "\n[5 more characters, export the log to see them]",
                ServerLogsCollector.shortenForDisplay(fits + "12345"));
        //not through the middle of a surrogate pair
        String pair = "x".repeat(16 * 1024 - 1) + "\ud83d\ude00";
        assertEquals("x".repeat(16 * 1024 - 1) + "\n[2 more characters, export the log to see them]",
                ServerLogsCollector.shortenForDisplay(pair));
    }

    @Test
    public void countsRightWithManyThreads() throws Exception {
        ServerLogsCollector collector = new ServerLogsCollector(100);
        Thread[] threads = new Thread[8];
        for (int t = 0; t < threads.length; t++) {
            threads[t] = new Thread(() -> {
                for (int i = 0; i < 2000; i++) {
                    log(collector, "/" + i, "x");
                    if (i % 500 == 250) collector.clear();
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        for (int i = 0; i < 150; i++) log(collector, "/last" + i, "x");
        assertEquals(100, collector.logs.size());
        assertEquals("/last149", collector.logs.getFirst().path);
        assertEquals("/last50", collector.logs.getLast().path);
    }
}
