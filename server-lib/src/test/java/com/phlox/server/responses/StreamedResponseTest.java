package com.phlox.server.responses;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.server.testutil.RawHttpClient;
import com.phlox.server.testutil.TestServer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.zip.GZIPInputStream;

/** Bodies nobody knows the length of, seen from the other end of a real connection. */
@Timeout(30)
public class StreamedResponseTest {
    private static final byte[] TEXT = text(100_000);

    private static byte[] text(int size) {
        StringBuilder result = new StringBuilder(size + 20);
        for (int i = 0; result.length() < size; i++) {
            result.append("[").append(i).append(",\"value\"],");
        }
        return Arrays.copyOf(result.toString().getBytes(StandardCharsets.US_ASCII), size);
    }

    /** Hands its data out in pieces of uneven size, and optionally fails instead of ending. */
    private static final class Source extends InputStream {
        private final InputStream data;
        private final boolean fails;
        private int reads = 0;
        final AtomicInteger closed = new AtomicInteger();

        Source(byte[] data, boolean fails) {
            this.data = new ByteArrayInputStream(data);
            this.fails = fails;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) == -1 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int read = data.read(buffer, offset, Math.min(length, 1 + (reads++ * 37) % 3000));
            if (read == -1 && fails) {
                throw new IOException("test failure");
            }
            return read;
        }

        @Override
        public void close() {
            closed.incrementAndGet();
        }
    }

    private static Response json(InputStream stream) {
        Response response = new Response(stream);
        response.setContentType("application/json");
        return response;
    }

    private static TestServer serve(Supplier<Response> responses) throws IOException {
        return new TestServer((context, request) -> responses.get()).start();
    }

    private static RawHttpClient.Response get(RawHttpClient client, String... headers) throws IOException {
        StringBuilder head = new StringBuilder("GET / HTTP/1.1\r\nHost: x\r\n");
        for (String header : headers) {
            head.append(header).append("\r\n");
        }
        return client.send(head + "\r\n").readResponse();
    }

    private static byte[] gunzip(byte[] data) throws IOException {
        return new GZIPInputStream(new ByteArrayInputStream(data)).readAllBytes();
    }

    @Test
    public void longBodyIsChunkedAndTheConnectionLivesOn() throws Exception {
        try (TestServer server = serve(() -> json(new Source(TEXT, false)));
             RawHttpClient client = server.connect()) {
            for (int i = 0; i < 3; i++) {
                RawHttpClient.Response plain = get(client);
                assertEquals("chunked", plain.header("Transfer-Encoding"));
                assertNull(plain.header("Content-Length"));
                assertNull(plain.header("Content-Encoding"));
                assertEquals("Accept-Encoding", plain.header("Vary"));
                assertEquals("Keep-Alive", plain.header("Connection"));
                assertArrayEquals(TEXT, plain.body);

                RawHttpClient.Response gzipped = get(client, "Accept-Encoding: gzip");
                assertEquals("chunked", gzipped.header("Transfer-Encoding"));
                assertNull(gzipped.header("Content-Length"));
                assertEquals("gzip", gzipped.header("Content-Encoding"));
                assertTrue(gzipped.body.length < TEXT.length / 3, gzipped.body.length + " bytes");
                assertArrayEquals(TEXT, gunzip(gzipped.body));
            }
        }
    }

    @Test
    public void everySizeArrivesWhole() throws Exception {
        int edge = StreamedResponse.LOOKAHEAD;
        for (int size : new int[]{0, 1, 1023, 1024, edge - 1, edge, edge + 1, 2 * edge, 2 * edge + 1}) {
            byte[] body = text(size);
            Source source = new Source(body, false);
            Source again = new Source(body, false);
            AtomicInteger served = new AtomicInteger();
            try (TestServer server = serve(() -> json(served.getAndIncrement() == 0 ? source : again));
                 RawHttpClient client = server.connect()) {
                RawHttpClient.Response plain = get(client);
                assertArrayEquals(body, plain.body, size + " bytes");
                //one that ended before the head was written has a known length after all
                assertEquals(size < edge ? String.valueOf(size) : null, plain.header("Content-Length"));
                assertEquals(size < edge ? null : "chunked", plain.header("Transfer-Encoding"));

                RawHttpClient.Response gzipped = get(client, "Accept-Encoding: gzip");
                boolean compressed = size >= GzipEncoding.MIN_SIZE;
                assertEquals(compressed ? "gzip" : null, gzipped.header("Content-Encoding"), size + " bytes");
                assertArrayEquals(body, compressed ? gunzip(gzipped.body) : gzipped.body, size + " bytes");
            }
            assertTrue(source.closed.get() > 0 && again.closed.get() > 0, size + " bytes: not closed");
        }
    }

    @Test
    public void http10ClientGetsNoChunks() throws Exception {
        try (TestServer server = serve(() -> json(new Source(TEXT, false)));
             RawHttpClient client = server.connect()) {
            RawHttpClient.Response response = client.send("GET / HTTP/1.0\r\n\r\n").readResponse();
            assertNull(response.header("Transfer-Encoding"));
            assertEquals("close", response.header("Connection"));
            assertArrayEquals(TEXT, response.body);
        }
    }

    @Test
    public void bodyThatBreaksOffDoesNotLookComplete() throws Exception {
        for (String header : new String[]{"X-None: 1", "Accept-Encoding: gzip"}) {
            Source source = new Source(TEXT, true);
            try (TestServer server = serve(() -> json(source));
                 RawHttpClient client = server.connect()) {
                assertThrows(IOException.class, () -> {
                    if (get(client, header) == null) {
                        //gzip had not filled a block yet, so not even the head was on its way
                        throw new IOException("closed without an answer");
                    }
                }, header);
            }
            assertTrue(source.closed.get() > 0, header);
        }
    }

    @Test
    public void bodyThatFailsRightAwayIsAnError() throws Exception {
        try (TestServer server = serve(() -> json(new Source(text(100), true)));
             RawHttpClient client = server.connect()) {
            for (int i = 0; i < 2; i++) {
                RawHttpClient.Response response = get(client);
                assertEquals(500, response.code);
                assertTrue(!response.bodyText().contains("test failure"), response.bodyText());
            }
        }
    }

    @Test
    public void nothingFollowsAHeadThatHasNoBody() throws Exception {
        Source source = new Source(TEXT, false);
        try (TestServer server = new TestServer((context, request) -> {
            if (request.path.equals("/next")) {
                return new TextResponse("next");
            }
            if (request.path.equals("/text")) {
                return new TextResponse(403, "Forbidden", "a body despite HEAD");
            }
            Response response = json(source);
            if (request.path.equals("/304")) {
                response.code = 304;
            }
            return response;
        }).start(); RawHttpClient client = server.connect()) {
            client.send("HEAD /stream HTTP/1.1\r\nHost: x\r\n\r\n");
            RawHttpClient.Response head = client.readResponse(true);
            assertEquals(200, head.code);
            assertNull(head.header("Transfer-Encoding"));
            assertEquals("next", client.get("/next").bodyText());
            assertEquals(1, source.closed.get());

            client.send("HEAD /text HTTP/1.1\r\nHost: x\r\n\r\n");
            assertEquals("19", client.readResponse(true).header("Content-Length"));
            assertEquals("next", client.get("/next").bodyText());

            assertEquals(304, client.get("/304").code);
            assertEquals("next", client.get("/next").bodyText());
        }
    }

    @Test
    public void framingAndEncodingOfTheHandlerAreRespected() throws Exception {
        String[][] headers = {{"Content-Encoding", "br"}, {"Cache-Control", "no-transform"},
                {"Content-Type", "text/event-stream"}, {"Content-Type", "application/zip"}};
        for (String[] header : headers) {
            try (TestServer server = serve(() -> {
                Response response = json(new Source(TEXT, false));
                response.headers.put(header[0], header[1]);
                return response;
            }); RawHttpClient client = server.connect()) {
                RawHttpClient.Response response = get(client, "Accept-Encoding: gzip");
                assertEquals("chunked", response.header("Transfer-Encoding"), header[1]);
                assertEquals(header[1], response.header(header[0]));
                assertArrayEquals(TEXT, response.body, header[1]);
            }
        }

        //a script that has done the chunking itself
        byte[] framed = "5\r\nhello\r\n0\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
        try (TestServer server = serve(() -> {
            Response response = json(new Source(framed, false));
            response.headers.put("Transfer-Encoding", "chunked");
            return response;
        }); RawHttpClient client = server.connect()) {
            assertEquals("hello", get(client).bodyText());
        }
    }
}
