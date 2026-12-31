package com.phlox.server.responses;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.server.request.Request;
import com.phlox.server.testutil.RawHttpClient;
import com.phlox.server.testutil.TestServer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.zip.GZIPInputStream;

@Timeout(30)
public class GzipEncodingTest {
    private static final String JSON = "application/json; charset=utf-8";
    private static final byte[] TEXT = "{\"name\":\"value\"},".repeat(500).getBytes(StandardCharsets.UTF_8);

    private static Request accepting(String... acceptEncoding) {
        Request request = new Request();
        request.method = Request.METHOD_GET;
        for (String value : acceptEncoding) {
            request.headers.add(Request.HEADER_ACCEPT_ENCODING, value);
        }
        return request;
    }

    private static byte[] gunzip(byte[] data) throws IOException {
        return new GZIPInputStream(new ByteArrayInputStream(data)).readAllBytes();
    }

    private static void assertUntouched(Response response, byte[] body) throws IOException {
        assertSame(response, GzipEncoding.apply(response, accepting("gzip")));
        assertArrayEquals(body, response.getStream().readAllBytes());
    }

    @Test
    public void compressesTextInMemory() throws IOException {
        Response original = new TextResponse(TEXT, JSON, 207, "Multi-Status");
        original.headers.add("X-Custom", "kept");

        Response encoded = GzipEncoding.apply(original, accepting("gzip, deflate, br"));

        byte[] sent = encoded.getStream().readAllBytes();
        assertArrayEquals(TEXT, gunzip(sent));
        assertTrue(sent.length < TEXT.length / 3, sent.length + " bytes");
        assertEquals(sent.length, encoded.getContentLength());
        assertEquals(List.of(String.valueOf(sent.length)), encoded.headers.getAll("Content-Length"));
        assertEquals("gzip", encoded.headers.get("Content-Encoding"));
        assertEquals("Accept-Encoding", encoded.headers.get("Vary"));
        assertEquals("kept", encoded.headers.get("X-Custom"));
        assertEquals(JSON, encoded.getContentType());
        assertEquals(207, encoded.code);
        assertEquals("Multi-Status", encoded.phrase);
    }

    @Test
    public void clientWithoutGzipGetsThePlainBodyMarkedAsVarying() throws IOException {
        Response response = new TextResponse(TEXT, JSON);
        assertSame(response, GzipEncoding.apply(response, accepting()));
        assertArrayEquals(TEXT, response.getStream().readAllBytes());
        assertNull(response.headers.get("Content-Encoding"));
        assertEquals("Accept-Encoding", response.headers.get("Vary"));
    }

    @Test
    public void readsAcceptEncoding() {
        for (String yes : new String[]{"gzip", "GZIP", "x-gzip", "deflate, gzip;q=0.5", "*", "br;q=1.0, *;q=0.1",
                "gzip; Q=1", "identity;q=0.5, gzip", "gzip, identity", ",gzip,,"}) {
            assertTrue(GzipEncoding.isAcceptedBy(accepting(yes)), yes);
        }
        for (String no : new String[]{"", "identity", "deflate, br", "gzip;q=0", "gzip;q=0, *", "*;q=0",
                "gzip;q=nonsense", "gzip;q=NaN", "gzip;q=5", "identity, gzip;q=0.5", ";", ";;q=1,,"}) {
            assertFalse(GzipEncoding.isAcceptedBy(accepting(no)), no);
        }
        assertFalse(GzipEncoding.isAcceptedBy(accepting()));
        assertTrue(GzipEncoding.isAcceptedBy(accepting("br", "gzip")), "split over two headers");
    }

    @Test
    public void knowsWhatIsWorthCompressing() {
        for (String yes : new String[]{"text/html; charset=utf-8", "TEXT/CSS", "application/json",
                "application/xml; charset=\"utf-8\"", "image/svg+xml", "application/manifest+json"}) {
            assertTrue(GzipEncoding.isCompressible(yes), yes);
        }
        for (String no : new String[]{null, "", "image/jpeg", "video/mp4", "application/zip",
                "application/octet-stream"}) {
            assertFalse(GzipEncoding.isCompressible(no), no);
        }
    }

    @Test
    public void leavesAloneWhatMustNotBeCompressed() throws IOException {
        byte[] small = Arrays.copyOf(TEXT, GzipEncoding.MIN_SIZE - 1);
        assertUntouched(new TextResponse(small, JSON), small);
        assertUntouched(new TextResponse(TEXT, "image/jpeg"), TEXT);
        //a stream that is not in memory: its length would no longer be known
        assertUntouched(new Response(JSON, TEXT.length,
                new BufferedInputStream(new ByteArrayInputStream(TEXT))), TEXT);
        assertUntouched(new TextResponse(TEXT, JSON, 206, "Partial Content"), TEXT);

        String[][] headers = {{"Content-Encoding", "br"}, {"Accept-Ranges", "bytes"},
                {"Content-Range", "bytes 0-1/2"}, {"Cache-Control", "no-store, No-Transform"}};
        for (String[] header : headers) {
            Response response = new TextResponse(TEXT, JSON);
            response.headers.add(header[0], header[1]);
            assertUntouched(response, TEXT);
            assertEquals(header[1], response.headers.get(header[0]));
        }

        Response empty = new Response(404, "Not Found");
        assertSame(empty, GzipEncoding.apply(empty, accepting("gzip")));
    }

    @Test
    public void bodyThatDoesNotShrinkIsSentAsItWas() throws IOException {
        byte[] noise = new byte[4096];
        new Random(1).nextBytes(noise);
        Response response = new TextResponse(noise, "text/plain");
        assertUntouched(response, noise);
        assertNull(response.headers.get("Content-Encoding"));
        assertEquals(noise.length, response.getContentLength());
    }

    @Test
    public void keepsOtherVaryValuesAndDoesNotRepeatItself() {
        Response cors = new TextResponse(TEXT, JSON);
        cors.headers.add("Vary", "Origin");
        GzipEncoding.apply(cors, accepting("gzip"));
        assertEquals(List.of("Origin", "Accept-Encoding"), cors.headers.getAll("Vary"));

        for (String enough : new String[]{"*", "Origin, accept-encoding"}) {
            Response response = new TextResponse(TEXT, JSON);
            response.headers.add("Vary", enough);
            GzipEncoding.apply(response, accepting("gzip"));
            assertEquals(List.of(enough), response.headers.getAll("Vary"));
        }
    }

    @Test
    public void strongValidatorBecomesWeak() {
        Response strong = new TextResponse(TEXT, JSON);
        strong.headers.add("ETag", "\"abc\"");
        assertEquals("W/\"abc\"", GzipEncoding.apply(strong, accepting("gzip")).headers.get("ETag"));

        Response weak = new TextResponse(TEXT, JSON);
        weak.headers.add("ETag", "W/\"abc\"");
        assertEquals("W/\"abc\"", GzipEncoding.apply(weak, accepting("gzip")).headers.get("ETag"));
    }

    @Test
    public void connectionStaysUsableAfterACompressedResponse() throws Exception {
        try (TestServer server = new TestServer((context, request) -> new TextResponse(TEXT, JSON)).start();
             RawHttpClient client = server.connect()) {
            for (int i = 0; i < 2; i++) {
                client.send("GET / HTTP/1.1\r\nHost: x\r\nAccept-Encoding: gzip\r\n\r\n");
                RawHttpClient.Response response = client.readResponse();
                assertEquals("gzip", response.header("Content-Encoding"));
                assertEquals("Keep-Alive", response.header("Connection"));
                assertArrayEquals(TEXT, gunzip(response.body));
            }
            RawHttpClient.Response plain = client.get("/");
            assertNull(plain.header("Content-Encoding"));
            assertArrayEquals(TEXT, plain.body);
        }
    }

    private static Response file() {
        Response file = new Response("text/plain", 5000, new java.io.BufferedInputStream(
                new ByteArrayInputStream(new byte[5000])));
        file.headers.add("Accept-Ranges", "bytes");
        file.headers.add("ETag", "\"abc\"");
        file.gzipWhileSending = true;
        return file;
    }

    @Test
    public void fileIsWrappedOnlyWhereItsHandlerAndTheRulesAllowIt() {
        Response gzipped = GzipEncoding.apply(file(), accepting("gzip"));
        assertEquals("gzip", gzipped.headers.get("Content-Encoding"));
        assertEquals("W/\"abc\"", gzipped.headers.get("ETag"));
        assertNull(gzipped.headers.get("Content-Length"));
        assertNull(gzipped.headers.get("Accept-Ranges"));

        Response unwilling = file();
        unwilling.gzipWhileSending = false;
        Response forbidden = file();
        forbidden.headers.add("Cache-Control", "no-transform");
        Response encoded = file();
        encoded.headers.add("Content-Encoding", "br");
        Response retyped = file();
        retyped.setContentType("application/zip");
        for (Response response : new Response[]{unwilling, forbidden, encoded, retyped}) {
            assertSame(response, GzipEncoding.apply(response, accepting("gzip")));
            assertEquals("5000", response.headers.get("Content-Length"));
            assertEquals("bytes", response.headers.get("Accept-Ranges"));
            assertEquals("\"abc\"", response.headers.get("ETag"));
        }
    }
}
