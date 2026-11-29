package br.com.gameshelf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** RobloxPlayerBeta.exe alone (home menu / tray) must never count; only a confirmed experience does. */
final class RobloxPlaytimeTest {
    @TempDir Path dir;

    private static final String MENU = "2026-11-29T20:00:36.000Z,0.1,1,6 [FLog::Output] Settings loaded\n";
    private static final String JOIN = "2026-11-29T20:01:00.000Z,1.0,1,6 [FLog::Output] ! Joining game 'x' place 1 at 10.0.0.1\n"
            + "2026-11-29T20:01:00.200Z,1.2,1,7 [FLog::Network] serverId: 10.0.0.1|1\n";
    private static final String DISCONNECT = "2026-11-29T20:05:00.000Z,5.0,1,7 [FLog::Network] Time to disconnect replication data: 0.1\n";
    private static final String LEAVE = "2026-11-29T20:06:00.000Z,6.0,1,6 [FLog::SingleSurfaceApp] leaveUGCGameInternal\n";

    private static void append(Path file, String text) throws Exception {
        Files.writeString(file, text, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    @Test void logStatesCoverMenuTrayExperienceMinimizedTeleportAndExit() throws Exception {
        Path logs = Files.createDirectories(dir.resolve("logs"));
        Instant start = Instant.now().minusSeconds(5);
        RobloxActivity activity = new RobloxActivity(logs);

        assertFalse(activity.inExperience(Optional.of(start)));
        assertEquals(RobloxActivity.State.LOG_UNAVAILABLE, activity.lastState(), "No log: conservative, nothing counted");

        // An older log that ended inside an experience belongs to a previous process.
        Path stale = logs.resolve("0.1_20261128T100000Z_Player_AAAAA_last.log");
        append(stale, JOIN);
        Files.setLastModifiedTime(stale, FileTime.from(start.minusSeconds(3600)));
        assertFalse(activity.inExperience(Optional.of(start)));

        // Home menu or tray: process + fresh log without join markers (window state is irrelevant).
        Path log = logs.resolve("0.1_20261129T200036Z_Player_BBBBB_last.log");
        append(log, MENU);
        assertFalse(activity.inExperience(Optional.of(start)));
        assertEquals(RobloxActivity.State.NO_EXPERIENCE, activity.lastState());

        // Experience joined; it keeps counting while minimized since no exit marker is logged.
        append(log, JOIN);
        assertTrue(activity.inExperience(Optional.of(start)));
        assertTrue(activity.inExperience(Optional.of(start)));

        // Teleport: disconnect immediately followed by a new join stays in experience.
        append(log, DISCONNECT + JOIN);
        assertTrue(activity.inExperience(Optional.of(start)));

        // Leaving to the home menu with the app still open stops counting.
        append(log, LEAVE + DISCONNECT);
        assertFalse(activity.inExperience(Optional.of(start)));

        // An incomplete trailing line is not consumed until it is complete.
        append(log, "2026-11-29T20:07:00.000Z,7.0,1,6 [FLog::Output] ! Joining ga");
        assertFalse(activity.inExperience(Optional.of(start)));
        append(log, "me 'y' place 2\n");
        assertTrue(activity.inExperience(Optional.of(start)));
    }

    @Test void robloxProcessCountsOnlyDuringConfirmedExperience() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        Game roblox = new Game("roblox:player", "Roblox", "Local", "C:\\Users\\u\\AppData\\Local\\Roblox\\Versions",
                "C:\\Users\\u\\AppData\\Local\\Roblox\\Versions\\version-1\\RobloxPlayerBeta.exe", "https://www.roblox.com/games",
                true, "", 500, false);
        lib.add(roblox);
        AtomicLong wall = new AtomicLong(1_800_000_000L);
        AtomicLong mono = new AtomicLong();
        Clock clock = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochSecond(wall.get()); }
        };
        var proc = new Playtime.ObservedProcess(4242, Optional.of(Instant.ofEpochSecond(1_799_999_000L)),
                roblox.executable(), "RobloxPlayerBeta.exe", "", "ProcessHandle", true);
        Playtime tracker = new Playtime(lib, clock, mono::get, () -> List.of(proc), true);
        AtomicBoolean inExperience = new AtomicBoolean(false);
        tracker.robloxGate(p -> inExperience.get());
        Runnable step = () -> { wall.addAndGet(2); mono.addAndGet(2_000_000_000L); tracker.poll(); };

        tracker.poll();
        for (int i = 0; i < 5; i++) step.run();
        assertTrue(tracker.sessions().isEmpty(), "Menu/tray must not show Playing");
        assertEquals(500L, lib.get(roblox.id()).seconds(), "Previous hours are preserved untouched");
        assertTrue(tracker.lastInspections().stream().anyMatch(i -> i.pid() == 4242 && "IGNORED".equals(i.status())));

        inExperience.set(true);
        step.run();
        for (int i = 0; i < 3; i++) step.run();
        assertTrue(tracker.sessions().containsKey(roblox.id()));
        long counted = lib.get(roblox.id()).seconds() - 500L;
        assertTrue(counted >= 4 && counted <= 8, "Experience time counted: " + counted);

        inExperience.set(false); // left the experience, app still open
        step.run();
        long afterExit = lib.get(roblox.id()).seconds();
        for (int i = 0; i < 5; i++) step.run();
        assertTrue(tracker.sessions().isEmpty());
        assertEquals(afterExit, lib.get(roblox.id()).seconds(), "No time after leaving the experience");
    }
}
