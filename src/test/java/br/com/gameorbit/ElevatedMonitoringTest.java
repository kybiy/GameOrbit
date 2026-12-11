package br.com.gameorbit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Windows may hide an elevated process's path from a normal program. A process known only by its name is credited
 * to a game only when GameOrbit itself launched that game as administrator and the process is the new one; otherwise
 * it is reported as unverified and earns no playtime. Synthetic process lists only.
 */
final class ElevatedMonitoringTest {
    @TempDir Path dir;
    private static final Instant BOOT = Instant.ofEpochSecond(1_950_000_000L);

    private final AtomicLong wall = new AtomicLong(BOOT.getEpochSecond()), mono = new AtomicLong();
    private final AtomicReference<List<Playtime.ObservedProcess>> running = new AtomicReference<>(List.of());

    private Playtime tracker(Library lib) {
        Clock clock = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochSecond(wall.get()); }
        };
        return new Playtime(lib, clock, mono::get, running::get, true);
    }

    private void step(Playtime t, int seconds) {
        wall.addAndGet(seconds);
        mono.addAndGet(seconds * 1_000_000_000L);
        t.poll();
    }

    private static Playtime.ObservedProcess nameOnly(long pid, String name) {
        return new Playtime.ObservedProcess(pid, Optional.empty(), "", name, "", "Toolhelp32", false);
    }

    private static Playtime.ObservedProcess withPath(long pid, String path, Instant start) {
        return new Playtime.ObservedProcess(pid, Optional.of(start), path, path.substring(path.lastIndexOf('\\') + 1), "", "ProcessHandle", true);
    }

    private Game game(Library lib, String id, String folder, String exe) {
        Path e = dir.resolve(folder).resolve(exe);
        Game g = new Game(id, id, "Local", e.getParent().toString(), e.toString(), "", true, "", 0, false);
        lib.add(g);
        return g;
    }

    private void runFor(Playtime t, int steps) {
        for (int i = 0; i < steps; i++) step(t, 10);
    }

    @Test
    void aNameOnlyProcessThatGameOrbitDidNotLaunchAsAdministratorIsNeverCounted() throws Exception {
        Library lib = new Library(dir.resolve("a.properties"));
        game(lib, "local:admin", "Admin Game", "AdminGame.exe");
        Playtime t = tracker(lib);
        running.set(List.of(nameOnly(4242, "AdminGame.exe")));
        runFor(t, 4);
        assertEquals(0, lib.get("local:admin").seconds());
        assertTrue(t.sessions().isEmpty());
        assertEquals(1, t.lastUnverified());
        assertTrue(t.lastInspections().stream().anyMatch(i -> i.status().equals("UNVERIFIED") && i.associatedGameId().equals("local:admin")),
                "a clear status explains why nothing is counted");
    }

    @Test
    void anAdministratorLaunchByGameOrbitMakesTheNewProcessVerifiable() throws Exception {
        Library lib = new Library(dir.resolve("b.properties"));
        Game g = game(lib, "local:admin", "Admin Game", "AdminGame.exe");
        Playtime t = tracker(lib);
        step(t, 2);
        t.expectElevatedLaunch(g);
        running.set(List.of(nameOnly(4242, "AdminGame.exe")));
        runFor(t, 4);
        assertTrue(t.sessions().containsKey("local:admin"));
        running.set(List.of());
        runFor(t, 2);
        assertTrue(lib.get("local:admin").seconds() >= 20, "counted: " + lib.get("local:admin").seconds());
        assertEquals(0, t.sessions().size());
    }

    @Test
    void aProcessAlreadyRunningBeforeTheLaunchIsNotTheLaunchedGame() throws Exception {
        Library lib = new Library(dir.resolve("c.properties"));
        Game g = game(lib, "local:admin", "Admin Game", "AdminGame.exe");
        Playtime t = tracker(lib);
        running.set(List.of(nameOnly(100, "AdminGame.exe"))); // an unrelated copy of the same filename, already running
        step(t, 2);
        t.expectElevatedLaunch(g);
        runFor(t, 4);
        assertEquals(0, lib.get("local:admin").seconds(), "the older same-named process is not credited");
        assertEquals(1, t.lastUnverified());
    }

    @Test
    void twoNewProcessesWithTheSameNameAreAmbiguousAndNeitherIsCounted() throws Exception {
        Library lib = new Library(dir.resolve("d.properties"));
        Game g = game(lib, "local:admin", "Admin Game", "AdminGame.exe");
        Playtime t = tracker(lib);
        step(t, 2);
        t.expectElevatedLaunch(g);
        running.set(List.of(nameOnly(200, "AdminGame.exe"), nameOnly(201, "AdminGame.exe")));
        runFor(t, 4);
        assertEquals(0, lib.get("local:admin").seconds());
    }

    @Test
    void theLaunchClaimExpiresAndIsUsedUpByTheFirstMatch() throws Exception {
        Library lib = new Library(dir.resolve("e.properties"));
        Game g = game(lib, "local:admin", "Admin Game", "AdminGame.exe");
        Playtime t = tracker(lib);
        step(t, 2);
        t.expectElevatedLaunch(g);
        step(t, (int) Playtime.ELEVATED_CLAIM_WINDOW.toSeconds() + 5); // the game never appeared in time
        running.set(List.of(nameOnly(300, "AdminGame.exe")));
        runFor(t, 3);
        assertEquals(0, lib.get("local:admin").seconds(), "an expired claim verifies nothing");
    }

    @Test
    void aReusedPidIsNeverCreditedToTheEndedSession() throws Exception {
        Library lib = new Library(dir.resolve("f.properties"));
        Game g = game(lib, "local:admin", "Admin Game", "AdminGame.exe");
        Playtime t = tracker(lib);
        step(t, 2);
        t.expectElevatedLaunch(g);
        running.set(List.of(nameOnly(500, "AdminGame.exe")));
        runFor(t, 3);
        long earned = lib.get("local:admin").seconds();
        assertTrue(earned > 0);
        running.set(List.of());
        runFor(t, 2); // the session ends
        running.set(List.of(nameOnly(500, "AdminGame.exe"))); // Windows hands the same PID to another program of the same name
        runFor(t, 5);
        assertEquals(earned, lib.get("local:admin").seconds(), "time did not keep growing for a different process");
        assertTrue(t.lastUnverified() >= 1);
    }

    @Test
    void twoGamesLaunchedAsAdministratorAtTheSameTimeAreTrackedIndependently() throws Exception {
        Library lib = new Library(dir.resolve("g.properties"));
        Game a = game(lib, "local:a", "A", "A.exe");
        Game b = game(lib, "local:b", "B", "B.exe");
        Playtime t = tracker(lib);
        step(t, 2);
        t.expectElevatedLaunch(a);
        t.expectElevatedLaunch(b);
        running.set(List.of(nameOnly(1, "A.exe"), nameOnly(2, "B.exe"), nameOnly(3, "Notepad.exe")));
        runFor(t, 4);
        assertTrue(lib.get("local:a").seconds() > 0 && lib.get("local:b").seconds() > 0);
        assertEquals(2, t.sessions().size());
    }

    @Test
    void sameFilenameInAnotherFolderIsNotMistakenForTheGameWhenThePathIsKnown() throws Exception {
        Library lib = new Library(dir.resolve("h.properties"));
        game(lib, "local:real", "Real", "game.exe");
        Playtime t = tracker(lib);
        Instant start = BOOT.minusSeconds(60);
        running.set(List.of(withPath(10, dir.resolve("Other Place").resolve("game.exe").toString().replace('/', '\\'), start)));
        runFor(t, 4);
        assertEquals(0, lib.get("local:real").seconds(), "a verified path in another folder is a different program");
    }

    /** Beta 4 behaviour kept: a launcher-managed game is credited by its unique name even when the path is hidden. */
    @Test
    void aLauncherManagedGameWithAHiddenPathIsStillCreditedAsInBeta4() throws Exception {
        Library lib = new Library(dir.resolve("k.properties"));
        Path e = dir.resolve("Steam/steamapps/common/Protected/protected.exe");
        lib.add(new Game("steam:123", "Protected", "Steam", e.getParent().toString(), e.toString(), "steam://rungameid/123", true, "", 0, false));
        Playtime t = tracker(lib);
        running.set(List.of(nameOnly(77, "protected.exe")));
        runFor(t, 4);
        assertTrue(lib.get("steam:123").seconds() >= 20, "credited: " + lib.get("steam:123").seconds());
        assertEquals(0, t.lastUnverified());
    }

    @Test
    void ordinaryGamesWithAReadablePathAreUnaffected() throws Exception {
        Library lib = new Library(dir.resolve("i.properties"));
        Game g = game(lib, "local:ok", "Ok Game", "ok.exe");
        Playtime t = tracker(lib);
        running.set(List.of(withPath(11, g.executable(), BOOT.minusSeconds(60))));
        runFor(t, 4);
        assertTrue(lib.get("local:ok").seconds() >= 20);
        assertEquals(0, t.lastUnverified());
    }

    @Test
    void aSessionContinuesWhenThePathBecomesUnreadableForTheSameProcess() throws Exception {
        Library lib = new Library(dir.resolve("j.properties"));
        Game g = game(lib, "local:ok", "Ok Game", "ok.exe");
        Playtime t = tracker(lib);
        Instant start = BOOT.minusSeconds(60);
        running.set(List.of(withPath(12, g.executable(), start)));
        runFor(t, 2);
        running.set(List.of(new Playtime.ObservedProcess(12, Optional.of(start), "", "ok.exe", "", "Toolhelp32", false)));
        runFor(t, 3);
        assertTrue(lib.get("local:ok").seconds() >= 40, "verified earlier, same PID and start: kept: " + lib.get("local:ok").seconds());
    }
}
