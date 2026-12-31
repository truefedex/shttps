package com.phlox.simpleserver.test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.phlox.server.database.DatabaseFabricImpl;
import com.phlox.simpleserver.database.Database;
import com.phlox.simpleserver.database.DatabaseMigrator;
import com.phlox.simpleserver.database.model.TableData;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Databases the user attaches may have tables called "user" and "user_role" that have nothing to do
 * with ours. Those must come through unchanged, while a database of an old version of ours still
 * gets migrated.
 */
public class DatabaseMigratorUsersTablesTest {
    private static final String FIRST_VERSION = "create table user ( 'identity' text primary key, " +
            "'password' text not null, 'root_dir' text, 'fs_rights' integer not null, 'db_rights' integer not null )";

    @TempDir
    File dir;
    private Database db;

    @BeforeEach
    public void setUp() throws Exception {
        db = new DatabaseFabricImpl().openDatabase(new File(dir, "test.db").getAbsolutePath());
    }

    @AfterEach
    public void tearDown() throws Exception {
        db.close();
    }

    private String query(String sql) throws Exception {
        List<String> values = new ArrayList<>();
        try (TableData data = db.query(sql, null, false)) {
            while (data.next()) values.add(data.getString(0));
        }
        return String.join(",", values);
    }

    /** Has a role as well, so that our index on that column would fit. */
    private String createForeignTables(String name) throws Exception {
        db.execute("CREATE TABLE " + name + " (id INTEGER PRIMARY KEY, name TEXT, role TEXT)");
        db.execute("INSERT INTO User (name, role) VALUES ('Ann', 'boss'), ('Bob', 'cook')");
        db.execute("CREATE TABLE user_role (title TEXT)");
        db.execute("INSERT INTO user_role VALUES ('boss')");
        return schema();
    }

    private String schema() throws Exception {
        return query("SELECT sql FROM sqlite_master WHERE lower(tbl_name) IN ('user', 'user_role') ORDER BY name");
    }

    private void assertUntouched(String schema) throws Exception {
        assertEquals(schema, schema());
        assertEquals("Ann,Bob", query("SELECT name FROM user ORDER BY id"));
        assertEquals("boss", query("SELECT title FROM user_role"));
    }

    @Test
    public void foreignTablesSurviveAttaching() throws Exception {
        String schema = createForeignTables("user");
        DatabaseMigrator.runMigrations(db, false);
        DatabaseMigrator.runMigrations(db, false);//the next start
        assertUntouched(schema);
        assertEquals("6", query("SELECT version FROM shttps_version"));
    }

    @Test
    public void aForeignTableIsNotUsedForOurUsers() throws Exception {
        String schema = createForeignTables("User");//the same table to SQLite
        assertThrows(IllegalStateException.class, () -> DatabaseMigrator.runMigrations(db, true));
        assertUntouched(schema);

        DatabaseMigrator.runMigrations(db, false);
        assertThrows(IllegalStateException.class, () -> DatabaseMigrator.toggleUsersInDB(db, true));
        assertThrows(IllegalStateException.class, () -> DatabaseMigrator.requireOwnUsersTables(db));
        assertThrows(IllegalStateException.class, () -> DatabaseMigrator.runMigrations(db, true));
        DatabaseMigrator.toggleUsersInDB(db, false);
        assertUntouched(schema);
    }

    @Test
    public void aForeignRoleTableAloneCounts() throws Exception {
        db.execute("CREATE TABLE user_role (user_id INTEGER, role_id INTEGER)");
        assertThrows(IllegalStateException.class, () -> DatabaseMigrator.toggleUsersInDB(db, true));
        assertEquals("", query("SELECT name FROM sqlite_master WHERE name = 'user'"));
        DatabaseMigrator.toggleUsersInDB(db, false);
        assertEquals("user_role", query("SELECT name FROM sqlite_master WHERE name = 'user_role'"));
    }

    @Test
    public void aDatabaseOfTheFirstVersionIsMigrated() throws Exception {
        db.execute(FIRST_VERSION);
        db.execute("INSERT INTO user VALUES ('ann', 'x', NULL, 1, 1)");
        DatabaseMigrator.runMigrations(db, true);
        assertEquals("ann", query("SELECT identity FROM user WHERE role IS NULL AND channel_rights = 0"));
        assertEquals("6", query("SELECT version FROM shttps_version"));
    }

    @Test
    public void oldUsersOfOursGoWhereTheyAreNotWanted() throws Exception {
        db.execute(FIRST_VERSION);
        DatabaseMigrator.runMigrations(db, false);
        assertEquals("", schema());
    }

    @Test
    public void ourTablesComeAndGo() throws Exception {
        DatabaseMigrator.runMigrations(db, false);
        DatabaseMigrator.toggleUsersInDB(db, true);
        DatabaseMigrator.requireOwnUsersTables(db);
        db.execute("INSERT INTO user (identity, password, fs_rights, db_rights) VALUES ('ann', 'x', 1, 1)");
        DatabaseMigrator.runMigrations(db, true);
        assertEquals("ann", query("SELECT identity FROM user"));
        DatabaseMigrator.toggleUsersInDB(db, false);
        assertEquals("", schema());
    }
}
