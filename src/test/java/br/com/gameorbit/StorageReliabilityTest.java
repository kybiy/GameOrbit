package br.com.gameorbit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** ETAPA 2: credential isolation, versioned migrations, non-blocking restore and startup lock order. All data is temporary. */
final class StorageReliabilityTest {
    @TempDir Path dir;

    @AfterEach void resetHooks() { GameDatabase.migrationFault = v -> {}; }

    /** Deterministic stand-in for DPAPI: sealed values carry the real prefix but are not plaintext. */
    static final class FakeCodec implements Credential.Codec {
        volatile boolean protectFails, unlockFails;
        int protectCalls;
        @Override public String protect(String plain) throws IOException {
            protectCalls++;
            if (plain.isEmpty()) return "";
            if (protectFails) throw new IOException("DPAPI unavailable (simulated)");
            return Credential.PREFIX + Base64.getEncoder().encodeToString(new StringBuilder(plain).reverse().toString().getBytes(StandardCharsets.UTF_8));
        }
        @Override public String unlock(String sealed) {
            if (unlockFails) return null;
            return new StringBuilder(new String(Base64.getDecoder().decode(sealed.substring(Credential.PREFIX.length())), StandardCharsets.UTF_8)).reverse().toString();
        }
    }

    private Path legacy() { return dir.resolve("library.properties"); }
    private Path db() { return dir.resolve("library.db"); }

    private String storedKey() throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + db()); var st = c.createStatement();
             var r = st.executeQuery("SELECT value FROM setting WHERE name='gridDbKey'")) {
            return r.next() ? r.getString(1) : null;
        }
    }

    private void sql(String statement) throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + db()); var st = c.createStatement()) { st.execute(statement); }
    }

    private long count(String query) throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + db()); var st = c.createStatement(); var r = st.executeQuery(query)) {
            r.next();
            return r.getLong(1);
        }
    }

    private static String sha256(Path file) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    }

    // ---- DPAPI isolation -------------------------------------------------------------------

    @Test void protectFailureNeverBlocksHoursAndKeepsStoredKey() throws Exception {
        FakeCodec codec = new FakeCodec();
        Library lib = new Library(legacy(), codec);
        Game game = new Game("local:g", "G", "Local", "", "G.exe", "", true, "", 100, false);
        lib.add(game);
        lib.settingValue("gridDbKey", "first-key");
        lib.save();
        String sealedFirst = storedKey();
        assertTrue(sealedFirst.startsWith(Credential.PREFIX) && !sealedFirst.contains("first-key"));

        codec.protectFails = true;
        lib.settingValue("gridDbKey", "second-key");
        lib.checkpoint(new Session("s1", game.id(), 10, 70, 60), 60);
        lib.favorite(game.id());
        lib.settingValue("accent", "#123456");
        assertDoesNotThrow(lib::save, "A DPAPI failure must not cancel the transaction");
        long version = lib.credentialStatusVersion();
        assertEquals(Credential.Status.PROTECT_FAILED, lib.credentialStatus());
        for (int i = 0; i < 3; i++) lib.save(); // periodic saves retry silently
        assertEquals(version, lib.credentialStatusVersion(), "Notified once, not every 5 s");
        assertEquals(sealedFirst, storedKey(), "Valid stored credential never overwritten, no plaintext fallback");
        assertEquals("second-key", lib.setting("gridDbKey", ""), "New key kept in memory only");

        Library reopened = new Library(legacy(), new FakeCodec());
        assertEquals(160, reopened.get(game.id()).seconds());
        assertTrue(reopened.get(game.id()).favorite());
        assertEquals(1, reopened.history(game.id()).size());
        assertEquals("#123456", reopened.setting("accent", ""));
        assertEquals("first-key", reopened.setting("gridDbKey", ""));

        codec.protectFails = false; // DPAPI recovers: the pending key is sealed on the next save
        lib.save();
        assertEquals(Credential.Status.OK, lib.credentialStatus());
        assertEquals("second-key", new FakeCodec().unlock(storedKey()));
    }

    @Test void unlockFailureStillOpensAndNeverOverwritesTheSealedKey() throws Exception {
        FakeCodec codec = new FakeCodec();
        Library lib = new Library(legacy(), codec);
        lib.add(new Game("local:g", "G", "Local", "", "G.exe", "", true, "", 5, false));
        lib.settingValue("gridDbKey", "secret");
        lib.save();
        String sealed = storedKey();

        FakeCodec broken = new FakeCodec();
        broken.unlockFails = true;
        Library opened = assertDoesNotThrow(() -> new Library(legacy(), broken));
        assertEquals(Credential.Status.UNLOCK_FAILED, opened.credentialStatus());
        assertEquals(1, opened.credentialStatusVersion());
        assertEquals("", opened.setting("gridDbKey", ""));
        opened.checkpoint(new Session("s", "local:g", 1, 11, 10), 10);
        opened.settingValue("gridDbKey", ""); // unchanged in memory: nothing to write
        opened.save();
        assertEquals(sealed, storedKey());
        assertEquals(15, new Library(legacy(), codec).get("local:g").seconds());
    }

    @Test void legacyPlaintextKeyIsSealedInPlaceOrKeptWithoutNewCopies() throws Exception {
        new Library(legacy(), new FakeCodec()).save();
        sql("INSERT OR REPLACE INTO setting VALUES('gridDbKey','legacy-plain')");

        FakeCodec failing = new FakeCodec();
        failing.protectFails = true;
        Library lib = assertDoesNotThrow(() -> new Library(legacy(), failing), "App opens even if the key cannot be sealed");
        assertEquals("legacy-plain", lib.setting("gridDbKey", ""));
        assertEquals(Credential.Status.PROTECT_FAILED, lib.credentialStatus());
        lib.add(new Game("local:x", "X", "Local", "", "X.exe", "", true, "", 7, false));
        lib.save();
        assertEquals("legacy-plain", storedKey(), "Existing row untouched");
        assertEquals(1, count("SELECT count(*) FROM setting WHERE value LIKE '%legacy-plain%'"), "No new plaintext copy");
        assertEquals(7, new Library(legacy(), failing).get("local:x").seconds());

        Library sealed = new Library(legacy(), new FakeCodec());
        assertEquals(Credential.Status.OK, sealed.credentialStatus());
        assertTrue(storedKey().startsWith(Credential.PREFIX));
        assertEquals(0, count("SELECT count(*) FROM setting WHERE value LIKE '%legacy-plain%'"));
    }

    // ---- Versioned migrations ---------------------------------------------------------------

    /** Library as written by Alpha 1-3: schema v1, Roblox platform, Wallpaper Engine rows. */
    private void writeAlpha3Library() throws Exception {
        Library lib = new Library(legacy());
        lib.add(new Game("steam:431960", "Wallpaper Engine", "Steam", "", "", "", true, "", 50, false));
        lib.add(new Game("roblox:player", "Roblox", "Local", "", "", "", true, "", 30, false));
        lib.add(new Game("steam:10", "Kept", "Steam", "", "", "", true, "", 999, true));
        lib.checkpoint(new Session("we", "steam:431960", 1, 51, 50), 0);
        lib.checkpoint(new Session("k", "steam:10", 1, 100, 99), 0);
        lib.save();
        sql("UPDATE game SET platform='Roblox' WHERE id='roblox:player'");
        sql("PRAGMA user_version=1");
    }

    @Test void migrationsRunOnceWithBackupAndPreserveData() throws Exception {
        writeAlpha3Library();
        Library lib = new Library(legacy());
        assertEquals("v" + GameDatabase.SCHEMA_VERSION, lib.schemaVersion());
        assertEquals("Local", lib.get("roblox:player").platform());
        assertNull(lib.get("steam:431960"));
        assertTrue(lib.history("steam:431960").isEmpty());
        assertEquals(999, lib.get("steam:10").seconds());
        assertEquals(1, lib.history("steam:10").size());
        Path backup = lib.lastMigrationBackup();
        assertNotNull(backup);
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + backup); var st = c.createStatement();
             var r = st.executeQuery("SELECT count(*) FROM game WHERE id='steam:431960'")) {
            r.next();
            assertEquals(1, r.getLong(1), "Backup holds the data as it was before the migration");
        }

        // Not re-executed: a row the migration would delete survives later starts, and no new backup appears.
        sql("INSERT INTO game VALUES('steam:431960','Wallpaper Engine','Steam','','','',1,'',5,0)");
        long backups;
        try (var files = Files.list(dir)) { backups = files.filter(p -> p.getFileName().toString().startsWith("library-before-schema")).count(); }
        Library again = new Library(legacy());
        assertNotNull(again.get("steam:431960"));
        assertNull(again.lastMigrationBackup());
        try (var files = Files.list(dir)) {
            assertEquals(backups, files.filter(p -> p.getFileName().toString().startsWith("library-before-schema")).count());
        }
    }

    @Test void failedMigrationRollsBackDataAndVersion() throws Exception {
        writeAlpha3Library();
        GameDatabase.migrationFault = v -> { if (v == 2) throw new IllegalStateException("simulated crash in migration v2"); };
        assertThrows(Exception.class, () -> new Library(legacy()));
        assertEquals(1, count("PRAGMA user_version"), "Version not bumped");
        assertEquals(1, count("SELECT count(*) FROM game WHERE id='steam:431960'"), "Data untouched");
        assertEquals(1, count("SELECT count(*) FROM game WHERE platform='Roblox'"));
        GameDatabase.migrationFault = v -> {};
        Library fixed = new Library(legacy());
        assertNull(fixed.get("steam:431960"));
        assertEquals(999, fixed.get("steam:10").seconds());
    }

    @Test void futureSchemaIsRefusedWithoutTouchingTheFile() throws Exception {
        new Library(legacy()).save();
        sql("PRAGMA user_version=" + (GameDatabase.SCHEMA_VERSION + 1));
        String before = sha256(db());
        var error = assertThrows(GameDatabase.UnsupportedSchemaException.class, () -> new Library(legacy()));
        assertEquals(GameDatabase.SCHEMA_VERSION + 1, error.found);
        assertEquals(before, sha256(db()));
    }

    @Test void olderBackupRestoreAppliesMigrationDataSteps() throws Exception {
        writeAlpha3Library();
        Path oldBackup = dir.resolve("old-backup.db");
        Files.copy(db(), oldBackup); // v1 file, as exported by Alpha 3
        Files.delete(db());
        Library fresh = new Library(legacy());
        fresh.restore(oldBackup);
        assertNull(fresh.get("steam:431960"));
        assertEquals("Local", fresh.get("roblox:player").platform());
        assertEquals(999, fresh.get("steam:10").seconds());
        assertEquals(GameDatabase.SCHEMA_VERSION, count("PRAGMA user_version"));
    }

    // ---- Restore without blocking ------------------------------------------------------------

    @Test void restoreKeepsReadersResponsiveAndCarriesTheActiveSession() throws Exception {
        Library lib = new Library(legacy());
        Game game = new Game("local:r", "R", "Local", "", "C:/Games/R.exe", "", true, "", 1000, false);
        lib.add(game);
        lib.save();
        Path backup = dir.resolve("b/library.db");
        Files.createDirectories(backup.getParent());
        lib.backup(backup); // game at 1000 s, no sessions

        AtomicLong wall = new AtomicLong(1_900_000_000L), mono = new AtomicLong();
        Clock clock = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochSecond(wall.get()); }
        };
        var proc = new Playtime.ObservedProcess(77, Optional.of(Instant.ofEpochSecond(1_899_999_000L)),
                game.executable(), "R.exe", "", "ProcessHandle", true);
        AtomicReference<List<Playtime.ObservedProcess>> running = new AtomicReference<>(List.of(proc));
        Playtime tracker = new Playtime(lib, clock, mono::get, running::get, true);
        Runnable step = () -> { wall.addAndGet(2); mono.addAndGet(2_000_000_000L); tracker.poll(); };
        tracker.poll();
        for (int i = 0; i < 5; i++) step.run(); // 10 s played, already saved below
        lib.save();
        String sessionId = lib.history(game.id()).getFirst().id();

        CountDownLatch swapReached = new CountDownLatch(1), release = new CountDownLatch(1);
        lib.beforeRestoreSwap = () -> {
            swapReached.countDown();
            try { release.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        };
        var restore = CompletableFuture.supplyAsync(() -> {
            try { return tracker.restore(backup); } catch (IOException e) { throw new RuntimeException(e); }
        });
        assertTrue(swapReached.await(10, TimeUnit.SECONDS));
        // Database replaced and reloaded, swap pending: UI-side reads must not wait for it.
        assertEquals(1010, CompletableFuture.supplyAsync(() -> lib.get(game.id()).seconds()).get(1, TimeUnit.SECONDS));
        assertEquals(1, CompletableFuture.supplyAsync(() -> lib.snapshot().size()).get(1, TimeUnit.SECONDS));
        assertTrue(CompletableFuture.supplyAsync(tracker::sessions).get(1, TimeUnit.SECONDS).containsKey(game.id()));
        CompletableFuture.runAsync(tracker::poll).get(1, TimeUnit.SECONDS); // paused, returns at once
        var concurrentSave = CompletableFuture.runAsync(() -> { try { lib.save(); } catch (IOException e) { throw new RuntimeException(e); } });
        Thread.sleep(200);
        assertFalse(concurrentSave.isDone(), "A save cannot run between the database swap and the memory swap");
        release.countDown();
        assertTrue(Files.isRegularFile(restore.get(10, TimeUnit.SECONDS)));
        concurrentSave.get(10, TimeUnit.SECONDS);

        // Backup had 1000 s and no sessions; the running session continues with its id and its 10 s.
        assertEquals(1010, lib.get(game.id()).seconds());
        assertEquals(sessionId, lib.history(game.id()).getFirst().id());
        step.run();
        assertEquals(1012, lib.get(game.id()).seconds());
        lib.save();
        Library reopened = new Library(legacy());
        assertEquals(1012, reopened.get(game.id()).seconds());
        assertEquals(1, reopened.history(game.id()).size());
        assertEquals(12, reopened.history(game.id()).getFirst().seconds());
    }

    @Test void failedRestoreLeavesLibraryUntouched() throws Exception {
        Library lib = new Library(legacy());
        lib.add(new Game("local:a", "A", "Local", "", "A.exe", "", true, "", 42, false));
        lib.save();
        Path bad = dir.resolve("bad.db");
        Files.writeString(bad, "not sqlite");
        assertThrows(IOException.class, () -> lib.restore(bad));
        assertEquals(42, lib.get("local:a").seconds());
        assertEquals(42, new Library(legacy()).get("local:a").seconds());
    }

    // ---- Startup lock order ------------------------------------------------------------------

    private Path legacyGameShelf(long seconds) throws Exception {
        Path legacyDir = Files.createDirectories(dir.resolve("GameShelf"));
        Library old = new Library(legacyDir.resolve("library.properties"));
        old.add(new Game("steam:7", "Legacy", "Steam", "", "", "", true, "", seconds, false));
        old.save();
        return legacyDir;
    }

    @Test void secondInstanceSignalsAndOnlyTheOwnerMigrates() throws Exception {
        Path legacyDir = legacyGameShelf(321);
        Path orbit = dir.resolve("GameOrbit");
        Path javaw = Path.of(System.getProperty("java.home"), "bin", "java");
        Process holder = new ProcessBuilder(javaw.toString(), "-cp", System.getProperty("java.class.path"),
                LockHolder.class.getName(), orbit.toString()).redirectErrorStream(true).start();
        try (var out = new BufferedReader(new InputStreamReader(holder.getInputStream()))) {
            assertEquals("locked", out.readLine(), "Child process owns the GameOrbit lock");
            assertNull(InstanceGuard.acquireAndMigrate(legacyDir, orbit), "Second instance does not start");
            assertTrue(Files.exists(orbit.resolve(InstanceGuard.SHOW_REQUEST)), "Running instance asked to show its window");
            assertFalse(Files.exists(orbit.resolve("library.db")), "Second instance never migrates");
        } finally {
            holder.destroyForcibly();
            holder.waitFor(10, TimeUnit.SECONDS);
        }
        // Windows releases the lock of a killed process shortly after it exits; retry for up to 5 s.
        InstanceGuard acquired = null;
        for (int i = 0; i < 50 && acquired == null; i++) {
            Files.deleteIfExists(orbit.resolve(InstanceGuard.SHOW_REQUEST));
            acquired = InstanceGuard.acquireAndMigrate(legacyDir, orbit);
            if (acquired == null) Thread.sleep(100);
        }
        try (InstanceGuard guard = acquired) {
            assertNotNull(guard);
            assertEquals(321, new Library(orbit.resolve("library.properties")).get("steam:7").seconds());
            assertNull(InstanceGuard.tryAcquire(orbit), "Lock held while running");
        }
        try (InstanceGuard again = InstanceGuard.tryAcquire(orbit)) { assertNotNull(again, "Released on close"); }
    }

    @Test void legacyLockIsRespectedAndOurLockIsReleasedOnFailure() throws Exception {
        Path legacyDir = legacyGameShelf(5);
        Path orbit = dir.resolve("GameOrbit");
        try (var channel = FileChannel.open(legacyDir.resolve("instance.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var legacyRunning = channel.lock()) {
            assertThrows(IOException.class, () -> InstanceGuard.acquireAndMigrate(legacyDir, orbit), "GameShelf still running");
            assertFalse(Files.exists(orbit.resolve("library.db")));
        }
        try (InstanceGuard guard = InstanceGuard.tryAcquire(orbit)) { assertNotNull(guard, "Failed startup released the lock"); }
        try (InstanceGuard guard = InstanceGuard.acquireAndMigrate(legacyDir, orbit)) {
            assertNotNull(guard);
            assertEquals(5, new Library(orbit.resolve("library.properties")).get("steam:7").seconds());
        }
    }
}
