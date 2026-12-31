package com.phlox.simpleserver;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.phlox.simpleserver.exec.CgiType;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Socket;
import java.net.SocketException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Scripts and archives: bodies that are produced while they are being sent. */
@Timeout(60)
public class StreamedResponsesOverHttpTest {
    private LiveServer server;

    @AfterEach
    void tearDown() {
        if (server != null) server.close();
    }

    /** The scripts are Java source files: the one interpreter sure to be around a Java build. */
    private void startWithScript(Path temp, Integer timeoutMillis, String body) throws Exception {
        boolean javaOnPath;
        try {
            Process process = new ProcessBuilder("java", "-version").redirectErrorStream(true).start();
            process.getInputStream().readAllBytes();
            javaOnPath = process.waitFor() == 0;
        } catch (IOException e) {
            javaOnPath = false;
        }
        assumeTrue(javaOnPath, "no java on the PATH");

        Path cgi = Files.createDirectories(temp.resolve("cgi"));
        Files.writeString(cgi.resolve("Script.java"),
                "public class Script { public static void main(String[] a) throws Exception {\n" +
                        "java.io.PrintStream out = System.out;\n" + body + "\nout.flush(); } }");
        server = LiveServer.start(temp, c -> {
            c.setCGIEnabled(true);
            c.setCGIFolder(cgi.toString());
            c.setCGIPathPrefix("/cgi");
            c.setCGITypes(List.of(new CgiType("java", CgiType.Mode.CGI, "java", timeoutMillis)));
        });
    }

    private HttpURLConnection open(String path) throws IOException {
        HttpURLConnection connection = (HttpURLConnection)
                new URL("http://127.0.0.1:" + server.port + path).openConnection();
        connection.setRequestProperty("Accept-Encoding", "gzip");
        return connection;
    }

    private static byte[] body(HttpURLConnection connection) throws IOException {
        try (InputStream in = connection.getInputStream()) {
            return in.readAllBytes();
        }
    }

    private static final String LINES = "for (int i = 0; i < 5000; i++) out.print(\"line \" + i + \"\\n\");";

    private static String expectedLines() {
        StringBuilder expected = new StringBuilder();
        for (int i = 0; i < 5000; i++) {
            expected.append("line ").append(i).append('\n');
        }
        return expected.toString();
    }

    @Test
    public void scriptOutputIsChunkedAndCompressed(@TempDir Path temp) throws Exception {
        startWithScript(temp, null, "out.print(\"Content-Type: text/plain\\r\\n\\r\\n\");" + LINES);

        HttpURLConnection connection = open("/cgi/Script.java");
        assertEquals("chunked", connection.getHeaderField("Transfer-Encoding"));
        assertEquals("gzip", connection.getHeaderField("Content-Encoding"));
        assertEquals("Keep-Alive", connection.getHeaderField("Connection"));
        byte[] sent = body(connection);
        assertEquals(expectedLines(), new String(
                new GZIPInputStream(new ByteArrayInputStream(sent)).readAllBytes(), StandardCharsets.UTF_8));
    }

    /** The headers of a script were compared by case, so this one would have been gzipped twice. */
    @Test
    public void scriptThatCompressesItselfIsLeftAlone(@TempDir Path temp) throws Exception {
        startWithScript(temp, null, "out.print(\"content-type: text/plain\\r\\ncontent-encoding: gzip\\r\\n\\r\\n\");" +
                "out = new java.io.PrintStream(new java.util.zip.GZIPOutputStream(out));" + LINES + "out.close();");

        HttpURLConnection connection = open("/cgi/Script.java");
        assertEquals("gzip", connection.getHeaderField("Content-Encoding"));
        byte[] sent = body(connection);
        assertEquals(expectedLines(), new String(
                new GZIPInputStream(new ByteArrayInputStream(sent)).readAllBytes(), StandardCharsets.UTF_8));
    }

    @Test
    public void lengthGivenByTheScriptIsUsed(@TempDir Path temp) throws Exception {
        startWithScript(temp, null, "out.print(\"content-type: text/plain\\r\\ncontent-length: 48890\\r\\n\\r\\n\");" + LINES);
        assertEquals(48890, expectedLines().length());

        HttpURLConnection connection = open("/cgi/Script.java");
        assertEquals("48890", connection.getHeaderField("Content-Length"));
        assertNull(connection.getHeaderField("Transfer-Encoding"));
        assertNull(connection.getHeaderField("Content-Encoding"));
        assertEquals(expectedLines(), new String(body(connection), StandardCharsets.UTF_8));
    }

    @Test
    public void outputCutByTheTimeLimitDoesNotLookComplete(@TempDir Path temp) throws Exception {
        startWithScript(temp, 4000, "out.print(\"Content-Type: text/plain\\r\\n\\r\\n\");" + LINES +
                "out.flush(); Thread.sleep(60000);");
        //over a bare socket: HttpURLConnection quietly repeats a request that broke off
        try (Socket socket = new Socket("127.0.0.1", server.port)) {
            socket.getOutputStream().write("GET /cgi/Script.java HTTP/1.1\r\nHost: x\r\n\r\n"
                    .getBytes(StandardCharsets.US_ASCII));
            String answer = new String(socket.getInputStream().readAllBytes(), StandardCharsets.US_ASCII);
            assertTrue(answer.startsWith("HTTP/1.1 200"), answer);
            assertTrue(answer.contains("Transfer-Encoding: chunked"), answer);
            assertTrue(answer.contains("line 0\n"), answer);
            assertFalse(answer.endsWith("0\r\n\r\n"), "the last chunk says that this was all");
        }
    }

    @Test
    public void outputTheScriptHasClosedIsCompleteWhateverHappensToTheScript(@TempDir Path temp) throws Exception {
        startWithScript(temp, 4000, "out.print(\"Content-Type: text/plain\\r\\n\\r\\n\");" + LINES +
                "out.close(); Thread.sleep(60000);");
        byte[] sent = body(open("/cgi/Script.java"));
        assertEquals(expectedLines(), new String(
                new GZIPInputStream(new ByteArrayInputStream(sent)).readAllBytes(), StandardCharsets.UTF_8));
    }

    /**
     * The connection outlives the answer of a script now, so what the script has left unread of
     * the request must not be taken for the next one.
     */
    @Test
    public void requestAfterAPostToAScriptIsUnderstood(@TempDir Path temp) throws Exception {
        startWithScript(temp, null, "long count = -1;" +
                "if (\"read\".equals(System.getenv(\"QUERY_STRING\"))) count = System.in.readAllBytes().length;" +
                "out.print(\"Content-Type: text/plain\\r\\n\\r\\n\" + count + \"\\n\");" + LINES);
        for (int size : new int[]{20, 300_000}) {
            for (String query : new String[]{"read", "ignore"}) {
                String what = query + " " + size;
                //the server gives up on a large body nobody reads, and what is on its way then resets
                //the connection
                boolean mayReset = query.equals("ignore") && size > 10_000;
                ByteArrayOutputStream received = new ByteArrayOutputStream();
                try (Socket socket = new Socket("127.0.0.1", server.port)) {
                    socket.getOutputStream().write(("POST /cgi/Script.java?" + query + " HTTP/1.1\r\nHost: x\r\n" +
                            "Content-Length: " + size + "\r\n\r\n" + "x".repeat(size) +
                            "GET /cgi/Script.java?ignore HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = socket.getInputStream().read(buffer)) != -1) {
                        received.write(buffer, 0, read);
                    }
                } catch (SocketException e) {
                    if (!mayReset) throw e;
                }
                String answer = received.toString(StandardCharsets.US_ASCII);
                if (mayReset && !answer.endsWith("\r\n0\r\n\r\n")) {
                    //cut short, which is fine as long as nothing was made of the body
                    assertTrue(answer.split("HTTP/1\\.1 ", -1).length <= 2, what);
                } else {
                    String[] answers = answer.split("(?=HTTP/1\\.1 )");
                    assertTrue(answers[0].startsWith("HTTP/1.1 200"), what);
                    assertTrue(answers[0].contains("\r\n" + (query.equals("read") ? size : -1) + "\nline 0\n"), what);
                    assertTrue(answers[0].endsWith("\r\n0\r\n\r\n"), what);
                    if (answers[0].contains("Connection: close")) {
                        assertEquals(1, answers.length, what);
                        assertEquals("ignore", query, "closed although the script had read everything");
                    } else {
                        assertEquals(2, answers.length, what);
                        assertTrue(answers[1].startsWith("HTTP/1.1 200"), what);
                        assertTrue(answers[1].endsWith("\r\n0\r\n\r\n"), what);
                    }
                }
            }
        }
    }

    @Test
    public void archiveIsChunkedButNotCompressedAgain(@TempDir Path temp) throws Exception {
        server = LiveServer.start(temp, c -> { });
        byte[] noise = new byte[50_000];
        new java.util.Random(1).nextBytes(noise);
        Files.write(server.root.resolve("noise.bin"), noise);

        HttpURLConnection connection = open("/api/file/zip");
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.getOutputStream().write(("path=/&files=" +
                URLEncoder.encode("[\"noise.bin\"]", StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8));
        assertEquals("chunked", connection.getHeaderField("Transfer-Encoding"));
        assertNull(connection.getHeaderField("Content-Encoding"));
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(body(connection)))) {
            ZipEntry entry = zip.getNextEntry();
            assertEquals("noise.bin", entry.getName());
            assertArrayEquals(noise, zip.readAllBytes());
            assertNull(zip.getNextEntry());
        }
    }
}
