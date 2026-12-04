package br.com.gameorbit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Beta 3 playtime regression checks (investigation of a "missing" Deadlock session, 2026-12-04).
 * Synthetic data only: no real game, process or database is touched.
 */
final class PlaytimeRegressionTest {
    @TempDir Path dir;

    private static final Instant BOOT = Instant.ofEpochSecond(1_950_000_000L);
    private static final String DEADLOCK_DIR = "C:\\Program Files (x86)\\Steam\\steamapps\\common\\Deadlock";

    private static Playtime.ObservedProcess proc(long pid, String path) {
        return new Playtime.ObservedProcess(pid, Optional.of(BOOT.minusSeconds(30)), path,
                path.substring(path.replace('\\', '/').lastIndexOf('/') + 1), "", "ProcessHandle", true);
    }

    private static Game deadlock() {
        return new Game("steam:1422450", "Deadlock", "Steam", DEADLOCK_DIR, "", "steam://rungameid/1422450", true, "", 0, false);
    }

    @Test
    void deadlockGameBinaryIsIdentifiedUnderItsSteamFolder() {
        Game g = deadlock();
        assertTrue(ProcessMatcher.matches(g, DEADLOCK_DIR + "\\game\\bin\\win64\\deadlock.exe"),
                "Deadlock's real binary lives two levels below the install folder");
        assertFalse(ProcessMatcher.matches(g, "C:\\Program Files (x86)\\Steam\\steamapps\\common\\DeadlockServer\\deadlock.exe"),
                "a sibling folder with the same prefix is not Deadlock");
        assertFalse(ProcessMatcher.matches(g, "C:\\Program Files (x86)\\Steam\\steam.exe"), "Steam itself is not the game");
    }

    @Test
    void deadlockSessionIsCreatedCheckpointedAndSurvivesARestart() throws Exception {
        Path props = dir.resolve("library.properties");
        Library lib = new Library(props);
        lib.add(deadlock());
        AtomicLong wall = new AtomicLong(BOOT.getEpochSecond()), mono = new AtomicLong();
        AtomicReference<List<Playtime.ObservedProcess>> running = new AtomicReference<>(List.of());
        Clock clock = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochSecond(wall.get()); }
        };
        Playtime tracker = new Playtime(lib, clock, mono::get, running::get, true);

        running.set(List.of(proc(4242, DEADLOCK_DIR + "\\game\\bin\\win64\\deadlock.exe")));
        tracker.poll();
        assertTrue(tracker.sessions().containsKey("steam:1422450"), "session starts on the first scan");
        for (int i = 0; i < 30; i++) { // one minute of 2 s scans
            wall.addAndGet(2);
            mono.addAndGet(2_000_000_000L);
            tracker.poll();
        }
        assertEquals(60, lib.get("steam:1422450").seconds(), "time is credited while the game runs");
        lib.save();
        Library midSession = new Library(props);
        assertEquals(60, midSession.get("steam:1422450").seconds(), "periodic save keeps time already played");

        running.set(List.of());
        wall.addAndGet(2);
        mono.addAndGet(2_000_000_000L);
        tracker.poll();
        assertTrue(tracker.sessions().isEmpty(), "session ends with the process");
        lib.save();

        Library restarted = new Library(props);
        assertEquals(1, restarted.history("steam:1422450").size(), "one session, not fragments");
        assertEquals(lib.get("steam:1422450").seconds(), restarted.get("steam:1422450").seconds());
        assertEquals(restarted.get("steam:1422450").seconds(), restarted.history("steam:1422450").getFirst().seconds(),
                "total and session agree");
    }

    @Test
    void installedAndPortableCopiesShareOneDataFolder() {
        String local = "C:\\Users\\Someone\\AppData\\Local";
        assertEquals(Path.of(local, "GameOrbit"), GameOrbitApp.dataDirectory(local, "C:\\Users\\Someone"),
                "the folder depends on the profile, not on where GameOrbit.exe runs from");
        assertEquals(Path.of("C:\\Users\\Someone", ".gameorbit"), GameOrbitApp.dataDirectory(null, "C:\\Users\\Someone"));
    }
}
