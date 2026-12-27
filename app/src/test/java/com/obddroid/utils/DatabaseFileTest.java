package com.obddroid.utils;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Arrays;

/** The VIN database is put in place whole or not at all (obd-t6q6). */
public class DatabaseFileTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private byte[] bundled;
    private byte[] older;
    private File file;

    @Before
    public void setUp() throws Exception {
        bundled = database("bundled.db", 200);
        older = database("older.db", 100);
        file = new File(folder.getRoot(), "databases/vpic.lite.db");
    }

    @Test
    public void aMissingDatabaseIsCopied() throws Exception {
        assertTrue(DatabaseFile.ensure(file, () -> new ByteArrayInputStream(bundled)));
        assertArrayEquals(bundled, Files.readAllBytes(file.toPath()));
        assertOnlyTheDatabase();
    }

    @Test
    public void aCutOffDatabaseIsReplaced() throws Exception {
        for (int length : new int[] {0, 50, 100, 4096, bundled.length / 2, bundled.length - 1}) {
            put(Arrays.copyOf(bundled, length));
            assertTrue("cut at " + length, DatabaseFile.ensure(file, () -> new ByteArrayInputStream(bundled)));
            assertArrayEquals(bundled, Files.readAllBytes(file.toPath()));
        }
    }

    @Test
    public void aWholeDatabaseIsKept() throws Exception {
        put(older);
        assertFalse(DatabaseFile.ensure(file, () -> {
            throw new AssertionError("copied again");
        }));
        assertArrayEquals(older, Files.readAllBytes(file.toPath()));
    }

    @Test
    public void aWriteThatFailsHalfWayLeavesTheOldFile() throws Exception {
        put(older);
        InputStream broken = new ByteArrayInputStream(bundled) {
            private int reads;

            @Override
            public synchronized int read(byte[] b, int off, int len) {
                if (reads++ > 0) {
                    throw new IllegalStateException("invented failure");
                }
                return super.read(b, off, 4096);
            }
        };

        assertThrows(IllegalStateException.class, () -> DatabaseFile.write(file, () -> broken));

        assertArrayEquals(older, Files.readAllBytes(file.toPath()));
        assertOnlyTheDatabase();
    }

    @Test
    public void aSourceThatEndsEarlyLeavesTheOldFile() throws Exception {
        put(older);
        byte[] part = Arrays.copyOf(bundled, bundled.length / 2);

        assertThrows(IOException.class, () -> DatabaseFile.write(file, () -> new ByteArrayInputStream(part)));

        assertArrayEquals(older, Files.readAllBytes(file.toPath()));
        assertOnlyTheDatabase();
    }

    @Test
    public void aFileThatIsNotADatabaseIsNotComplete() throws Exception {
        put(new byte[8192]);
        assertFalse(DatabaseFile.isComplete(file));
        assertFalse(DatabaseFile.isComplete(new File(folder.getRoot(), "none.db")));
    }

    private void put(byte[] content) throws IOException {
        file.getParentFile().mkdirs();
        Files.write(file.toPath(), content);
    }

    private void assertOnlyTheDatabase() {
        assertEquals(1, file.getParentFile().list().length);
    }

    private byte[] database(String name, int rows) throws Exception {
        File made = new File(folder.getRoot(), name);
        try (Connection db = DriverManager.getConnection("jdbc:sqlite:" + made);
             Statement s = db.createStatement()) {
            s.executeUpdate("CREATE TABLE Invented (Text TEXT)");
            s.executeUpdate("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < " + rows
                + ") INSERT INTO Invented SELECT hex(zeroblob(100)) FROM n");
        }
        return Files.readAllBytes(made.toPath());
    }
}
