package br.com.gameorbit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.DriverManager;

import static org.junit.jupiter.api.Assertions.*;

final class DataMigrationTest {
    @TempDir Path dir;

    @Test
    void migratesLegacySqliteWalCacheSettingsAndDpapiPreservingBackupAndLegacyFolder() throws Exception {
        Path legacyDir = Files.createDirectories(dir.resolve("GameShelf"));
        Path targetDir = dir.resolve("GameOrbit");

        Library legacyLib = new Library(legacyDir.resolve("library.properties"));
        legacyLib.add(new Game("steam:620", "Portal 2", "Steam", "C:/Steam/Portal 2", "", "steam://rungameid/620", true, "", 5400, true));
        legacyLib.checkpoint(new Session("s1", "steam:620", 1000, 2800, 1800), 1800);
        legacyLib.settingValue("language", "pt-BR");
        legacyLib.settingValue("customSearchDirs", "E:/ExtraGames");
        legacyLib.settingValue("cover.steam:620", "local-cover.png");
        if (com.sun.jna.Platform.isWindows()) {
            legacyLib.settingValue("gridDbKey", "synthetic-dpapi-test-key");
        }
        legacyLib.save();

        // Enable WAL mode and write a fresh row so -wal/-shm are present and must be checkpointed
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + legacyDir.resolve("library.db"));
             var st = c.createStatement()) {
            st.execute("PRAGMA journal_mode=WAL");
            st.executeUpdate("INSERT OR REPLACE INTO setting VALUES('accent','#63b7aa')");
        }

        Path legacyCache = Files.createDirectories(legacyDir.resolve("cache"));
        Files.write(legacyCache.resolve("cover_620.jpg"), new byte[]{1, 2, 3, 4});

        DataMigration.Result res = DataMigration.migrateIfNeeded(legacyDir, targetDir);
        assertEquals(DataMigration.Status.MIGRATED, res.status());
        assertNotNull(res.backupDir());
        assertTrue(Files.isDirectory(res.backupDir()));
        assertTrue(Files.isRegularFile(res.backupDir().resolve("library.db")));

        // Legacy folder is preserved untouched
        assertTrue(Files.isDirectory(legacyDir));
        assertTrue(Files.isRegularFile(legacyDir.resolve("library.db")));

        // Migrated GameOrbit database preserves games, hours, sessions, settings, DPAPI, and cache
        assertTrue(Files.isRegularFile(targetDir.resolve("library.db")));
        assertTrue(Files.isRegularFile(targetDir.resolve("cache/cover_620.jpg")));
        Library migrated = new Library(targetDir.resolve("library.properties"));
        Game portal = migrated.get("steam:620");
        assertNotNull(portal);
        assertEquals(7200, portal.seconds());
        assertTrue(portal.favorite());
        assertEquals(1, migrated.history("steam:620").size());
        assertEquals("#63b7aa", migrated.setting("accent", ""));
        assertEquals("E:/ExtraGames", migrated.setting("customSearchDirs", ""));
        assertEquals("local-cover.png", migrated.setting("cover.steam:620", ""));
        if (com.sun.jna.Platform.isWindows()) {
            assertEquals("synthetic-dpapi-test-key", migrated.setting("gridDbKey", ""));
        }

        // Repeat migration is idempotent and does not overwrite
        DataMigration.Result second = DataMigration.migrateIfNeeded(legacyDir, targetDir);
        assertEquals(DataMigration.Status.ALREADY_EXISTS, second.status());
    }

    @Test
    void doesNotOverwriteExistingGameOrbitDataOnConflict() throws Exception {
        Path legacyDir = Files.createDirectories(dir.resolve("GameShelf"));
        Library legacy = new Library(legacyDir.resolve("library.properties"));
        legacy.add(new Game("steam:1", "Legacy Game", "Steam", "", "", "", true, "", 100, false));
        legacy.save();

        Path targetDir = Files.createDirectories(dir.resolve("GameOrbit"));
        Library existing = new Library(targetDir.resolve("library.properties"));
        existing.add(new Game("steam:2", "New GameOrbit Game", "Steam", "", "", "", true, "", 500, true));
        existing.save();

        DataMigration.Result res = DataMigration.migrateIfNeeded(legacyDir, targetDir);
        assertEquals(DataMigration.Status.ALREADY_EXISTS, res.status());
        Library reopened = new Library(targetDir.resolve("library.properties"));
        assertNull(reopened.get("steam:1"));
        assertNotNull(reopened.get("steam:2"));
        assertEquals(500, reopened.get("steam:2").seconds());
    }

    @Test
    void refusesMigrationWhileLegacyInstanceLockIsActive() throws Exception {
        Path legacyDir = Files.createDirectories(dir.resolve("GameShelf"));
        Library legacy = new Library(legacyDir.resolve("library.properties"));
        legacy.save();
        Path targetDir = dir.resolve("GameOrbit");

        try (FileChannel ch = FileChannel.open(legacyDir.resolve("instance.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             FileLock ignored = ch.tryLock()) {
            assertNotNull(ignored);
            assertThrows(IOException.class, () -> DataMigration.migrateIfNeeded(legacyDir, targetDir));
        }
        assertFalse(Files.exists(targetDir.resolve("library.db")));
    }

    @Test
    void corruptLegacyDatabaseFailsSafelyWithoutLeavingBrokenTarget() throws Exception {
        Path legacyDir = Files.createDirectories(dir.resolve("GameShelf"));
        Files.writeString(legacyDir.resolve("library.db"), "corrupt-sqlite-bytes");
        Path targetDir = dir.resolve("GameOrbit");

        assertThrows(IOException.class, () -> DataMigration.migrateIfNeeded(legacyDir, targetDir));
        assertFalse(Files.exists(targetDir.resolve("library.db")));
    }
}
