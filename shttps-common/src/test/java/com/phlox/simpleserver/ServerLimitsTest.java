package com.phlox.simpleserver;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.simpleserver.database.TestDBEnvironment;
import com.phlox.simpleserver.utils.ServerLogsCollector;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;

/** The limits and buffer sizes of {@link ServerLimit}: that each one reaches what it is about. */
@Timeout(60)
public class ServerLimitsTest {
    private static final int MB = 1024 * 1024;

    private Path temp;
    private LiveServer server;

    @BeforeEach
    void setUp(@TempDir Path temp) {
        this.temp = temp;
    }

    @AfterEach
    void tearDown() {
        if (server != null) server.close();
    }

    private void start(Consumer<SHTTPSConfig> configure) throws Exception {
        server = LiveServer.start(temp, configure);
    }

    private static byte[] noise(int size) {
        byte[] result = new byte[size];
        new Random(size).nextBytes(result);
        return result;
    }

    private HttpURLConnection send(String method, String path, String contentType, byte[] body) throws Exception {
        HttpURLConnection connection = (HttpURLConnection)
                new URL("http://127.0.0.1:" + server.port + path).openConnection();
        connection.setRequestMethod(method);
        if (body != null) {
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);
            if (contentType != null) connection.setRequestProperty("Content-Type", contentType);
            connection.getOutputStream().write(body);
        }
        return connection;
    }

    private static byte[] body(HttpURLConnection connection) throws Exception {
        try (InputStream in = connection.getInputStream()) {
            return in.readAllBytes();
        }
    }

    private static byte[] multipart(String name, String fileName, byte[] content) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(("--B\r\nContent-Disposition: form-data; name=\"" + name + "\"; filename=\"" + fileName +
                "\"\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(content);
        out.write("\r\n--B--\r\n".getBytes(StandardCharsets.US_ASCII));
        return out.toByteArray();
    }

    @Test
    public void bodyLimitConcernsWhatIsKeptInMemoryButNotFiles() throws Exception {
        start(c -> c.setLimit(ServerLimit.MEMORY_BODY_MB, 1));
        byte[] large = noise(MB + MB / 2);

        //just over the limit, so that the server has read (nearly) all of it when it refuses
        for (String request : new String[]{
                "POST /api/file/new-folder HTTP/1.1\r\nContent-Type: application/x-www-form-urlencoded\r\n",
                "DELETE /api/file/delete HTTP/1.1\r\nContent-Type: application/json\r\n"}) {
            assertTrue(server.exchange(request + "Host: x\r\nContent-Length: " + (MB + 1) + "\r\n\r\n",
                    new byte[MB + 1]).contains(" 413 "), request);
        }
        byte[] emptyDirs = multipart("emptyDirs[]", "", new byte[MB + 1]);
        assertTrue(server.exchange("PUT /api/file/upload?path=/ HTTP/1.1\r\nHost: x\r\n" +
                "Content-Type: multipart/form-data; boundary=B\r\nContent-Length: " + emptyDirs.length +
                "\r\n\r\n", emptyDirs).contains(" 413 "));

        assertEquals(201, send("PUT", "/dav.bin", null, large).getResponseCode());
        assertArrayEquals(large, Files.readAllBytes(server.root.resolve("dav.bin")));
        assertEquals(204, send("PUT", "/api/file/upload?path=/", "multipart/form-data; boundary=B",
                multipart("files[]", "form.bin", large)).getResponseCode());
        assertArrayEquals(large, Files.readAllBytes(server.root.resolve("form.bin")));
    }

    @ParameterizedTest
    @ValueSource(ints = {8, 100, 1024})
    public void bytesArriveIntactWhateverTheBuffer(int kilobytes) throws Exception {
        for (boolean atomic : new boolean[]{false, true}) {
            start(c -> {
                c.setLimit(ServerLimit.TRANSFER_BUFFER_KB, kilobytes);
                c.setAtomicUploadsEnabled(atomic);
            });
            for (int size : new int[]{1, 8192, 100 * 1024 + 1, 2 * MB + 77}) {
                byte[] content = noise(size);
                send("PUT", "/a.bin", null, content).getResponseCode();
                assertArrayEquals(content, body(send("GET", "/a.bin", null, null)), "PUT " + size);
                send("PUT", "/api/file/upload?path=/", "multipart/form-data; boundary=B",
                        multipart("files[]", "b.bin", content)).getResponseCode();
                assertArrayEquals(content, body(send("GET", "/b.bin", null, null)), "form " + size);

                HttpURLConnection part = send("GET", "/a.bin", null, null);
                int from = size / 3;
                part.setRequestProperty("Range", "bytes=" + from + "-");
                assertEquals(206, part.getResponseCode());
                assertArrayEquals(Arrays.copyOfRange(content, from, size), body(part), "range " + size);
            }
            server.close();
            server = null;
        }
    }

    @Test
    public void keepAliveIsAnnouncedAsConfiguredAndCanBeOff() throws Exception {
        String request = "GET / HTTP/1.1\r\nHost: x\r\n\r\n";
        start(c -> c.setLimit(ServerLimit.KEEP_ALIVE_SECONDS, 77));
        assertEquals("timeout=77", LiveServer.header(server.exchangeHead(request, new byte[0]), "Keep-Alive"));
        server.close();

        start(c -> c.setLimit(ServerLimit.KEEP_ALIVE_SECONDS, 0));
        String head = server.exchangeHead(request, new byte[0]);
        assertNull(LiveServer.header(head, "Keep-Alive"));
        assertEquals("close", LiveServer.header(head, "Connection"));
    }

    @Test
    public void connectionsBeyondTheLimitAreClosed() throws Exception {
        start(c -> c.setLimit(ServerLimit.MAX_CONNECTIONS, 8));
        List<Socket> held = new ArrayList<>();
        try {
            for (int i = 0; i < 8; i++) {
                Socket socket = new Socket("127.0.0.1", server.port);
                held.add(socket);
                socket.getOutputStream().write("GET / HTTP/1.1\r\nHost: x\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                assertEquals('H', socket.getInputStream().read(), "connection " + i);
            }
            try (Socket extra = new Socket("127.0.0.1", server.port)) {
                extra.setSoTimeout(5000);
                int read;
                try {
                    read = extra.getInputStream().read();
                } catch (java.net.SocketTimeoutException e) {
                    throw e;
                } catch (java.net.SocketException reset) {
                    read = -1;
                }
                assertEquals(-1, read);
            }
        } finally {
            for (Socket socket : held) socket.close();
        }
    }

    @Test
    public void theLogKeepsAsManyRequestsAndAsMuchOfThemAsConfigured() throws Exception {
        String request = "DELETE /api/file/delete HTTP/1.1\r\nContent-Type: application/json\r\nHost: x\r\nContent-Length: ";
        byte[] twoKilobytes = String.format("%-2048s", "{\"path\":\"/\",\"files\":[]}").getBytes(StandardCharsets.US_ASCII);
        start(c -> {
            c.setLimit(ServerLimit.LOG_ENTRIES, 100);
            c.setLimit(ServerLimit.LOG_BODY_KB, 1);
        });
        ServerLogsCollector collector = SHTTPSApp.getInstance().logsCollector;
        for (int i = 0; i < 105; i++) server.exchange("GET /" + i + " HTTP/1.1\r\nHost: x\r\n\r\n", new byte[0]);
        assertEquals(100, collector.logs.size());
        assertEquals("/104", collector.logs.getFirst().path);
        server.exchange(request + "2048\r\n\r\n", twoKilobytes);
        assertNull(collector.logs.getFirst().requestBodyText);

        //the log outlives the server, and the next start applies what was changed in between
        SHTTPSApp.getInstance().stopServer();
        server.config.setLimit(ServerLimit.LOG_ENTRIES, 200);
        server.config.setLimit(ServerLimit.LOG_BODY_KB, 2);
        SHTTPSApp.getInstance().startServer();
        assertEquals(100, collector.logs.size());
        server.exchange(request + "2048\r\n\r\n", twoKilobytes);
        assertEquals(2048, collector.logs.getFirst().requestBodyText.length());
        assertEquals(101, collector.logs.size());

        SHTTPSApp.getInstance().stopServer();
        SHTTPSApp.getInstance().requestLogEnabled = false;
        SHTTPSApp.getInstance().startServer();
        server.exchange("GET / HTTP/1.1\r\nHost: x\r\n\r\n", new byte[0]);
        assertEquals(101, collector.logs.size());
    }

    @Test
    public void valuesAreKeptInRangeAndSurviveAnExportAndImport() {
        SHTTPSConfig source = new TestDBEnvironment.Config();
        for (ServerLimit limit : ServerLimit.values()) {
            assertEquals(limit.defaultValue, limit.clamp(limit.defaultValue), limit.key);
            assertEquals(limit.defaultValue, source.getLimit(limit), limit.key);
            source.setInt(limit.key, Integer.MAX_VALUE);
            assertEquals(limit.max, source.getLimit(limit), limit.key);
            source.setInt(limit.key, -5);
            assertEquals(limit.zeroAllowed ? 0 : limit.min, source.getLimit(limit), limit.key);
            source.setLimit(limit, limit.min + 1);
        }
        SHTTPSConfig restored = new TestDBEnvironment.Config();
        restored.applyAll(source.serializeAll());
        //a backup from before these settings leaves them alone
        restored.applyAll(new JSONObject().put(SHTTPSConfig.KEY_PORT, 9090));
        for (ServerLimit limit : ServerLimit.values()) {
            assertEquals(limit.min + 1, restored.getLimit(limit), limit.key);
        }
        assertEquals(10, ServerLimit.KEEP_ALIVE_SECONDS.clamp(3), "shorter than it would really last");
    }
}
