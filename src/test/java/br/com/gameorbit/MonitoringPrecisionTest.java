package br.com.gameorbit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** ETAPA 3: failed scans, uncertain samples, manifest-first matching and manual relink. Synthetic data only. */
final class MonitoringPrecisionTest {
    @TempDir Path dir;

    private static final Instant BOOT = Instant.ofEpochSecond(1_950_000_000L);

    /** Playtime over a scripted process list; {@code failing} makes the next enumerations throw. */
    private final class Rig {
        final Library lib;
        final AtomicLong wall = new AtomicLong(BOOT.getEpochSecond()), mono = new AtomicLong();
        final AtomicReference<List<Playtime.ObservedProcess>> running = new AtomicReference<>(List.of());
        final AtomicBoolean failing = new AtomicBoolean();
        final Playtime tracker;
        Rig(Game... games) throws Exception {
            lib = new Library(dir.resolve("library.properties"));
            for (Game g : games) lib.add(g);
            Clock clock = new Clock() {
                @Override public ZoneId getZone() { return ZoneOffset.UTC; }
                @Override public Clock withZone(ZoneId zone) { return this; }
                @Override public Instant instant() { return Instant.ofEpochSecond(wall.get()); }
            };
            tracker = new Playtime(lib, clock, mono::get, () -> {
                if (failing.get()) throw new IllegalStateException("simulated enumeration failure");
                return running.get();
            }, true);
        }
        void step(int seconds) {
            wall.addAndGet(seconds);
            mono.addAndGet(seconds * 1_000_000_000L);
            try { tracker.poll(); } catch (IllegalStateException expected) { /* failed scan */ }
        }
        long seconds(String id) { return lib.get(id).seconds(); }
    }

    private static Playtime.ObservedProcess proc(long pid, String path, Instant start) {
        return new Playtime.ObservedProcess(pid, Optional.ofNullable(start), path,
                path.substring(path.replace('\\', '/').lastIndexOf('/') + 1), "", "ProcessHandle", true);
    }

    private static Game steam(String id, String folder) {
        return new Game(id, id, "Steam", folder, "", "steam://rungameid/1", true, "", 0, false);
    }

    // ---- Failed and uncertain scans -----------------------------------------------------------

    @Test void transientFailuresDoNotFragmentOrInventTime() throws Exception {
        Game g = steam("steam:1", "D:/Steam/steamapps/common/One");
        Rig rig = new Rig(g);
        var p = proc(100, "D:/Steam/steamapps/common/One/One.exe", BOOT.minusSeconds(60));
        rig.running.set(List.of(p));
        rig.tracker.poll();
        rig.step(2);
        rig.step(2);
        assertEquals(4, rig.seconds(g.id()));

        rig.failing.set(true);
        rig.step(2);
        rig.step(2);
        assertEquals(Playtime.ScanStatus.FAILED, rig.tracker.lastScanStatus());
        assertEquals(2, rig.tracker.consecutiveScanFailures());
        assertTrue(rig.tracker.sessions().containsKey(g.id()), "\"Playing\" stays on during a failed scan");
        assertEquals(4, rig.seconds(g.id()), "Nothing credited while there is no evidence");

        rig.failing.set(false);
        rig.step(2); // same PID and creation time: continuity confirmed, 6 s since the last good scan
        assertEquals(Playtime.ScanStatus.COMPLETED, rig.tracker.lastScanStatus());
        assertEquals(10, rig.seconds(g.id()));
        assertEquals(1, rig.lib.history(g.id()).size(), "One session, not fragments");
    }

    @Test void longOutagesAndChangedProcessesAreNotCredited() throws Exception {
        Game g = steam("steam:1", "D:/Steam/steamapps/common/One");
        Rig rig = new Rig(g);
        var first = proc(100, "D:/Steam/steamapps/common/One/One.exe", BOOT.minusSeconds(60));
        rig.running.set(List.of(first));
        rig.tracker.poll();
        rig.step(2);
        assertEquals(2, rig.seconds(g.id()));

        // Outage longer than 10 s: the >10 s gap rule drops the interval.
        rig.failing.set(true);
        for (int i = 0; i < 6; i++) rig.step(2);
        rig.failing.set(false);
        rig.step(2);
        assertEquals(2, rig.seconds(g.id()), "12 s without evidence are not credited");
        rig.step(2);
        assertEquals(4, rig.seconds(g.id()));

        // Short outage, but the PID was reused by a new process: new session, gap not credited.
        rig.failing.set(true);
        rig.step(2);
        rig.failing.set(false);
        rig.running.set(List.of(proc(100, "D:/Steam/steamapps/common/One/One.exe", BOOT.plusSeconds(30))));
        rig.step(2);
        assertEquals(4, rig.seconds(g.id()), "Different creation time: no continuity");
        rig.step(2);
        assertEquals(6, rig.seconds(g.id()));

        // Game closed during an outage: the session ends at the last good scan.
        rig.failing.set(true);
        rig.step(2);
        rig.failing.set(false);
        rig.running.set(List.of());
        rig.step(2);
        assertTrue(rig.tracker.sessions().isEmpty());
        assertEquals(6, rig.seconds(g.id()));
    }

    @Test void uncertainSampleContinuesOnlyTheSameProcess() throws Exception {
        Game a = new Game("epic:a", "A", "Epic Games", "D:/Epic/A", "D:/Epic/A/Game.exe", "", true, "", 0, false);
        Game b = new Game("epic:b", "B", "Epic Games", "D:/Epic/B", "D:/Epic/B/Game.exe", "", true, "", 0, false);
        Rig rig = new Rig(a, b);
        Instant start = BOOT.minusSeconds(5);
        rig.running.set(List.of(proc(200, "D:/Epic/A/Game.exe", start)));
        rig.tracker.poll();
        rig.step(2);
        // Path briefly unreadable: only "Game.exe" (generic and ambiguous between A and B) is known.
        var nameOnly = new Playtime.ObservedProcess(200, Optional.of(start), "", "Game.exe", "", "Toolhelp32NameOnly", false);
        rig.running.set(List.of(nameOnly));
        rig.step(2);
        assertEquals(4, rig.seconds(a.id()), "Same PID + creation time continues A");
        assertEquals(0, rig.seconds(b.id()));
        assertTrue(rig.tracker.lastInspections().stream().anyMatch(i -> i.reason().startsWith("Continued")));

        var reused = new Playtime.ObservedProcess(200, Optional.of(BOOT.plusSeconds(99)), "", "Game.exe", "", "Toolhelp32NameOnly", false);
        rig.running.set(List.of(reused));
        rig.step(2);
        assertTrue(rig.tracker.sessions().isEmpty(), "Reused PID with an ambiguous name is not attributed");
        assertEquals(4, rig.seconds(a.id()));
    }

    // ---- Executable association ---------------------------------------------------------------

    @Test void manifestExecutableWinsAndHelpersAreIgnored() {
        Game epic = new Game("epic:x", "X", "Epic Games", "D:/Epic/X", "D:/Epic/X/XLauncher.exe", "", true, "", 0, false);
        assertTrue(ProcessMatcher.matches(epic, "D:/Epic/X/XLauncher.exe"), "LaunchExecutable counts even with 'Launcher' in its name");
        assertFalse(ProcessMatcher.isFolderFallbackMatch(epic, "D:/Epic/X/XLauncher.exe"));
        assertTrue(ProcessMatcher.matches(epic, "D:/Epic/X/Binaries/Win64/X-Win64-Shipping.exe"), "Real binary started by the stub (fallback)");
        assertTrue(ProcessMatcher.isFolderFallbackMatch(epic, "D:/Epic/X/Binaries/Win64/X-Win64-Shipping.exe"));

        Game st = steam("steam:2", "D:/Steam/steamapps/common/Two");
        for (String helper : List.of("UnityCrashHandler64.exe", "CrashReportClient.exe", "unins000.exe", "UnrealCEFSubProcess.exe",
                "EasyAntiCheat_EOS_Setup.exe", "BEService.exe", "Updater.exe", "REDmod.exe", "ModManager.exe",
                "vc_redist.x64.exe", "DXSETUP.exe", "setup.exe", "Two_Setup.exe", "Benchmark.exe", "Launcher.exe", "ConfigTool.exe"))
            assertFalse(ProcessMatcher.matches(st, "D:/Steam/steamapps/common/Two/" + helper), "Helper counted: " + helper);
        for (String game : List.of("Two.exe", "CrashBandicootNSaneTrilogy.exe", "Game.exe", "bin/Two-Win64-Shipping.exe",
                "Setupless.exe", "jre/bin/java.exe", "Reporter.exe", "Overcooked2.exe"))
            assertTrue(ProcessMatcher.matches(st, "D:/Steam/steamapps/common/Two/" + game), "Legitimate game missed: " + game);
        assertFalse(ProcessMatcher.matches(st, "D:/Steam/steamapps/common/TwoExtras/Two.exe"), "Sibling folder with a common prefix");
        assertFalse(ProcessMatcher.matches(st, "D:/Steam/steamapps/common/Two.txt"));
    }

    @Test void exactBeatsFolderAndDeepestFolderBeatsEnclosing() throws Exception {
        Game outer = steam("steam:outer", "D:/Games");
        Game inner = new Game("epic:inner", "Inner", "Epic Games", "D:/Games/Inner", "D:/Games/Inner/Inner.exe", "", true, "", 0, false);
        Game exactOwner = new Game("xbox:owner", "Owner", "Xbox", "D:/Games/Shared", "D:/Games/Shared/Owner.exe", "", true, "", 0, false);
        Rig rig = new Rig(outer, inner, exactOwner);
        rig.running.set(List.of(
                proc(1, "D:/Games/Inner/bin/Worker.exe", BOOT),
                proc(2, "D:/Games/Shared/Owner.exe", BOOT),
                proc(3, "D:/Games/Other/Other.exe", BOOT)));
        rig.tracker.poll();
        rig.step(2);
        assertEquals(2, rig.seconds(inner.id()), "Deepest install folder wins");
        assertEquals(2, rig.seconds(exactOwner.id()), "Manifest executable wins over enclosing folders");
        assertEquals(2, rig.seconds(outer.id()), "Only the unrelated process falls back to the outer folder");
        assertTrue(rig.tracker.runtimeConflicts().isEmpty());
        assertTrue(rig.tracker.lastInspections().stream().anyMatch(i -> i.pid() == 3 && i.reason().contains("fallback")));
    }

    @Test void detectorUsesTheSameHelperRules() {
        assertTrue(Detector.isExcludedExecutableName("UnityCrashHandler64.exe"));
        assertTrue(Detector.isExcludedExecutableName("GameLauncher.exe"));
        assertFalse(Detector.isExcludedExecutableName("CrashBandicootNSaneTrilogy.exe"));
        assertFalse(Detector.isExcludedExecutableName("Overcooked2.exe"));
    }

    // ---- Manual relink ---------------------------------------------------------------------------

    @Test void relinkKeepsIdentityHoursHistoryAndCovers() throws Exception {
        Path library = dir.resolve("library.properties");
        Path newRoot = Files.createDirectories(dir.resolve("E/Games/Indie"));
        Path newExe = Files.createDirectories(newRoot.resolve("Bin")).resolve("Indie.exe");
        Files.writeString(newExe, "");
        Files.writeString(newRoot.resolve("cover.png"), "");
        // Old location on a drive letter that no longer exists.
        String oldRoot = "Z:\\Games\\Indie";
        Game manual = new Game("local:indie", "Indie", "Local", oldRoot, oldRoot + "\\Bin\\Indie.exe", "", false,
                oldRoot + "\\Bin\\Indie.exe", 7200, true);
        Library lib = new Library(library);
        lib.add(manual);
        lib.checkpoint(new Session("s1", manual.id(), 100, 700, 600), 0);
        lib.settingValue("cover." + manual.id(), oldRoot + "\\cover.png");
        lib.settingValue("banner." + manual.id(), "C:\\Pictures\\banner.png");
        lib.settingValue("work." + manual.id(), oldRoot);
        lib.settingValue("args." + manual.id(), "-windowed");
        lib.save();

        Game moved = lib.relinkExecutable(manual.id(), newExe);
        assertNotNull(moved);
        assertEquals(manual.id(), moved.id());
        assertEquals(newExe.toAbsolutePath().normalize().toString(), moved.executable());
        assertEquals(newRoot.toAbsolutePath().normalize().toString(), moved.folder(), "Folder follows the drive/folder change");
        assertEquals(moved.executable(), moved.monitorOverride(), "Monitor override pointing at the old exe follows it");
        assertTrue(moved.installed());
        assertEquals(7200, moved.seconds());
        assertTrue(moved.favorite());
        assertEquals(newRoot.resolve("cover.png").toAbsolutePath().normalize().toString(), lib.setting("cover." + manual.id(), ""));
        assertEquals("C:\\Pictures\\banner.png", lib.setting("banner." + manual.id(), ""), "Images elsewhere are untouched");
        assertEquals(newRoot.toAbsolutePath().normalize().toString(), lib.setting("work." + manual.id(), ""));
        assertEquals("-windowed", lib.setting("args." + manual.id(), ""));
        lib.save();

        Library reopened = new Library(library);
        assertEquals(moved, reopened.get(manual.id()));
        assertEquals(1, reopened.history(manual.id()).size());
        assertEquals(600, reopened.history(manual.id()).getFirst().seconds());

        // The tracker now counts the new location only.
        AtomicLong mono = new AtomicLong();
        AtomicReference<List<Playtime.ObservedProcess>> running = new AtomicReference<>(List.of(proc(9, newExe.toString(), BOOT)));
        Playtime tracker = new Playtime(reopened, Clock.fixed(BOOT, ZoneOffset.UTC), mono::get, running::get, true);
        tracker.poll();
        assertTrue(tracker.sessions().containsKey(manual.id()));
        assertFalse(ProcessMatcher.matches(reopened.get(manual.id()), oldRoot + "\\Bin\\Indie.exe"));
    }

    @Test void relinkRefusesNonManualGamesAndMissingFiles() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        Path exe = Files.writeString(dir.resolve("x.exe"), "");
        lib.add(steam("steam:5", "D:/Steam/Five"));
        lib.add(new Game("local:m", "M", "Local", "", "C:/M/m.exe", "", true, "", 10, false));
        assertNull(lib.relinkExecutable("steam:5", exe), "Store games are relinked by their platform");
        assertNull(lib.relinkExecutable("local:m", dir.resolve("missing.exe")));
        assertEquals("C:/M/m.exe", lib.get("local:m").executable());
        assertNotNull(lib.relinkExecutable("local:m", exe));
        assertEquals(dir.toAbsolutePath().normalize().toString(), lib.get("local:m").folder(), "No old folder: use the new parent");
    }
}
