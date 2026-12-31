package com.phlox.simpleserver;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.phlox.server.handlers.router.middleware.impl.CustomHeadersMiddleware;
import com.phlox.server.utils.MultiMap;
import com.phlox.simpleserver.auth.User;
import com.phlox.simpleserver.database.TestDBEnvironment;
import com.phlox.simpleserver.utils.Utils;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/** The compression and caching settings, as a client of the server sees them. */
@Timeout(30)
public class HttpSettingsOverHttpTest {
    private static final String SCRIPT = "/shttps-static-public/common.js";
    private static final String TEXT = "/big.txt";

    private final byte[] text = "some line of text\n".repeat(1000).getBytes(StandardCharsets.US_ASCII);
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
        Files.write(server.root.resolve(TEXT.substring(1)), text);
    }

    private HttpURLConnection request(String method, String path, String... headers) throws Exception {
        HttpURLConnection connection = (HttpURLConnection)
                new URL("http://127.0.0.1:" + server.port + path).openConnection();
        connection.setRequestMethod(method);
        connection.setRequestProperty("Accept-Encoding", "gzip");
        for (int i = 0; i < headers.length; i += 2) {
            connection.setRequestProperty(headers[i], headers[i + 1]);
        }
        connection.getResponseCode();
        return connection;
    }

    private static byte[] body(HttpURLConnection connection) throws Exception {
        try (InputStream in = connection.getInputStream()) {
            return in.readAllBytes();
        }
    }

    private String cacheControl(int expectedCode, String method, String path, String... headers) throws Exception {
        HttpURLConnection answer = request(method, path, headers);
        assertEquals(expectedCode, answer.getResponseCode(), method + " " + path);
        return answer.getHeaderField("Cache-Control");
    }

    @Test
    public void nothingIsCompressedOnceSwitchedOff() throws Exception {
        start(c -> c.setCompressionEnabled(false));
        for (String path : new String[]{SCRIPT, TEXT, "/", "/api/file/list?path=/"}) {
            assertNull(request("GET", path).getHeaderField("Content-Encoding"), path);
        }
        for (String path : new String[]{SCRIPT, TEXT, "/"}) {
            HttpURLConnection head = request("HEAD", path);
            assertNull(head.getHeaderField("Content-Encoding"), path);
            assertEquals(body(request("GET", path)).length, head.getContentLengthLong(), path);
        }
        HttpURLConnection file = request("GET", TEXT);
        assertEquals("bytes", file.getHeaderField("Accept-Ranges"));
        assertArrayEquals(text, body(file));
    }

    /** A copy gzipped before the switch must not come to look like one that ranges can complete. */
    @Test
    public void copyFromBeforeTheSwitchKeepsItsWeakValidator() throws Exception {
        start(c -> c.setCompressionEnabled(false));
        String strong = request("GET", TEXT).getHeaderField("ETag");
        assertFalse(strong.startsWith("W/"), strong);

        HttpURLConnection unchanged = request("GET", TEXT, "If-None-Match", "W/" + strong);
        assertEquals(304, unchanged.getResponseCode());
        assertEquals("W/" + strong, unchanged.getHeaderField("ETag"));
        assertEquals(strong, request("GET", TEXT, "If-None-Match", strong).getHeaderField("ETag"));
    }

    @Test
    public void filesSayNothingAboutCachingByDefault() throws Exception {
        start(c -> { });
        assertNull(cacheControl(200, "GET", TEXT));
        assertEquals("gzip", request("GET", TEXT).getHeaderField("Content-Encoding"));
    }

    @Test
    public void everyAnswerAboutAFileCarriesTheChosenAge() throws Exception {
        start(c -> c.setFileCacheMaxAgeSeconds(600));
        String etag = request("GET", TEXT).getHeaderField("ETag");
        assertEquals("max-age=600", cacheControl(200, "GET", TEXT));
        assertEquals("max-age=600", cacheControl(200, "HEAD", TEXT));
        assertEquals("max-age=600", cacheControl(206, "GET", TEXT, "Range", "bytes=0-9"));
        assertEquals("max-age=600", cacheControl(304, "GET", TEXT, "If-None-Match", etag));
        assertEquals("max-age=600", cacheControl(200, "GET", "/api/file/download?path=" + TEXT));

        assertNull(cacheControl(404, "GET", "/missing.txt"));
        assertNull(cacheControl(200, "GET", "/"));
        assertNull(cacheControl(200, "GET", "/api/file/list?path=/"));
        assertEquals("no-cache", cacheControl(200, "GET", SCRIPT), "the web interface is never trusted");

        //takes effect in a running server
        server.config.setFileCacheMaxAgeSeconds(SHTTPSConfig.FILE_CACHE_REVALIDATE);
        assertEquals("no-cache", cacheControl(200, "GET", TEXT));
    }

    @Test
    public void sharedCachesAreKeptOutOnlyWhenAskedTo() throws Exception {
        start(c -> {
            c.setFileCacheMaxAgeSeconds(600);
            c.setAuthMode(SHTTPSConfig.AuthMode.BASIC_AUTH);
            c.setUsers(List.of(reader()));
        });
        assertNull(cacheControl(401, "GET", TEXT));
        String login = "Basic " + Base64.getEncoder().encodeToString("reader:secret".getBytes());
        //a login alone does not shut out the caching proxy a site may be running behind
        assertEquals("max-age=600", cacheControl(200, "GET", TEXT, "Authorization", login));

        server.config.setFileCachePrivate(true);
        assertEquals("private, max-age=600", cacheControl(200, "GET", TEXT, "Authorization", login));
        server.config.setFileCacheMaxAgeSeconds(SHTTPSConfig.FILE_CACHE_REVALIDATE);
        assertEquals("private, no-cache", cacheControl(200, "GET", TEXT, "Authorization", login));
        server.config.setFileCacheMaxAgeSeconds(SHTTPSConfig.FILE_CACHE_UNSPECIFIED);
        assertEquals("private", cacheControl(200, "GET", TEXT, "Authorization", login));
    }

    private static User reader() {
        return new User("reader", Objects.requireNonNull(Utils.sha256(Utils.hashFNV1a32("secret"))),
                null, EnumSet.of(User.FileSystemRights.READ), EnumSet.noneOf(User.DBRights.class), null,
                System.currentTimeMillis(), null, null, EnumSet.noneOf(User.SystemRights.class), 0);
    }

    @Test
    public void aHeaderRuleHasTheLastWord() throws Exception {
        MultiMap<String, String> headers = new MultiMap<>();
        headers.add("Cache-Control", "no-store");
        start(c -> {
            c.setFileCacheMaxAgeSeconds(600);
            c.setHeadersOverrides(List.of(new CustomHeadersMiddleware.Rule("/", headers,
                    CustomHeadersMiddleware.IfHeadersExist.OVERRIDE, null, null, null)));
        });
        HttpURLConnection answer = request("GET", TEXT);
        assertEquals(List.of("no-store"), answer.getHeaderFields().get("Cache-Control"));
    }

    @Test
    public void settingsSurviveAnExportAndImport() {
        SHTTPSConfig source = new TestDBEnvironment.Config();
        assertTrue(source.isCompressionEnabled());
        assertEquals(SHTTPSConfig.FILE_CACHE_UNSPECIFIED, source.getFileCacheMaxAgeSeconds());
        source.setCompressionEnabled(false);
        source.setFileCacheMaxAgeSeconds(3600);
        assertFalse(source.isFileCachePrivate());
        source.setFileCachePrivate(true);

        SHTTPSConfig restored = new TestDBEnvironment.Config();
        restored.applyAll(source.serializeAll());
        assertFalse(restored.isCompressionEnabled());
        assertEquals(3600, restored.getFileCacheMaxAgeSeconds());
        assertTrue(restored.isFileCachePrivate());

        //a backup from before these settings leaves them alone
        restored.applyAll(new JSONObject().put(SHTTPSConfig.KEY_PORT, 9090));
        assertFalse(restored.isCompressionEnabled());
        assertEquals(3600, restored.getFileCacheMaxAgeSeconds());
        assertTrue(restored.isFileCachePrivate());
    }

    @Test
    public void nonsenseInTheConfigIsBroughtIntoRange() {
        SHTTPSConfig config = new TestDBEnvironment.Config();
        config.setInt(SHTTPSConfig.KEY_FILE_CACHE_MAX_AGE, Integer.MAX_VALUE);
        assertEquals(SHTTPSConfig.FILE_CACHE_MAX_AGE_LIMIT_SECONDS, config.getFileCacheMaxAgeSeconds());
        config.setInt(SHTTPSConfig.KEY_FILE_CACHE_MAX_AGE, -500);
        assertEquals(SHTTPSConfig.FILE_CACHE_UNSPECIFIED, config.getFileCacheMaxAgeSeconds());
    }
}
