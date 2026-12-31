package com.phlox.simpleserver;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.simpleserver.utils.ServerLogsCollector;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPInputStream;

/** What the application makes itself, compressed. Files are in {@link UserFilesOverHttpTest}. */
@Timeout(30)
public class GzipOverHttpTest {
    private static final String SCRIPT = "/shttps-static-public/common.js";
    private static final String PAGE = "/shttps-static-public/status/index.html";

    private LiveServer server;

    @BeforeEach
    void setUp(@TempDir Path temp) throws Exception {
        server = LiveServer.start(temp, c -> c.setRenderFolders(true));
        for (int i = 0; i < 50; i++) {
            Files.writeString(server.root.resolve("some file " + i + ".txt"), "x");
        }
    }

    @AfterEach
    void tearDown() {
        if (server != null) server.close();
    }

    /** An answer as it came over the wire: this client decodes nothing it was asked to send for. */
    private static final class Answer {
        int code;
        String encoding;
        String etag;
        String vary;
        long length;
        byte[] body;

        byte[] decoded() throws Exception {
            return "gzip".equals(encoding) ?
                    new GZIPInputStream(new ByteArrayInputStream(body)).readAllBytes() : body;
        }

        String text() throws Exception {
            return new String(decoded(), StandardCharsets.UTF_8);
        }
    }

    private Answer request(String method, String path, String... headers) throws Exception {
        HttpURLConnection connection = (HttpURLConnection)
                new URL("http://127.0.0.1:" + server.port + path).openConnection();
        connection.setRequestMethod(method);
        for (int i = 0; i < headers.length; i += 2) {
            connection.setRequestProperty(headers[i], headers[i + 1]);
        }
        try {
            Answer answer = new Answer();
            answer.code = connection.getResponseCode();
            answer.encoding = connection.getHeaderField("Content-Encoding");
            answer.etag = connection.getHeaderField("ETag");
            answer.vary = connection.getHeaderField("Vary");
            answer.length = connection.getContentLengthLong();
            try (InputStream in = connection.getInputStream()) {
                answer.body = in.readAllBytes();
            }
            return answer;
        } finally {
            connection.disconnect();
        }
    }

    private Answer gzipped(String method, String path, String... headers) throws Exception {
        String[] all = new String[headers.length + 2];
        System.arraycopy(headers, 0, all, 2, headers.length);
        all[0] = "Accept-Encoding";
        all[1] = "gzip";
        return request(method, path, all);
    }

    @Test
    public void bundledAssetsComeCompressedAndIntact() throws Exception {
        for (String path : new String[]{SCRIPT, PAGE}) {
            Answer plain = request("GET", path);
            assertNull(plain.encoding, path);
            assertEquals("Accept-Encoding", plain.vary, path);

            for (int i = 0; i < 2; i++) {//the second one out of the cache
                Answer small = gzipped("GET", path);
                assertEquals("gzip", small.encoding, path);
                assertEquals("Accept-Encoding", small.vary, path);
                assertEquals(small.body.length, small.length, path);
                assertTrue(small.body.length < plain.body.length, path);
                assertArrayEquals(plain.body, small.decoded(), path);
            }
        }
    }

    @Test
    public void eachVariantOfAnAssetHasItsOwnValidator() throws Exception {
        Answer plain = request("GET", SCRIPT);
        Answer small = gzipped("GET", SCRIPT);
        assertNotEquals(plain.etag, small.etag);

        Answer unchanged = gzipped("GET", SCRIPT, "If-None-Match", small.etag);
        assertEquals(304, unchanged.code);
        assertEquals(small.etag, unchanged.etag);
        assertEquals("Accept-Encoding", unchanged.vary);
        assertEquals(304, request("GET", SCRIPT, "If-None-Match", plain.etag).code);

        //whoever holds the one variant has nothing to say about the other
        assertEquals(200, request("GET", SCRIPT, "If-None-Match", small.etag).code);
        assertEquals(200, gzipped("GET", SCRIPT, "If-None-Match", plain.etag).code);
    }

    @Test
    public void headDescribesWhatGetSends() throws Exception {
        for (String path : new String[]{SCRIPT, PAGE, "/"}) {
            Answer get = gzipped("GET", path);
            Answer head = gzipped("HEAD", path);
            assertEquals("gzip", get.encoding, path);
            assertEquals("gzip", head.encoding, path);
            assertEquals(get.length, head.length, path);
            assertEquals(request("GET", path).length, request("HEAD", path).length, path);
        }
    }

    @Test
    public void listingsAreCompressed() throws Exception {
        for (String path : new String[]{"/", "/api/file/list?path=/"}) {
            Answer answer = gzipped("GET", path);
            assertEquals("gzip", answer.encoding, path);
            assertTrue(answer.text().contains("some file 49.txt"), path);
        }
    }

    @Test
    public void theRequestLogKeepsTheReadableBody() throws Exception {
        gzipped("GET", "/api/file/list?path=/");
        ServerLogsCollector.LogEntry listing = SHTTPSApp.getInstance().logsCollector.logs.getFirst();
        assertTrue(listing.responseBodyText.contains("some file 49.txt"), listing.responseBodyText);

        gzipped("GET", SCRIPT);
        ServerLogsCollector.LogEntry asset = SHTTPSApp.getInstance().logsCollector.logs.getFirst();
        assertNull(asset.responseBodyText);
        assertTrue(asset.responseBodyNote.startsWith("skipped: compressed"), asset.responseBodyNote);
    }
}
