package br.com.gameorbit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** Retention of automatic backups: only verified pre-restore copies beyond the newest five go. */
class BackupsTest {
    @TempDir Path dir;

    private Library library() throws IOException {
        return new Library(dir.resolve("library.properties"), new StorageReliabilityTest.FakeCodec());
    }

    /** An SQLite file with the GameOrbit tables and the given application_id. */
    private Path sqlite(String name, int applicationId, boolean gameOrbitTables, long modifiedMillis) throws Exception {
        Path file = dir.resolve(name);
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + file); var sql = c.createStatement()) {
            if (gameOrbitTables) {
                sql.execute("CREATE TABLE game(id TEXT)");
                sql.execute("CREATE TABLE session(id TEXT)");
                sql.execute("CREATE TABLE setting(name TEXT, value TEXT)");
            } else {
                sql.execute("CREATE TABLE notes(x TEXT)");
            }
            if (applicationId != 0) sql.execute("PRAGMA application_id=" + applicationId);
        }
        Files.setLastModifiedTime(file, FileTime.fromMillis(modifiedMillis));
        return file;
    }

    private static String beforeRestore() { return "before-restore-" + UUID.randomUUID() + ".db"; }

    @Test
    void classifiesByNameAndContentAndPreservesAnythingUncertain() throws Exception {
        Path marked = sqlite(beforeRestore(), Backups.ROUTINE_MARK, true, 1_000);
        Path legacy = sqlite(beforeRestore(), 0, true, 2_000);                     // made by Alpha 4
        Path foreignContent = sqlite(beforeRestore(), 0, false, 3_000);            // right name, not ours
        Path otherApp = sqlite(beforeRestore(), 0x12345678, true, 4_000);          // another application_id
        Path notSqlite = Files.writeString(dir.resolve(beforeRestore()), "not a database");
        Path looseName = sqlite("before-restore-old.db", Backups.ROUTINE_MARK, true, 5_000);
        Path manual = sqlite("gameorbit-backup.db", Backups.ROUTINE_MARK, true, 6_000);
        Path migration = sqlite("library-before-schema-v2-from-v1-20261130-101010-abcd1234.db", 0, true, 7_000);
        Path recovery = sqlite("failed-restore-" + UUID.randomUUID() + ".db", Backups.RECOVERY_MARK, true, 8_000);

        assertEquals(Backups.Kind.ROUTINE, Backups.classify(marked));
        assertEquals(Backups.Kind.ROUTINE, Backups.classify(legacy));
        assertEquals(Backups.Kind.OTHER, Backups.classify(foreignContent));
        assertEquals(Backups.Kind.OTHER, Backups.classify(otherApp));
        assertEquals(Backups.Kind.OTHER, Backups.classify(notSqlite));
        assertEquals(Backups.Kind.OTHER, Backups.classify(looseName), "Generic names are never enough");
        assertEquals(Backups.Kind.OTHER, Backups.classify(manual), "Manual copies are never routine");
        assertEquals(Backups.Kind.MIGRATION, Backups.classify(migration));
        assertEquals(Backups.Kind.RECOVERY, Backups.classify(recovery));
    }

    @Test
    void pruneKeepsTheFiveNewestRoutineCopiesAndNothingElseIsTouched() throws Exception {
        Library lib = library();
        lib.save();
        Path live = dir.resolve("library.db");
        byte[] liveBefore = Files.readAllBytes(live);
        Path wal = Files.writeString(dir.resolve("library.db-wal"), "wal");

        List<Path> routine = new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) routine.add(sqlite(beforeRestore(), Backups.ROUTINE_MARK, true, 10_000L * (i + 1)));
        Path migration = sqlite("library-before-schema-v2-from-v1-20261130-101010-abcd1234.db", 0, true, 1);
        Path recovery = sqlite("failed-restore-" + UUID.randomUUID() + ".db", Backups.RECOVERY_MARK, true, 1);
        Path manual = sqlite("gameorbit-backup.db", 0, true, 1);
        Path unknown = Files.writeString(dir.resolve("notes.txt"), "keep");
        Path folder = Files.createDirectory(dir.resolve(beforeRestore()));

        Backups.Summary before = lib.backups();
        assertEquals(8, before.count(Backups.Kind.ROUTINE));
        assertEquals(3, before.removable().size());
        assertEquals(1, before.count(Backups.Kind.MIGRATION));
        assertEquals(1, before.count(Backups.Kind.RECOVERY));
        assertEquals(1, before.count(Backups.Kind.OTHER), "manual copy listed; folders and non-.db files are not");
        assertTrue(before.entries().stream().noneMatch(e -> e.path().equals(live)));

        Backups.Cleanup result = lib.pruneBackups();
        assertEquals(3, result.removed());
        assertEquals(0, result.failed());
        for (int i = 0; i < 3; i++) assertFalse(Files.exists(routine.get(i)), "oldest removed: " + i);
        for (int i = 3; i < 8; i++) assertTrue(Files.exists(routine.get(i)), "newest kept: " + i);
        for (Path p : List.of(migration, recovery, manual, unknown, folder, wal, live)) assertTrue(Files.exists(p), p.toString());
        assertArrayEquals(liveBefore, Files.readAllBytes(live), "live database untouched");

        assertEquals(0, lib.pruneBackups().removed(), "idempotent");
    }

    @Test
    void restoreMarksItsSafetyCopyAndRetentionRunsOnlyAfterItFinished() throws Exception {
        Library lib = library();
        lib.save();
        Path source = dir.resolve("gameorbit-backup.db");
        lib.backup(source);
        assertEquals(0, Backups.applicationId(source), "manual copies carry no mark");
        for (int i = 0; i < 6; i++) sqlite(beforeRestore(), Backups.ROUTINE_MARK, true, 1_000L + i);

        // During the swap the old copies are all still there: no cleanup runs inside a restore.
        lib.beforeRestoreSwap = () -> assertDoesNotThrow(() -> assertEquals(7, countRoutine()));
        Path safety = new Playtime(lib).restore(source);

        assertEquals(Backups.ROUTINE_MARK, Backups.applicationId(safety));
        assertEquals(Backups.Kind.ROUTINE, Backups.classify(safety));
        assertTrue(Files.exists(safety), "the copy made by this restore is the newest and is kept");
        assertEquals(Backups.KEEP_ROUTINE, countRoutine(), "retention applied after the restore");
        assertTrue(Files.exists(source), "the manual backup that was restored is kept");
    }

    private long countRoutine() throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(p -> Backups.classify(p) == Backups.Kind.ROUTINE).count();
        }
    }
}
