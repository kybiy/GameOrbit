package br.com.gameorbit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Properties;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The recovery copy the installer makes before the previous version is removed (synthetic data only;
 * the "sealed" key is a fake value with the DPAPI prefix, so nothing real is ever decrypted or printed).
 */
final class InstallerRecoveryTest {
    @TempDir Path dir;

    private static final String SEALED = Credential.PREFIX + "c3ludGhldGljLXNlYWxlZC12YWx1ZQ==";
    private static final InstallerRecovery.Space PLENTY = d -> Long.MAX_VALUE;

    private static Clock at(int minute) {
        return Clock.fixed(Instant.parse("2026-12-04T12:00:00Z").plusSeconds(60L * minute), ZoneOffset.UTC);
    }

    /** A Beta 1 data folder: user data mixed with the program files that installer put there. */
    private Path beta1DataFolder() throws Exception {
        Path data = Files.createDirectories(dir.resolve("GameOrbit"));
        Library lib = new Library(data.resolve("library.properties"));
        lib.add(new Game("steam:620", "Portal 2", "Steam", "", "", "steam://rungameid/620", true, "", 5400, true));
        lib.add(new Game("minecraft:java", "Minecraft", "Minecraft", "", "", "", true, "", 60, false));
        lib.checkpoint(new Session("s1", "steam:620", 1000, 2800, 1800), 1800);
        lib.settingValue("language", "pt-BR");
        lib.settingValue("cover.steam:620", "custom-cover.png");
        lib.save();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + data.resolve("library.db")); var st = c.createStatement()) {
            st.execute("INSERT OR REPLACE INTO setting VALUES('gridDbKey','" + SEALED + "')");
        }
        Files.createDirectories(data.resolve("cache"));
        Files.write(data.resolve("cache/custom-cover.png"), new byte[]{1, 2, 3});
        Files.createDirectories(data.resolve("backups"));
        Files.writeString(data.resolve("backups/library-20261201.db"), "older backup");
        Files.writeString(data.resolve(".migrated-from-gameshelf"), "migratedAt=2026-11-26T12:00:00Z\n");
        Files.createDirectories(data.resolve("logs"));
        Files.writeString(data.resolve("logs/gameorbit.log"), "log line\n");
        // Program files and runtime state: not user data.
        Files.createDirectories(data.resolve("app"));
        Files.writeString(data.resolve("app/GameOrbit.cfg"), "[Application]");
        Files.createDirectories(data.resolve("runtime/bin"));
        Files.writeString(data.resolve("runtime/bin/java.dll"), "MZ");
        Files.writeString(data.resolve("GameOrbit.exe"), "MZ");
        Files.writeString(data.resolve("instance.lock"), "");
        return data;
    }

    private static String rawSetting(Path db, String name) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db); var st = c.createStatement();
             var r = st.executeQuery("SELECT value FROM setting WHERE name='" + name + "'")) {
            return r.next() ? r.getString(1) : null;
        }
    }

    private static Properties manifest(Path copy) throws Exception {
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(copy.resolve(InstallerRecovery.MANIFEST))) { p.load(in); }
        return p;
    }

    @Test
    void copiesAndVerifiesEveryKindOfUserDataIncludingUncheckpointedWal() throws Exception {
        Path data = beta1DataFolder();
        Path recovery = dir.resolve(InstallerRecovery.RECOVERY_DIR);
        // A connection that keeps writing to the WAL without a checkpoint, as a running app would.
        try (Connection live = DriverManager.getConnection("jdbc:sqlite:" + data.resolve("library.db")); var st = live.createStatement()) {
            st.execute("PRAGMA journal_mode=WAL");
            st.execute("PRAGMA wal_autocheckpoint=0");
            st.executeUpdate("UPDATE game SET seconds=9000 WHERE id='steam:620'");
            st.executeUpdate("INSERT OR REPLACE INTO setting VALUES('accent','#63b7aa')");
            assertTrue(Files.size(data.resolve("library.db-wal")) > 0, "the change is only in the WAL");

            var r = InstallerRecovery.createVerifiedCopy(data, recovery, at(0), PLENTY);
            assertEquals(InstallerRecovery.Status.VERIFIED, r.status(), r.detail());
            Path copy = r.copy();
            assertEquals(recovery, copy.getParent());
            assertTrue(InstallerRecovery.isVerifiedCopy(copy));

            Path copied = copy.resolve(InstallerRecovery.DATA);
            Library restored = new Library(copied.resolve("library.properties"));
            assertEquals(9000, restored.get("steam:620").seconds(), "WAL contents are in the copy");
            assertTrue(restored.get("steam:620").favorite());
            assertNotNull(restored.get("minecraft:java"));
            assertEquals(1, restored.history("steam:620").size());
            assertEquals("#63b7aa", rawSetting(copied.resolve("library.db"), "accent"));
            assertEquals("pt-BR", rawSetting(copied.resolve("library.db"), "language"));
            assertEquals(SEALED, rawSetting(copied.resolve("library.db"), "gridDbKey"), "the key is copied as stored, still sealed");
            assertFalse(Files.exists(copied.resolve("library.db-wal")));

            for (String f : List.of("cache/custom-cover.png", "backups/library-20261201.db", ".migrated-from-gameshelf", "logs/gameorbit.log")) {
                assertArrayEquals(Files.readAllBytes(data.resolve(f)), Files.readAllBytes(copied.resolve(f)), f);
            }
            for (String f : List.of("app", "runtime", "GameOrbit.exe", "instance.lock")) {
                assertFalse(Files.exists(copied.resolve(f)), f + " is not user data");
            }

            Properties m = manifest(copy);
            assertEquals("verified", m.getProperty("status"));
            assertEquals("2", m.getProperty("db.games"));
            assertEquals("1", m.getProperty("db.sessions"));
            assertEquals("ok", m.getProperty("db.integrity"));
            assertEquals("sealed", m.getProperty("db.credential"));
            assertEquals("4", m.getProperty("files"));
            String manifestText = Files.readString(copy.resolve(InstallerRecovery.MANIFEST));
            assertFalse(manifestText.contains(SEALED.substring(Credential.PREFIX.length())), "no credential in the manifest");
            List<String> sums = Files.readAllLines(copy.resolve("files.sha256"));
            assertEquals(4, sums.size());
            assertTrue(sums.stream().anyMatch(l -> l.endsWith("  cache/custom-cover.png")));
        }
        // The source is untouched.
        assertTrue(Files.isRegularFile(data.resolve("GameOrbit.exe")));
        assertEquals(9000, new Library(data.resolve("library.properties")).get("steam:620").seconds());
    }

    @Test
    void aFailedCopyLeavesNothingBehindAndReportsFailure() throws Exception {
        Path data = beta1DataFolder();
        Files.writeString(data.resolve("library.db"), "corrupt-sqlite-bytes");
        Path recovery = dir.resolve(InstallerRecovery.RECOVERY_DIR);
        var r = InstallerRecovery.createVerifiedCopy(data, recovery, at(0), PLENTY);
        assertEquals(InstallerRecovery.Status.FAILED, r.status());
        assertNull(r.copy());
        try (Stream<Path> s = Files.list(recovery)) { assertEquals(0, s.count(), "the partial copy is deleted"); }
        assertTrue(Files.isRegularFile(data.resolve("library.db")), "the data folder is never changed");

        // Same through the installer entry point: exit code 1 makes the MSI roll back.
        assertEquals(1, InstallerRecovery.runCopy(List.of(InstallerRecovery.COPY_FLAG, "--localappdata", dir.toString())));
    }

    @Test
    void notEnoughSpaceOrARecoveryFolderInsideTheDataFolderFailsBeforeCopying() throws Exception {
        Path data = beta1DataFolder();
        Path recovery = dir.resolve(InstallerRecovery.RECOVERY_DIR);
        var full = InstallerRecovery.createVerifiedCopy(data, recovery, at(0), d -> 1024);
        assertEquals(InstallerRecovery.Status.FAILED, full.status());
        try (Stream<Path> s = Files.list(recovery)) { assertEquals(0, s.count()); }

        var inside = InstallerRecovery.createVerifiedCopy(data, data.resolve("recovery"), at(0), PLENTY);
        assertEquals(InstallerRecovery.Status.FAILED, inside.status());
        assertFalse(Files.exists(data.resolve("recovery")));
    }

    @Test
    void cleanInstallOrAFolderWithOnlyProgramFilesHasNothingToCopy() throws Exception {
        Path recovery = dir.resolve(InstallerRecovery.RECOVERY_DIR);
        assertEquals(InstallerRecovery.Status.NOTHING_TO_COPY,
                InstallerRecovery.createVerifiedCopy(dir.resolve("GameOrbit"), recovery, at(0), PLENTY).status());
        assertEquals(0, InstallerRecovery.runCopy(List.of(InstallerRecovery.COPY_FLAG, "--localappdata", dir.toString())));

        Path data = Files.createDirectories(dir.resolve("GameOrbit"));
        Files.createDirectories(data.resolve("runtime"));
        Files.writeString(data.resolve("GameOrbit.exe"), "MZ");
        assertEquals(InstallerRecovery.Status.NOTHING_TO_COPY,
                InstallerRecovery.createVerifiedCopy(data, recovery, at(0), PLENTY).status());
        assertFalse(Files.exists(recovery));
    }

    @Test
    void keepsTheNewestVerifiedCopiesAndNeverDeletesUnverifiedFolders() throws Exception {
        Path data = beta1DataFolder();
        Path recovery = Files.createDirectories(dir.resolve(InstallerRecovery.RECOVERY_DIR));
        Path foreign = Files.createDirectories(recovery.resolve("00000000-manual"));
        Files.writeString(foreign.resolve("note.txt"), "kept");
        Path newest = null;
        for (int i = 0; i < InstallerRecovery.KEEP + 2; i++) {
            var r = InstallerRecovery.createVerifiedCopy(data, recovery, at(i), PLENTY);
            assertEquals(InstallerRecovery.Status.VERIFIED, r.status(), r.detail());
            newest = r.copy();
        }
        List<Path> verified = InstallerRecovery.verifiedCopies(recovery);
        assertEquals(InstallerRecovery.KEEP, verified.size());
        assertEquals(newest, verified.get(0));
        assertTrue(verified.get(InstallerRecovery.KEEP - 1).getFileName().toString().startsWith("20261204-1202"));
        assertTrue(Files.isRegularFile(foreign.resolve("note.txt")), "folders that are not verified copies are never deleted");
    }

    @Test
    void afterTheUpgradeOnlyTheOldProgramFilesLeaveTheDataFolder() throws Exception {
        Path data = beta1DataFolder();
        Files.writeString(data.resolve("runtime/release"), "JAVA_VERSION=\"21\"");
        Path programs = Files.createDirectories(dir.resolve("Programs").resolve("GameOrbit"));

        // Entries with those names that are not program content are never removed.
        Files.move(data.resolve("app"), dir.resolve("app-real"));
        Files.move(data.resolve("runtime"), dir.resolve("runtime-real"));
        Files.move(data.resolve("GameOrbit.exe"), dir.resolve("exe-real"));
        Files.createDirectories(data.resolve("app"));
        Files.writeString(data.resolve("app/notes.txt"), "user file");
        Files.createDirectories(data.resolve("runtime"));
        Files.writeString(data.resolve("GameOrbit.exe"), "not an executable");
        assertEquals(List.of(), InstallerRecovery.removeLeftoverProgram(data, programs));
        assertTrue(Files.isRegularFile(data.resolve("app/notes.txt")));
        InstallerRecovery.deleteTree(data.resolve("app"));
        InstallerRecovery.deleteTree(data.resolve("runtime"));
        Files.delete(data.resolve("GameOrbit.exe"));
        Files.move(dir.resolve("app-real"), data.resolve("app"));
        Files.move(dir.resolve("runtime-real"), data.resolve("runtime"));
        Files.move(dir.resolve("exe-real"), data.resolve("GameOrbit.exe"));
        // Running from the data folder itself (or a folder around it): nothing is removed.
        assertEquals(List.of(), InstallerRecovery.removeLeftoverProgram(data, data));
        assertEquals(List.of(), InstallerRecovery.removeLeftoverProgram(data, dir));
        assertEquals(List.of(), InstallerRecovery.removeLeftoverProgram(data, null));

        assertEquals(List.of("GameOrbit.exe", "app", "runtime"), InstallerRecovery.removeLeftoverProgram(data, programs));
        for (String gone : InstallerRecovery.LEFTOVER_PROGRAM) assertFalse(Files.exists(data.resolve(gone)), gone);
        for (String kept : List.of("library.db", "cache/custom-cover.png", "backups/library-20261201.db",
                ".migrated-from-gameshelf", "logs/gameorbit.log", "instance.lock")) {
            assertTrue(Files.exists(data.resolve(kept)), kept + " is user data or app state");
        }
        assertEquals(SEALED, rawSetting(data.resolve("library.db"), "gridDbKey"));
        assertEquals(List.of(), InstallerRecovery.removeLeftoverProgram(data, programs), "nothing left to remove");
    }

    @Test
    void theOnlyVerifiedCopyIsNeverDeletedByALaterFailedOrUnverifiedAttempt() throws Exception {
        Path data = beta1DataFolder();
        Path recovery = dir.resolve(InstallerRecovery.RECOVERY_DIR);
        var first = InstallerRecovery.createVerifiedCopy(data, recovery, at(0), PLENTY);
        assertEquals(InstallerRecovery.Status.VERIFIED, first.status(), first.detail());
        // Unverified leftovers (no manifest) never count toward the limit.
        for (int i = 1; i <= InstallerRecovery.KEEP + 1; i++) Files.createDirectories(recovery.resolve("20261204-13000" + i + "-partial").resolve("data"));

        Files.writeString(data.resolve("library.db"), "corrupt-sqlite-bytes");
        assertEquals(InstallerRecovery.Status.FAILED, InstallerRecovery.createVerifiedCopy(data, recovery, at(5), PLENTY).status());
        assertEquals(InstallerRecovery.Status.FAILED, InstallerRecovery.createVerifiedCopy(data, recovery, at(6), d -> 0).status());
        assertEquals(List.of(first.copy()), InstallerRecovery.verifiedCopies(recovery));
        assertEquals(SEALED, rawSetting(first.copy().resolve(InstallerRecovery.DATA).resolve("library.db"), "gridDbKey"));
    }

    @Test
    void onlyTheInstalledAppFinishesTheRemovalAtItsNextStart() throws Exception {
        Path data = beta1DataFolder();   // dir/GameOrbit, as %LOCALAPPDATA%/GameOrbit
        Files.writeString(data.resolve("runtime/release"), "JAVA_VERSION=\"21\"");
        Path portable = Files.createDirectories(dir.resolve("Downloads").resolve("GameOrbit")).resolve("GameOrbit.exe");
        assertEquals(List.of(), InstallerRecovery.finishLeftoverRemoval(dir, portable), "a portable copy removes nothing");
        assertEquals(List.of(), InstallerRecovery.finishLeftoverRemoval(dir, data.resolve("GameOrbit.exe")), "Beta 1 itself removes nothing");
        assertEquals(List.of(), InstallerRecovery.finishLeftoverRemoval(dir, null));
        assertTrue(Files.exists(data.resolve("runtime")));

        Path installed = Files.createDirectories(dir.resolve("Programs").resolve("GameOrbit")).resolve("GameOrbit.exe");
        assertEquals(List.of("GameOrbit.exe", "app", "runtime"), InstallerRecovery.finishLeftoverRemoval(dir, installed));
        assertTrue(Files.isRegularFile(data.resolve("library.db")));
        assertEquals(SEALED, rawSetting(data.resolve("library.db"), "gridDbKey"));
    }

    @Test
    void whatARunningBeta1LeavesBehindIsStillRecognizedAndRemovedLater() throws Exception {
        // Observed in the real upgrade with Beta 1 running: the uninstall removed the unlocked files
        // (GameOrbit.cfg, runtime\release) and left the locked jars, runtime files and launcher.
        Path data = beta1DataFolder();
        Files.delete(data.resolve("app/GameOrbit.cfg"));
        Files.createDirectories(data.resolve("app/lib"));
        Files.writeString(data.resolve("app/lib/sqlite-jdbc.jar"), "PK");
        Files.createDirectories(data.resolve("runtime/lib"));
        Files.writeString(data.resolve("runtime/lib/modules"), "jimage");
        Path programs = Files.createDirectories(dir.resolve("Programs").resolve("GameOrbit"));

        assertEquals(List.of("GameOrbit.exe", "app", "runtime"), InstallerRecovery.removeLeftoverProgram(data, programs));
        assertTrue(Files.isRegularFile(data.resolve("library.db")));
        assertTrue(Files.isRegularFile(data.resolve("cache/custom-cover.png")));

        // A removal interrupted halfway (only the launcher left) is finished on a later run.
        Files.writeString(data.resolve("GameOrbit.exe"), "MZ-launcher");
        assertEquals(List.of("GameOrbit.exe"), InstallerRecovery.removeLeftoverProgram(data, programs));
    }
}
