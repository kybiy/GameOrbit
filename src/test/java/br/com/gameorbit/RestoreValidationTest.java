package br.com.gameorbit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.DriverManager;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A backup chosen by the user is untrusted input: every invalid one is refused before anything
 * is replaced, and the library (memory and file) stays as it was.
 */
class RestoreValidationTest {
    @TempDir Path dir;

    private record Case(String name, String sql) {}

    private static final List<Case> INVALID = List.of(
            new Case("future schema", "PRAGMA user_version=99"),
            new Case("missing table", "DROP TABLE session"),
            new Case("orphan session", "INSERT INTO session VALUES('s-orphan','local:none',1,2,1)"),
            new Case("invalid cover size", "INSERT OR REPLACE INTO setting VALUES('coverSize','9999')"),
            new Case("invalid cache size", "INSERT OR REPLACE INTO setting VALUES('cacheMb','1')"),
            new Case("invalid accent", "INSERT OR REPLACE INTO setting VALUES('accent','red;')"),
            new Case("invalid added date", "INSERT OR REPLACE INTO setting VALUES('added.local:a','yesterday')"),
            new Case("negative playtime", "UPDATE game SET seconds=-5"));

    private static String sha256(Path file) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    }

    @Test
    void invalidBackupsAreRefusedAndTheLibraryIsUntouched() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"), new StorageReliabilityTest.FakeCodec());
        lib.add(new Game("local:a", "Alpha", "Local", "C:/Games/A", "C:/Games/A/a.exe", "", true, "", 120, true));
        lib.save();
        Path valid = dir.resolve("valid.db");
        lib.backup(valid);

        for (Case c : INVALID) {
            Path bad = dir.resolve("bad-" + c.name().replace(' ', '-') + ".db");
            Files.copy(valid, bad);
            try (var conn = DriverManager.getConnection("jdbc:sqlite:" + bad); var sql = conn.createStatement()) {
                sql.execute("PRAGMA foreign_keys=OFF");
                sql.execute(c.sql());
            }
            String before = sha256(dir.resolve("library.db"));
            assertThrows(java.io.IOException.class, () -> lib.restore(bad), c.name());
            assertEquals(before, sha256(dir.resolve("library.db")), "database file unchanged: " + c.name());
            Game alpha = lib.get("local:a");
            assertNotNull(alpha, c.name());
            assertEquals(120, alpha.seconds(), c.name());
            assertTrue(alpha.favorite(), c.name());
        }

        assertThrows(java.io.IOException.class, () -> lib.restore(dir.resolve("library.db")), "the live database itself");
        assertThrows(java.io.IOException.class, () -> lib.restore(dir.resolve("missing.db")), "a file that does not exist");
        Path notSqlite = Files.writeString(dir.resolve("text.db"), "hello");
        assertThrows(java.io.IOException.class, () -> lib.restore(notSqlite), "not an SQLite file");
        assertThrows(java.io.IOException.class, () -> lib.backup(dir.resolve("library.db")), "backup over the live database");
        assertEquals(120, lib.get("local:a").seconds());

        lib.restore(valid); // the valid one still restores after all the refusals
        assertEquals(120, lib.get("local:a").seconds());
    }
}
