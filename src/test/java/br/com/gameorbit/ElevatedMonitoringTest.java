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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An administrator game is invisible to a normal program except by name: Windows will not give GameOrbit its
 * path or start time. Playtime then follows the executable name alone, which the process list shows to every
 * program, and never asks for more privileges. This pins that behaviour, and its limit.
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

    @Test
    void anElevatedGameVisibleOnlyByNameStillCountsPlaytime() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        Path exe = dir.resolve("Admin Game/AdminGame.exe");
        Game g = new Game("local:admin", "Admin Game", "Local", exe.getParent().toString(), exe.toString(), "", true, "", 0, false);
        lib.add(g);
        Playtime t = tracker(lib);
        // Windows hides path and start time of an elevated process from a normal one: only the name is known.
        running.set(List.of(new Playtime.ObservedProcess(4242, Optional.empty(), "", "AdminGame.exe", "", "Toolhelp32", false)));
        step(t, 2);
        step(t, 10);
        step(t, 10);
        assertTrue(t.sessions().containsKey("local:admin"), "tracked by executable name");
        running.set(List.of());
        step(t, 2);
        step(t, 2);
        assertTrue(lib.get("local:admin").seconds() >= 10, "playtime recorded: " + lib.get("local:admin").seconds());
        assertEquals(0, t.sessions().size(), "the session ended when the process disappeared");
    }

    @Test
    void aDifferentProgramWithOtherNameIsNeverMistakenForTheElevatedGame() throws Exception {
        Library lib = new Library(dir.resolve("library2.properties"));
        Path exe = dir.resolve("Admin Game/AdminGame.exe");
        lib.add(new Game("local:admin", "Admin Game", "Local", exe.getParent().toString(), exe.toString(), "", true, "", 0, false));
        Playtime t = tracker(lib);
        running.set(List.of(new Playtime.ObservedProcess(7, Optional.empty(), "", "Notepad.exe", "", "Toolhelp32", false)));
        step(t, 2);
        step(t, 10);
        assertEquals(0, lib.get("local:admin").seconds());
        assertTrue(t.sessions().isEmpty());
    }
}
