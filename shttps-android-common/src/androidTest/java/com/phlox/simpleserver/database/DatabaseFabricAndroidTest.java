package com.phlox.simpleserver.database;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.phlox.simpleserver.database.model.TableData;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

/** Databases that come from a file of the user's or from a backup. */
@RunWith(AndroidJUnit4.class)
public class DatabaseFabricAndroidTest {
    private static final byte[] NO_DATABASE =
            String.join("", Collections.nCopies(500, "a photo, say. ")).getBytes(StandardCharsets.UTF_8);

    private File dir;
    private File databases;
    private DatabaseFabricAndroid fabric;

    @Before
    public void setUp() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        dir = new File(context.getCacheDir(), "fabric-" + System.nanoTime());
        databases = new File(dir, "databases");
        assertTrue(databases.mkdirs());
        fabric = new DatabaseFabricAndroid(context, null, databases);
    }

    @After
    public void tearDown() {
        for (File directory : new File[]{databases, dir}) {
            for (File file : directory.listFiles()) file.delete();
        }
        dir.delete();
    }

    private void assertNothingLeft() {
        assertEquals("[]", Arrays.toString(databases.list()));
    }

    @Test
    public void aCopyHasTheContent() throws Exception {
        File source = new File(dir, "source.db");
        Database original = fabric.createDatabase(source.getAbsolutePath());
        original.execute("CREATE TABLE fruit (id INTEGER PRIMARY KEY, name TEXT)");
        original.close();

        Database copy = fabric.importDatabase(new FileInputStream(source));
        assertEquals(databases, new File(copy.getPath()).getParentFile());
        assertEquals("fruit", copy.getTables()[0].name);
        copy.close();
    }

    @Test
    public void whatIsNoDatabaseIsRefused() {
        assertThrows(Exception.class, () -> fabric.importDatabase(new ByteArrayInputStream(NO_DATABASE)));
        assertNothingLeft();
    }

    @Test
    public void aStreamThatFailsIsNotAnEmptyDatabase() {
        assertThrows(IOException.class, () -> fabric.importDatabase(new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("Gone");
            }
        }));
        assertThrows(Exception.class, () -> fabric.importDatabase(null));
        assertNothingLeft();
    }

    /** More on this in DatabaseMigratorUsersTablesTest of shttps-desktop-common. */
    @Test
    public void aForeignUsersTableSurvivesAttaching() throws Exception {
        Database db = fabric.createDatabase(new File(databases, "shop.db").getAbsolutePath());
        db.execute("CREATE TABLE user (id INTEGER PRIMARY KEY, name TEXT, role TEXT)");
        db.execute("INSERT INTO user (name, role) VALUES ('Ann', 'boss')");
        DatabaseMigrator.runMigrations(db, false);
        try (TableData data = db.query("SELECT name FROM user", null, false)) {
            assertTrue(data.next());
            assertEquals("Ann", data.getString(0));
        }
        assertThrows(IllegalStateException.class, () -> DatabaseMigrator.toggleUsersInDB(db, true));
        db.close();
    }

    /** The platform would delete it and put an empty database in its place. */
    @Test
    public void aFileOpenedByMistakeIsLeftAlone() throws Exception {
        File photo = new File(dir, "photo.jpg");
        Files.write(photo.toPath(), NO_DATABASE);
        assertThrows(Exception.class, () -> fabric.openDatabase(photo.getAbsolutePath()));
        assertArrayEquals(NO_DATABASE, Files.readAllBytes(photo.toPath()));
    }
}
