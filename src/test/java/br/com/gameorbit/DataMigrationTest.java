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

    private Path legacyWithGame(String id, long seconds) throws Exception {
        Path legacyDir = Files.createDirectories(dir.resolve("GameShelf"));
        Library legacy = new Library(legacyDir.resolve("library.properties"));
        legacy.add(new Game(id, "Legacy Game", "Steam", "", "", "", true, "", seconds, false));
        legacy.save();
        return legacyDir;
    }

    @Test
    void staleGameShelfDataIsNeverImportedAgainAfterGameOrbitDataDisappears() throws Exception {
        Path legacyDir = legacyWithGame("steam:1", 100);
        Path targetDir = dir.resolve("GameOrbit");
        assertEquals(DataMigration.Status.MIGRATED, DataMigration.migrateIfNeeded(legacyDir, targetDir).status());
        assertTrue(Files.isRegularFile(legacyDir.resolve(DataMigration.LEGACY_MIGRATED_MARKER)));

        // Beta 1 installers deleted %LOCALAPPDATA%\GameOrbit; the next start must not bring back the old GameShelf data.
        InstallerRecovery.deleteTree(targetDir);
        Files.createDirectories(targetDir); // the instance lock is created before the migration runs
        DataMigration.Result again = DataMigration.migrateIfNeeded(legacyDir, targetDir);
        assertEquals(DataMigration.Status.STALE_LEGACY_SKIPPED, again.status());
        assertFalse(Files.exists(targetDir.resolve("library.db")));
        assertTrue(Files.isRegularFile(legacyDir.resolve("library.db")), "GameShelf is never deleted");
        try (var logs = Files.walk(targetDir.resolve("logs"))) {
            assertTrue(logs.anyMatch(p -> p.toString().endsWith(".log")), "the skip is logged");
        }
    }

    @Test
    void migrationBackupsFromOlderVersionsAndRecoveryCopiesAlsoCountAsAPreviousMigration() throws Exception {
        Path legacyDir = legacyWithGame("steam:1", 100);
        Path targetDir = dir.resolve("GameOrbit");
        // Versions up to Beta 1 wrote no marker, only the backup folder.
        Files.createDirectories(legacyDir.resolve("backup-before-gameorbit-20261126-120000-abcdef"));
        assertEquals(DataMigration.Status.STALE_LEGACY_SKIPPED, DataMigration.migrateIfNeeded(legacyDir, targetDir).status());

        InstallerRecovery.deleteTree(legacyDir.resolve("backup-before-gameorbit-20261126-120000-abcdef"));
        Path copy = Files.createDirectories(dir.resolve(InstallerRecovery.RECOVERY_DIR).resolve("20261204-120000-abcd1234"));
        Files.createDirectories(copy.resolve(InstallerRecovery.DATA));
        Files.writeString(copy.resolve(InstallerRecovery.MANIFEST), "status=verified\n");
        assertEquals(DataMigration.Status.STALE_LEGACY_SKIPPED, DataMigration.migrateIfNeeded(legacyDir, targetDir).status());

        Files.writeString(copy.resolve(InstallerRecovery.MANIFEST), "status=partial\n");
        assertEquals(DataMigration.Status.MIGRATED, DataMigration.migrateIfNeeded(legacyDir, targetDir).status(),
                "an unverified copy is not evidence");
    }

    @Test
    void aFailedMigrationDoesNotBlockTheNextAttempt() throws Exception {
        Path legacyDir = Files.createDirectories(dir.resolve("GameShelf"));
        Files.writeString(legacyDir.resolve("library.db"), "corrupt-sqlite-bytes");
        Path targetDir = dir.resolve("GameOrbit");
        assertThrows(IOException.class, () -> DataMigration.migrateIfNeeded(legacyDir, targetDir));
        try (var entries = Files.list(legacyDir)) {
            var names = entries.map(p -> p.getFileName().toString()).toList();
            assertTrue(names.stream().anyMatch(n -> n.startsWith(DataMigration.INCOMPLETE_BACKUP_PREFIX)), names.toString());
            assertTrue(names.stream().noneMatch(n -> n.startsWith(DataMigration.BACKUP_PREFIX)), names.toString());
            assertFalse(names.contains(DataMigration.LEGACY_MIGRATED_MARKER));
        }
        assertNull(DataMigration.previousMigrationEvidence(legacyDir, targetDir));
    }
}
