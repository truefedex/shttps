package com.phlox.simpleserver.handlers.files;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.phlox.server.utils.docfile.DocumentFile;
import com.phlox.server.utils.docfile.RawDocumentFile;
import com.phlox.simpleserver.database.TestDBEnvironment;

import org.json.JSONArray;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** The "gallery" order the grid view asks for, and what it costs to work out. */
public class FileListGallerySortTest {
    @TempDir
    Path temp;

    private final AtomicInteger typeLookups = new AtomicInteger();
    private final AtomicInteger uriLookups = new AtomicInteger();
    private TestDBEnvironment.Config config;

    /** Counts what is expensive on Android: a content URI's type is an IPC call. */
    private class CountingFile extends RawDocumentFile {
        CountingFile(DocumentFile parent, File file) {
            super(parent, file);
        }

        @Override
        public String getType() {
            typeLookups.incrementAndGet();
            return super.getType();
        }

        @Override
        public String getUri() {
            uriLookups.incrementAndGet();
            return super.getUri();
        }

        @Override
        public DocumentFile[] listFiles() {
            DocumentFile[] files = super.listFiles();
            for (int i = 0; i < files.length; i++) {
                files[i] = new CountingFile(this, RawDocumentFile.getFile(files[i]));
            }
            return files;
        }
    }

    @BeforeEach
    public void setUp() {
        config = new TestDBEnvironment.Config() {
            @Override public DocumentFile getRootDir() { return new CountingFile(null, temp.toFile()); }
            @Override public void setRootDir(String value) { }
        };
    }

    private List<String> list(String reversed) {
        JSONArray json = FileListRequestHandler.prepareFileListJson("/", "gallery", reversed, null, null, config);
        List<String> names = new ArrayList<>();
        for (int i = 0; i < json.length(); i++) {
            names.add(json.getJSONObject(i).getString("name"));
        }
        return names;
    }

    @Test
    public void foldersThenImagesThenVideosThenTheRest() throws Exception {
        Files.createDirectory(temp.resolve("zdir"));
        for (String name : new String[]{"a.txt", "b.mp4", "C.png", "d.jpg", "noext", "a.webm"}) {
            Files.createFile(temp.resolve(name));
        }
        assertEquals(List.of("zdir", "C.png", "d.jpg", "a.webm", "b.mp4", "a.txt", "noext"), list("false"));
        //folders stay on top, the rest is turned around
        assertEquals(List.of("zdir", "noext", "a.txt", "b.mp4", "a.webm", "d.jpg", "C.png"), list("true"));
    }

    @Test
    public void theTypeIsAskedForOncePerFile() throws Exception {
        String[] extensions = {"jpg", "mp4", "txt"};
        for (int i = 0; i < 200; i++) {
            Files.createFile(temp.resolve((i * 37 % 200) + "." + extensions[i % 3]));
        }
        assertEquals(200, list("false").size());
        assertEquals(200, typeLookups.get());
        assertEquals(0, uriLookups.get());
    }
}
