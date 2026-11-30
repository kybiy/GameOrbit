package br.com.gameorbit;

import br.com.gameorbit.service.diagnostics.ProcessDiagnostics;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

final class LibraryAndLoLPlaytimeTest {
    @TempDir Path dir;

    private static Clock mutableClock(AtomicLong epochSeconds) {
        return new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochSecond(epochSeconds.get()); }
        };
    }

    @Test
    void uninstallAndReinstallPreservesHoursSessionsFavoritesCoversAndAvoidsDuplicates() throws Exception {
        Path props = dir.resolve("lib/library.properties");
        Library lib = new Library(props);

        Game beast = new Game(
                "steam:2001760", "Beast of Reincarnation", "Steam",
                dir.resolve("SteamLibrary/steamapps/common/BeastOfReincarnation").toString(),
                "", "steam://rungameid/2001760", true, "", 5400, true
        );
        Game portal = new Game(
                "steam:620", "Portal 2", "Steam",
                dir.resolve("SteamLibrary/steamapps/common/Portal 2").toString(),
                "", "steam://rungameid/620", true, "", 1200, false
        );
        lib.add(beast);
        lib.add(portal);
        Session s1 = new Session("sess-beast-1", beast.id(), 1_700_000_000L, 1_700_001_800L, 1800L);
        lib.checkpoint(s1, 1800L);
        lib.settingValue("cover." + beast.id(), "custom-beast-cover.png");
        lib.save();

        // Uninstall Beast of Reincarnation while Steam scan is healthy (even if Xbox had a warning)
        Detector.Result afterUninstall = new Detector.Result(
                List.of(portal),
                List.of("Microsoft Store query timed out"),
                Set.of("Steam", "Epic Games", "Riot Games", "Loading Bay", "Roblox"),
                Set.of(),
                Set.of()
        );
        lib.merge(afterUninstall);
        lib.save();

        Library reopened = new Library(props);
        Game uninstalledBeast = reopened.get(beast.id());
        assertNotNull(uninstalledBeast);
        assertFalse(uninstalledBeast.installed(), "Game must be marked uninstalled in SQLite");
        assertEquals(7200L, uninstalledBeast.seconds(), "Total playtime must be preserved");
        assertTrue(uninstalledBeast.favorite(), "Favorite flag must be preserved");
        assertEquals(1, reopened.history(beast.id()).size(), "Session history must be preserved");
        assertEquals("custom-beast-cover.png", reopened.setting("cover." + beast.id(), ""), "Custom cover must be preserved");
        assertTrue(reopened.get(portal.id()).installed());

        // Reinstall Beast of Reincarnation (fresh detector entry with 0 seconds, favorite=false)
        Game freshlyDetectedBeast = new Game(
                "steam:2001760", "Beast of Reincarnation", "Steam",
                dir.resolve("SecondSSD/steamapps/common/BeastOfReincarnation").toString(),
                "", "steam://rungameid/2001760", true, "", 0, false
        );
        reopened.merge(new Detector.Result(
                List.of(portal, freshlyDetectedBeast),
                List.of(),
                Detector.ALL_DETECTED_PLATFORMS,
                Set.of(),
                Set.of()
        ));
        reopened.save();

        Library afterReinstall = new Library(props);
        assertEquals(2, afterReinstall.snapshot().size(), "Must not create duplicate records");
        Game restored = afterReinstall.get(beast.id());
        assertTrue(restored.installed(), "Reinstalled game must become installed=true");
        assertEquals(7200L, restored.seconds(), "Reinstalled game must retain all prior hours");
        assertTrue(restored.favorite(), "Reinstalled game must retain favorite status");
        assertEquals(1, afterReinstall.history(beast.id()).size());
        assertEquals("custom-beast-cover.png", afterReinstall.setting("cover." + beast.id(), ""));
    }

    @Test
    void disconnectedDriveUnreadableManifestOrDetectorFailureDoesNotMarkGamesUninstalled() throws Exception {
        Path props = dir.resolve("faults/library.properties");
        Library lib = new Library(props);

        Path offlineDriveFolder = dir.resolve("DisconnectedSSD/SteamLibrary/steamapps/common/EldenRing");
        Path corruptAcfFolder = dir.resolve("PrimarySSD/SteamLibrary/steamapps/common/Hades");
        Path manualUriOnly = dir.resolve("ManualShortcut");
        Path manualOfflineExe = dir.resolve("DisconnectedSSD/Indie/Celeste.exe");

        Game elden = new Game("steam:1245620", "ELDEN RING", "Steam", offlineDriveFolder.toString(), "", "steam://rungameid/1245620", true, "", 36000, true);
        Game hades = new Game("steam:1145360", "Hades", "Steam", corruptAcfFolder.toString(), "", "steam://rungameid/1145360", true, "", 9000, false);
        Game halo = new Game("xbox:microsoft.delta", "Halo Infinite", "Xbox", "C:/XboxGames/Halo", "", "shell:AppsFolder\\Halo", true, "", 4000, false);
        Game manual1 = new Game("local:shortcut1", "Shortcut Game", "Local", manualUriOnly.toString(), "", "C:/Shortcuts/Game.lnk", true, "", 500, false);
        Game manual2 = new Game("local:offlineExe", "Offline Manual", "Local", "", manualOfflineExe.toString(), "", true, "", 800, true);
        lib.add(elden);
        lib.add(hades);
        lib.add(halo);
        lib.add(manual1);
        lib.add(manual2);

        // Simulate:
        // 1) DisconnectedSSD is offline (unavailableRoots / driveAvailable predicate false)
        // 2) steam:1145360 had an unreadable appmanifest_1145360.acf (uncertainGameIds)
        // 3) Xbox detector failed / timed out (not in healthyPlatforms)
        Detector.Result partialScan = new Detector.Result(
                List.of(),
                List.of("Steam library unavailable", "appmanifest_1145360.acf: unreadable", "Xbox timeout"),
                Set.of("Steam", "Epic Games", "Riot Games", "Loading Bay", "Roblox"), // Xbox NOT healthy
                Set.of(dir.resolve("DisconnectedSSD")),
                Set.of("steam:1145360")
        );

        lib.merge(partialScan, path -> !path.startsWith(dir.resolve("DisconnectedSSD").toAbsolutePath().normalize()));

        assertTrue(lib.get("steam:1245620").installed(), "Game on disconnected SSD must remain installed");
        assertTrue(lib.get("steam:1145360").installed(), "Game with unreadable manifest must remain installed");
        assertTrue(lib.get("xbox:microsoft.delta").installed(), "Game from unhealthy detector must remain installed");
        assertTrue(lib.get("local:shortcut1").installed(), "Manual game without direct exe must remain installed");
        assertTrue(lib.get("local:offlineExe").installed(), "Manual game on disconnected SSD must remain installed");
    }

    @Test
    void steamCorruptManifestAndMissingSecondaryDrivePopulateUnavailableAndUncertainSets() throws Exception {
        Path steamRoot = Files.createDirectories(dir.resolve("SteamRoot"));
        Files.createDirectories(steamRoot.resolve("steamapps/common"));
        Path missingSecondary = dir.resolve("UnmountedVolume/SteamLibrary");
        String escaped = missingSecondary.toString().replace("\\", "\\\\");
        Files.writeString(steamRoot.resolve("steamapps/libraryfolders.vdf"),
                "\"libraryfolders\" { \"1\" { \"path\" \"" + escaped + "\" } }");
        Files.writeString(steamRoot.resolve("steamapps/appmanifest_1145360.acf"), "\"AppState\" { broken");

        Set<Path> unavailable = new java.util.LinkedHashSet<>();
        Set<String> uncertain = new java.util.LinkedHashSet<>();
        java.util.concurrent.atomic.AtomicBoolean healthy = new java.util.concurrent.atomic.AtomicBoolean(true);
        SteamDetector.steam(steamRoot, w -> {}, unavailable, uncertain, healthy);

        assertTrue(unavailable.contains(missingSecondary.toAbsolutePath().normalize()));
        assertTrue(uncertain.contains("steam:1145360"));
    }

    @Test
    void leagueOfLegendsMatchProcessIsTrackedWhileLobbyAndRiotClientAreIgnored() throws Exception {
        Path props = dir.resolve("lol/library.properties");
        Library lib = new Library(props);

        Game lol = new Game(
                "riot:league_of_legends",
                "League of Legends",
                "Riot Games",
                "D:\\Riot Games\\League of Legends",
                "D:\\Riot Games\\League of Legends\\Game\\League of Legends.exe",
                "",
                true, "", 0, true
        );
        Game tftShared = new Game(
                "riot:teamfighttactics",
                "Teamfight Tactics",
                "Riot Games",
                "D:\\Riot Games\\League of Legends",
                "D:\\Riot Games\\League of Legends\\Game\\League of Legends.exe",
                "",
                true, "", 0, false
        );
        lib.add(lol);
        lib.add(tftShared);

        // Verify direct path matching (spaces, case differences, forward/back slashes) and exclusions
        assertTrue(ProcessMatcher.matches(lol, "D:\\Riot Games\\League of Legends\\Game\\League of Legends.exe"));
        assertTrue(ProcessMatcher.matches(lol, "d:/riot games/league of legends/game/LEAGUE OF LEGENDS.EXE"));
        assertFalse(ProcessMatcher.matches(lol, "C:\\Riot Games\\Riot Client\\RiotClientServices.exe"));
        assertFalse(ProcessMatcher.matches(lol, "D:\\Riot Games\\League of Legends\\LeagueClient.exe"));
        assertFalse(ProcessMatcher.matches(lol, "D:\\Riot Games\\League of Legends\\LeagueClientUx.exe"));
        assertFalse(ProcessMatcher.matches(lol, "D:\\Riot Games\\League of Legends\\LeagueClientUxRender.exe"));
        assertFalse(ProcessMatcher.matches(lol, "D:\\Riot Games\\League of Legends\\LeagueCrashHandler64.exe"));
        assertFalse(ProcessMatcher.matches(tftShared, "D:\\Riot Games\\League of Legends\\Game\\League of Legends.exe"),
                "TFT must yield League of Legends.exe to prevent uniqueMatch collision or double-counting");
        assertEquals(lol, ProcessMatcher.uniqueMatch(lib.snapshot(), "D:\\Riot Games\\League of Legends\\Game\\League of Legends.exe"));
    }

    @Test
    void vanguardProtectedLeagueOfLegendsTracksPlaytimeViaLimitedWin32AndToolhelpFallbacksAndPersistsSession() throws Exception {
        Path props = dir.resolve("vanguard/library.properties");
        Library lib = new Library(props);

        Game lol = new Game(
                "riot:league_of_legends",
                "League of Legends",
                "Riot Games",
                "D:\\Riot Games\\League of Legends",
                "D:\\Riot Games\\League of Legends\\Game\\League of Legends.exe",
                "",
                true, "", 120, true
        );
        Game tftStandalone = new Game(
                "riot:teamfighttactics",
                "Teamfight Tactics",
                "Riot Games",
                "D:\\Riot Games\\Teamfight Tactics\\Live",
                "D:\\Riot Games\\Teamfight Tactics\\Live\\TFT\\Binaries\\Win64\\TFTClient-Win64-Shipping.exe",
                "",
                true, "", 0, false
        );
        lib.add(lol);
        lib.add(tftStandalone);

        AtomicLong wall = new AtomicLong(1_700_100_000L);
        AtomicLong monoNanos = new AtomicLong(0L);
        AtomicReference<List<Playtime.ObservedProcess>> runningProcs = new AtomicReference<>(List.of());

        Playtime tracker = new Playtime(lib, mutableClock(wall), monoNanos::get, runningProcs::get, true);

        // Phase 1: Riot Client + League Lobby open (0 seconds must be counted!)
        runningProcs.set(List.of(
                new Playtime.ObservedProcess(4100, Optional.of(Instant.ofEpochSecond(1_700_099_900L)),
                        "C:\\Riot Games\\Riot Client\\RiotClientServices.exe", "RiotClientServices.exe", "", "ProcessHandle", true),
                new Playtime.ObservedProcess(5200, Optional.of(Instant.ofEpochSecond(1_700_099_950L)),
                        "D:\\Riot Games\\League of Legends\\LeagueClient.exe", "LeagueClient.exe", "", "QueryFullProcessImageName", true),
                new Playtime.ObservedProcess(5201, Optional.of(Instant.ofEpochSecond(1_700_099_951L)),
                        "D:\\Riot Games\\League of Legends\\LeagueClientUx.exe", "LeagueClientUx.exe", "", "QueryFullProcessImageName", true)
        ));
        tracker.poll();
        wall.addAndGet(4);
        monoNanos.addAndGet(4_000_000_000L);
        tracker.poll();
        assertTrue(tracker.sessions().isEmpty(), "Lobby and Riot Client must never count playtime");
        assertEquals(120L, lib.get(lol.id()).seconds());
        assertTrue(tracker.activeLauncherPlatforms().contains("Riot Games"));

        // Verify diagnostics explains why LeagueClient.exe and RiotClientServices.exe were ignored
        var lobbyDiag = ProcessDiagnostics.capture(lib, tracker, true);
        assertTrue(lobbyDiag.inspections().stream().anyMatch(i ->
                i.processName().equals("LeagueClient.exe") && "IGNORED".equals(i.status())));

        // Phase 2: Real match starts under Vanguard (resolved via QueryFullProcessImageName)
        Instant matchStart = Instant.ofEpochSecond(wall.get());
        runningProcs.set(List.of(
                new Playtime.ObservedProcess(5200, Optional.of(Instant.ofEpochSecond(1_700_099_950L)),
                        "D:\\Riot Games\\League of Legends\\LeagueClient.exe", "LeagueClient.exe", "", "QueryFullProcessImageName", true),
                new Playtime.ObservedProcess(9876, Optional.of(matchStart),
                        "D:\\Riot Games\\League of Legends\\Game\\League of Legends.exe", "League of Legends.exe", "", "QueryFullProcessImageName", true)
        ));
        wall.addAndGet(2);
        monoNanos.addAndGet(2_000_000_000L);
        tracker.poll(); // Session created (0s initial)
        assertTrue(tracker.sessions().containsKey(lol.id()));
        assertFalse(tracker.sessions().containsKey(tftStandalone.id()), "Must not double-count into TFT");

        // Advance 6 seconds via QueryFullProcessImageName
        for (int i = 0; i < 3; i++) {
            wall.addAndGet(2);
            monoNanos.addAndGet(2_000_000_000L);
            tracker.poll();
        }
        assertEquals(6L, tracker.sessions().get(lol.id()));
        assertEquals(126L, lib.get(lol.id()).seconds());

        // Phase 3: Even stricter kernel restriction mid-match (only Toolhelp32 executable name available, same PID 9876)
        runningProcs.set(List.of(
                new Playtime.ObservedProcess(9876, Optional.empty(),
                        "", "League of Legends.exe", "", "Toolhelp32NameOnly", false)
        ));
        wall.addAndGet(4);
        monoNanos.addAndGet(4_000_000_000L);
        tracker.poll();
        assertEquals(10L, tracker.sessions().get(lol.id()), "Session must continue seamlessly via Toolhelp32 name fallback");
        assertEquals(130L, lib.get(lol.id()).seconds());

        // Phase 4: Match closes (back to lobby only) -> session ends and persists to SQLite
        runningProcs.set(List.of(
                new Playtime.ObservedProcess(5200, Optional.of(Instant.ofEpochSecond(1_700_099_950L)),
                        "D:\\Riot Games\\League of Legends\\LeagueClient.exe", "LeagueClient.exe", "", "QueryFullProcessImageName", true)
        ));
        wall.addAndGet(2);
        monoNanos.addAndGet(2_000_000_000L);
        tracker.poll();
        assertTrue(tracker.sessions().isEmpty(), "Session must close when match executable exits");
        lib.save();

        // Reopen library from SQLite to confirm persistence across app restarts
        Library reopened = new Library(props);
        assertEquals(130L, reopened.get(lol.id()).seconds());
        assertEquals(0L, reopened.get(tftStandalone.id()).seconds());
        assertEquals(1, reopened.history(lol.id()).size());
        assertEquals(10L, reopened.history(lol.id()).getFirst().seconds());

        // Phase 5: Standalone TFTClient-Win64-Shipping.exe tracks TFT without crediting LoL (while TFTClient.exe lobby stub is ignored)
        Playtime tracker2 = new Playtime(reopened, mutableClock(wall), monoNanos::get, runningProcs::get, true);
        runningProcs.set(List.of(
                new Playtime.ObservedProcess(7001, Optional.empty(),
                        "D:\\Riot Games\\Teamfight Tactics\\Live\\TFTClient.exe", "TFTClient.exe", "", "QueryFullProcessImageName", true),
                new Playtime.ObservedProcess(7002, Optional.empty(),
                        "D:\\Riot Games\\Teamfight Tactics\\Live\\TFT\\Binaries\\Win64\\TFTClient-Win64-Shipping.exe",
                        "TFTClient-Win64-Shipping.exe", "", "QueryFullProcessImageName", true)
        ));
        wall.addAndGet(2);
        monoNanos.addAndGet(2_000_000_000L);
        tracker2.poll();
        wall.addAndGet(4);
        monoNanos.addAndGet(4_000_000_000L);
        tracker2.poll();
        assertEquals(4L, tracker2.sessions().get(tftStandalone.id()));
        assertFalse(tracker2.sessions().containsKey(lol.id()));
        assertEquals(130L, reopened.get(lol.id()).seconds());
        assertEquals(4L, reopened.get(tftStandalone.id()).seconds());
    }

    @Test
    void riotDetectorResolvesStandaloneTftShippingExeAndIgnoresTftLauncherStub() throws Exception {
        Path riotMeta = Files.createDirectories(dir.resolve("ProgramData/Riot Games/Metadata/teamfighttactics.live"));
        Path tftLive = Files.createDirectories(dir.resolve("Riot Games/Teamfight Tactics/Live"));
        Files.createFile(tftLive.resolve("TFTClient.exe")); // Launcher stub (must be ignored)
        Path shipping = Files.createDirectories(tftLive.resolve("TFT/Binaries/Win64")).resolve("TFTClient-Win64-Shipping.exe");
        Files.createFile(shipping);

        Files.createFile(riotMeta.resolve("teamfighttactics.live.ok"));
        Files.writeString(riotMeta.resolve("teamfighttactics.live.product_settings.yaml"),
                "product_install_full_path: \"" + tftLive.toString().replace('\\', '/') + "\"\nshortcut_name: \"Teamfight Tactics.lnk\"\n");

        List<Game> detected = RiotDetector.riot(dir.resolve("ProgramData/Riot Games"), new File[0], List.of(), null);
        assertEquals(1, detected.size());
        assertEquals("riot:teamfighttactics", detected.getFirst().id());
        assertEquals(shipping.toAbsolutePath().normalize().toString(), detected.getFirst().executable());
    }
}
