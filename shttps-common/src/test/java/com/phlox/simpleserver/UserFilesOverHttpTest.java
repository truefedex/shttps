package com.phlox.simpleserver;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.server.utils.HTTPUtils;
import com.phlox.simpleserver.handlers.files.StaticFileRequestHandler;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.zip.GZIPInputStream;

/**
 * Files of the user: when they are compressed, and that whoever resumes a download or asks whether
 * a file has changed is never given bytes that do not belong together.
 */
@Timeout(60)
public class UserFilesOverHttpTest {
    private static final String TEXT = "/big.txt";
    private static final String BINARY = "/noise.bin";

    private LiveServer server;
    private byte[] text;
    private byte[] noise;

    @BeforeEach
    void setUp(@TempDir Path temp) throws Exception {
        server = LiveServer.start(temp, c -> { });
        StringBuilder lines = new StringBuilder();
        for (int i = 0; i < 20_000; i++) {
            lines.append("line ").append(i).append('\n');
        }
        text = lines.toString().getBytes(StandardCharsets.US_ASCII);
        noise = new byte[50_000];
        new Random(1).nextBytes(noise);
        Files.write(file(TEXT), text);
        Files.write(file(BINARY), noise);
    }

    @AfterEach
    void tearDown() {
        if (server != null) server.close();
    }

    private Path file(String path) {
        return server.root.resolve(path.substring(1));
    }

    private HttpURLConnection open(String method, String path, String... headers) throws IOException {
        HttpURLConnection connection = (HttpURLConnection)
                new URL("http://127.0.0.1:" + server.port + path).openConnection();
        connection.setRequestMethod(method);
        for (int i = 0; i < headers.length; i += 2) {
            connection.setRequestProperty(headers[i], headers[i + 1]);
        }
        return connection;
    }

    private HttpURLConnection get(String path, String... headers) throws IOException {
        return open("GET", path, headers);
    }

    private HttpURLConnection getGzip(String path, String... headers) throws IOException {
        HttpURLConnection connection = open("GET", path, headers);
        connection.setRequestProperty("Accept-Encoding", "gzip");
        return connection;
    }

    private static byte[] body(HttpURLConnection connection) throws IOException {
        try (InputStream in = connection.getInputStream()) {
            return in.readAllBytes();
        }
    }

    private static byte[] gunzip(byte[] data) throws IOException {
        return new GZIPInputStream(new ByteArrayInputStream(data)).readAllBytes();
    }

    private static void assertPlain(byte[] content, HttpURLConnection answer, String what) throws IOException {
        assertEquals(200, answer.getResponseCode(), what);
        assertNull(answer.getHeaderField("Content-Encoding"), what);
        assertEquals(content.length, answer.getContentLengthLong(), what);
        assertEquals("bytes", answer.getHeaderField("Accept-Ranges"), what);
        assertArrayEquals(content, body(answer), what);
    }

    private static void assertGzipped(byte[] content, HttpURLConnection answer, String what) throws IOException {
        assertEquals(200, answer.getResponseCode(), what);
        assertEquals("gzip", answer.getHeaderField("Content-Encoding"), what);
        assertEquals("chunked", answer.getHeaderField("Transfer-Encoding"), what);
        assertEquals("Accept-Encoding", answer.getHeaderField("Vary"), what);
        assertNull(answer.getHeaderField("Content-Length"), what);
        assertNull(answer.getHeaderField("Accept-Ranges"), what);
        byte[] sent = body(answer);
        assertTrue(sent.length < content.length / 2, what);
        assertArrayEquals(content, gunzip(sent), what);
    }

    @Test
    public void textIsCompressedForWhoeverTakesIt() throws Exception {
        for (String path : new String[]{TEXT, "/api/file/download?path=" + TEXT}) {
            assertGzipped(text, getGzip(path), path);
            HttpURLConnection plain = get(path);
            assertPlain(text, plain, path);
            assertEquals("Accept-Encoding", plain.getHeaderField("Vary"), path);
        }
    }

    @Test
    public void logsAndMarkdownAreText() throws Exception {
        String[][] types = {{"/app.log", "text/x-log; charset=UTF-8"}, {"/README.md", "text/markdown; charset=UTF-8"}};
        for (String[] type : types) {
            Files.write(file(type[0]), text);
            HttpURLConnection answer = getGzip(type[0]);
            assertTrue(type[1].equalsIgnoreCase(answer.getHeaderField("Content-Type")), answer.getHeaderField("Content-Type"));
            assertGzipped(text, answer, type[0]);
        }
    }

    @Test
    public void whatHasNothingToGainStaysAsItIs() throws Exception {
        assertPlain(noise, getGzip(BINARY), "binary");
        assertPlain(text, getGzip(TEXT + "?download=true"), "being saved");
        Files.write(file("/segment.ts"), noise);
        assertPlain(noise, getGzip("/segment.ts"), "MPEG video");
        Files.write(file("/small.txt"), new byte[100]);
        assertPlain(new byte[100], getGzip("/small.txt"), "small");

        String http10 = server.exchangeHead("GET " + TEXT + " HTTP/1.0\r\nAccept-Encoding: gzip\r\n\r\n", new byte[0]);
        assertNull(LiveServer.header(http10, "Content-Encoding"), http10);
        assertEquals(String.valueOf(text.length), LiveServer.header(http10, "Content-Length"), http10);
    }

    @Test
    public void veryLargeTextKeepsItsLength() throws Exception {
        long limit = 32L * 1024 * 1024;
        try (RandomAccessFile large = new RandomAccessFile(file("/large.txt").toFile(), "rw")) {
            large.setLength(limit);
            assertEquals("gzip", open("HEAD", "/large.txt", "Accept-Encoding", "gzip").getHeaderField("Content-Encoding"));
            large.setLength(limit + 1);
        }
        HttpURLConnection head = open("HEAD", "/large.txt", "Accept-Encoding", "gzip");
        assertNull(head.getHeaderField("Content-Encoding"));
        assertEquals(limit + 1, head.getContentLengthLong());
    }

    @Test
    public void headDescribesWhatGetSends() throws Exception {
        String[] names = {"Content-Encoding", "Content-Length", "Accept-Ranges", "ETag", "Vary", "Last-Modified", "Content-Type"};
        for (String path : new String[]{TEXT, BINARY}) {
            for (String accepted : new String[]{"gzip", "identity"}) {
                HttpURLConnection head = open("HEAD", path, "Accept-Encoding", accepted);
                HttpURLConnection get = get(path, "Accept-Encoding", accepted);
                for (String name : names) {
                    assertEquals(get.getHeaderField(name), head.getHeaderField(name), path + " " + accepted + " " + name);
                }
                body(get);
            }
        }
    }

    /** A plain download that broke off and is continued by a client that also takes gzip. */
    @Test
    public void brokenOffDownloadIsContinued() throws Exception {
        for (String path : new String[]{TEXT, BINARY}) {
            byte[] content = path.equals(TEXT) ? text : noise;
            HttpURLConnection first = get(path);
            String etag = first.getHeaderField("ETag");
            assertTrue(etag.startsWith("\""), etag);
            ByteArrayOutputStream saved = new ByteArrayOutputStream();
            saved.write(Arrays.copyOf(body(first), 12_345));

            HttpURLConnection rest = getGzip(path, "Range", "bytes=12345-", "If-Range", etag);
            assertEquals(206, rest.getResponseCode(), path);
            assertNull(rest.getHeaderField("Content-Encoding"), path);
            assertEquals(etag, rest.getHeaderField("ETag"), path);
            assertEquals("bytes 12345-" + (content.length - 1) + "/" + content.length,
                    rest.getHeaderField("Content-Range"), path);
            saved.write(body(rest));
            assertArrayEquals(content, saved.toByteArray(), path);
        }
        assertEquals(206, get(TEXT, "Range", "bytes=0-9").getResponseCode(), "without If-Range");
    }

    @Test
    public void rangeThatWouldNotFitIsAnsweredWithTheWholeFile() throws Exception {
        String weak = getGzip(TEXT).getHeaderField("ETag");
        assertTrue(weak.startsWith("W/"), weak);
        assertPlain(text, getGzip(TEXT, "Range", "bytes=100-", "If-Range", weak), "beginning is gzipped");
        //the gzipped file has the same date
        String date = get(TEXT).getHeaderField("Last-Modified");
        assertPlain(text, getGzip(TEXT, "Range", "bytes=100-", "If-Range", date), "beginning may be gzipped");
        assertPlain(text, get(TEXT, "Range", "bytes=100-", "If-Range", "nonsense"), "nonsense");

        String binaryDate = get(BINARY).getHeaderField("Last-Modified");
        assertEquals(206, get(BINARY, "Range", "bytes=100-", "If-Range", binaryDate).getResponseCode());

        String stale = get(TEXT).getHeaderField("ETag");
        text[0] = 'L';//of the same size
        Files.write(file(TEXT), text);
        Files.setLastModifiedTime(file(TEXT), FileTime.fromMillis(System.currentTimeMillis() + 5000));
        assertNotEquals(stale, get(TEXT).getHeaderField("ETag"));
        assertPlain(text, get(TEXT, "Range", "bytes=100-", "If-Range", stale), "changed since");
    }

    @Test
    public void rangeIsExactlyAsLongAsAnnounced() throws Exception {
        for (int available : new int[]{10_000, 30_000, 60_000}) {//the file may have changed its size since
            StaticFileRequestHandler.RangedFileResponse part = new StaticFileRequestHandler.RangedFileResponse(
                    "text/plain", 25_000, new ByteArrayInputStream(Arrays.copyOf(text, available)));
            part.ranges = List.of(new HTTPUtils.Range(5000, 29_999));
            ByteArrayOutputStream sent = new ByteArrayOutputStream();
            if (available < 30_000) {
                assertThrows(IOException.class, () -> part.writeOut(sent));
                continue;
            }
            part.writeOut(sent);
            byte[] all = sent.toByteArray();
            assertArrayEquals(Arrays.copyOfRange(text, 5000, 30_000),
                    Arrays.copyOfRange(all, all.length - 25_000, all.length));
            assertTrue(new String(all, 0, all.length - 25_000, StandardCharsets.US_ASCII).endsWith("\r\n\r\n"));
        }
    }

    @Test
    public void unchangedFileIsNotSentAgain() throws Exception {
        String strong = get(TEXT).getHeaderField("ETag");
        String weak = getGzip(TEXT).getHeaderField("ETag");
        String date = get(TEXT).getHeaderField("Last-Modified");

        HttpURLConnection plain = get(TEXT, "If-None-Match", strong);
        assertEquals(304, plain.getResponseCode());
        assertEquals(strong, plain.getHeaderField("ETag"));
        assertEquals("Accept-Encoding", plain.getHeaderField("Vary"));
        assertEquals(date, plain.getHeaderField("Last-Modified"));

        HttpURLConnection gzipped = getGzip(TEXT, "If-None-Match", "\"other\", " + weak);
        assertEquals(304, gzipped.getResponseCode());
        assertEquals(weak, gzipped.getHeaderField("ETag"), "would let a gzipped copy be resumed");
        assertEquals("Accept-Encoding", gzipped.getHeaderField("Vary"));

        assertEquals(304, get(TEXT, "If-Modified-Since", date).getResponseCode());
        //the ETag knows better than the date
        assertEquals(200, get(TEXT, "If-None-Match", "\"other\"", "If-Modified-Since", date).getResponseCode());
    }

    @Test
    public void fileOfUnknownAgeIsNeverCalledUnchanged() throws Exception {
        Files.setLastModifiedTime(file(TEXT), FileTime.fromMillis(0));
        HttpURLConnection answer = get(TEXT, "If-Modified-Since", "Thu, 01 Jan 2026 00:00:00 GMT", "If-None-Match", "*");
        assertPlain(text, answer, "unknown age");
        assertNull(answer.getHeaderField("ETag"));
        assertNull(answer.getHeaderField("Last-Modified"));
        assertPlain(text, get(TEXT, "Range", "bytes=100-", "If-Range", "\"any\""), "If-Range");
        assertGzipped(text, getGzip(TEXT), "gzip");
    }

    @Test
    public void connectionOutlivesAGzippedFile() throws Exception {
        String get = "GET " + TEXT + " HTTP/1.1\r\nHost: x\r\nAccept-Encoding: gzip\r\n";
        try (Socket socket = new Socket("127.0.0.1", server.port)) {
            socket.getOutputStream().write((get + "\r\n" + get + "Connection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            String answers = new String(socket.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
            assertEquals(3, answers.split("HTTP/1\\.1 200", -1).length, "not two answers");
            assertTrue(answers.endsWith("\r\n0\r\n\r\n"));
        }
    }
}
