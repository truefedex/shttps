package com.phlox.simpleserver;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.TreeSet;

/** The file browser links a search result to the searched folder + relativePath + name. */
@Timeout(60)
public class FileSearchOverHttpTest {

    @Test
    public void relativePathIsTheFolderOfTheResult(@TempDir Path temp) throws Exception {
        try (LiveServer server = LiveServer.start(temp, c -> { })) {
            Files.createDirectories(server.root.resolve("here/hit/hit"));
            for (String file : List.of("hit.txt", "here/hit.txt", "here/hit/hit.txt", "here/hit/hit/hit.txt")) {
                Files.writeString(server.root.resolve(file), "x");
            }

            assertEquals("[hit, hit.txt, hit/hit, hit/hit.txt, hit/hit/hit.txt]", search(server, "/here"));
            assertEquals("[here/hit, here/hit.txt, here/hit/hit, here/hit/hit.txt, here/hit/hit/hit.txt, hit.txt]",
                    search(server, "/"));
        }
    }

    private static String search(LiveServer server, String path) throws Exception {
        URL url = new URL("http://127.0.0.1:" + server.port + "/api/file/list?search=hit*&path=" + path);
        TreeSet<String> found = new TreeSet<>();
        try (InputStream in = url.openStream()) {
            JSONArray files = new JSONArray(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            for (int i = 0; i < files.length(); i++) {
                JSONObject file = files.getJSONObject(i);
                if (!"..".equals(file.getString("name"))) {
                    found.add(file.getString("relativePath") + file.getString("name"));
                }
            }
        }
        return found.toString();
    }
}
