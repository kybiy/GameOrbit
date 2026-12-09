package br.com.gameorbit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Which games the user-facing library shows once they are gone: never-played removed games are hidden
 * (their records stay), played ones stay reachable as history, and reinstalling or reconnecting brings
 * back the original record. Synthetic folders, drives and launcher metadata only.
 */
final class RemovedGameVisibilityTest {
    @TempDir Path dir;

    private final Set<Character> mounted = new HashSet<>(List.of('C', 'D', 'E'));
    private final Predicate<Path> drives = p -> {
        Path root = p.getRoot();
        return root == null || root.toString().length() < 2 || root.toString().charAt(1) != ':'
                || mounted.contains(Character.toUpperCase(root.toString().charAt(0)));
    };
    private final WindowsShortcut.Resolver shortcuts = lnk -> WindowsShortcut.Target.UNREADABLE;

    private static Game steam(String id, String name, String folder) {
        return new Game("steam:" + id, name, "Steam", folder, "", "steam://rungameid/" + id, true, "", 0, false);
    }

    private static Detector.Result healthyScan(Game... found) {
        return new Detector.Result(List.of(found), List.of(), Detector.ALL_DETECTED_PLATFORMS, Set.of(), Set.of());
    }

    private static Detector.Result driveDRemoved(Game... found) {
        return new Detector.Result(List.of(found), List.of("Steam library unavailable: D:\\SteamLibrary"),
                Detector.ALL_DETECTED_PLATFORMS, Set.of(Path.of("D:\\GameOrbitSimulated\\SteamLibrary")), Set.of());
    }

    private Library library() throws Exception {
        return new Library(Files.createDirectories(dir.resolve("data")).resolve("library.properties"));
    }

    private static Set<String> listedIds(Library lib) {
        return lib.snapshot().stream().filter(lib::listed).map(Game::id).collect(Collectors.toCollection(TreeSet::new));
    }

    // ---- zero playtime, playtime, very short sessions, favorites --------------------------------

    @Test
    void removedGamesAreHiddenOnlyWhenTheyWereNeverPlayed() throws Exception {
        Library lib = library();
        Game installed = steam("1", "Installed, never played", "C:\\GameOrbitSimulated\\S\\steamapps\\common\\A");
        Game neverPlayed = steam("2", "Removed, never played", "D:\\GameOrbitSimulated\\SteamLibrary\\steamapps\\common\\B");
        Game played = steam("3", "Removed, played", "D:\\GameOrbitSimulated\\SteamLibrary\\steamapps\\common\\C");
        Game brief = steam("4", "Removed, 3-second session", "D:\\GameOrbitSimulated\\SteamLibrary\\steamapps\\common\\D");
        Game favorite = steam("5", "Removed favorite, never played", "D:\\GameOrbitSimulated\\SteamLibrary\\steamapps\\common\\E");
        Game uninstalled = steam("6", "Uninstalled, never played", "C:\\GameOrbitSimulated\\S\\steamapps\\common\\F");
        Game uninstalledPlayed = steam("7", "Uninstalled, played", "C:\\GameOrbitSimulated\\S\\steamapps\\common\\G");
        lib.reconcile(healthyScan(installed, neverPlayed, played, brief, favorite, uninstalled, uninstalledPlayed), drives, shortcuts);
        lib.checkpoint(new Session("p", played.id(), 1_000, 4_600, 3_600), 3_600);
        lib.checkpoint(new Session("b", brief.id(), 9_000, 9_003, 3), 3);
        lib.checkpoint(new Session("u", uninstalledPlayed.id(), 10_000, 10_060, 60), 60);
        lib.favorite(favorite.id());
        lib.settingValue("cover." + favorite.id(), "C:\\GameOrbitSimulated\\art\\fav.png");

        mounted.remove('D');
        lib.reconcile(driveDRemoved(installed), drives, shortcuts);

        assertTrue(lib.played(lib.get(brief.id())), "3 seconds round to 0 min on screen but are real playtime");
        assertFalse(lib.played(lib.get(neverPlayed.id())));
        assertEquals(Set.of("steam:1", "steam:3", "steam:4", "steam:7"), listedIds(lib),
                "installed games always, gone games only with recorded playtime");
        assertTrue(lib.listed(lib.get(installed.id())), "an installed game is shown whatever its playtime");

        // Hidden games keep everything: record, favorite, artwork setting and stable id.
        Game fav = lib.get(favorite.id());
        assertNotNull(fav);
        assertTrue(fav.favorite());
        assertEquals("C:\\GameOrbitSimulated\\art\\fav.png", lib.setting("cover." + favorite.id(), ""));
        assertEquals(7, lib.snapshot().size(), "nothing is deleted");
        assertEquals(3, lib.sessionsCount());
    }

    @Test
    void sessionsCountEvenWhenTheStoredTotalIsZero() throws Exception {
        Library lib = library();
        Game g = steam("8", "Session only", "C:\\GameOrbitSimulated\\S\\steamapps\\common\\H");
        lib.add(g.withInstalled(false));
        lib.checkpoint(new Session("s", g.id(), 100, 101, 1), 0);
        Game stored = lib.get(g.id());
        assertTrue(lib.played(stored), "a recorded session is history even if the total was never added");
        assertTrue(lib.listed(stored));
    }

    // ---- reinstall, reconnect, move -----------------------------------------------------------

    @Test
    void reconnectingTheDriveRestoresHiddenGamesWithTheirMetadata() throws Exception {
        Library lib = library();
        Game fav = steam("20", "Fav on D", "D:\\GameOrbitSimulated\\SteamLibrary\\steamapps\\common\\Fav");
        lib.reconcile(healthyScan(fav), drives, shortcuts);
        lib.favorite(fav.id());
        lib.settingValue("banner." + fav.id(), "C:\\GameOrbitSimulated\\art\\banner.png");
        mounted.remove('D');
        lib.reconcile(driveDRemoved(), drives, shortcuts);
        assertFalse(lib.listed(lib.get(fav.id())));

        mounted.add('D');
        lib.reconcile(healthyScan(fav), drives, shortcuts);
        Game back = lib.get(fav.id());
        assertEquals(InstallState.INSTALLED, lib.state(back));
        assertTrue(lib.listed(back));
        assertTrue(back.favorite());
        assertEquals("C:\\GameOrbitSimulated\\art\\banner.png", lib.setting("banner." + fav.id(), ""));
    }

    @Test
    void reinstallingOnAnotherDriveKeepsTheOriginalRecord() throws Exception {
        Library lib = library();
        Game oni = steam("30", "Moved game", "D:\\GameOrbitSimulated\\SteamLibrary\\steamapps\\common\\Oni");
        lib.reconcile(healthyScan(oni), drives, shortcuts);
        lib.checkpoint(new Session("o1", oni.id(), 1_000, 20_000, 19_000), 19_000);
        lib.favorite(oni.id());
        mounted.remove('D');
        lib.reconcile(driveDRemoved(), drives, shortcuts);
        assertEquals(InstallState.UNAVAILABLE, lib.state(lib.get(oni.id())));
        assertTrue(lib.listed(lib.get(oni.id())), "played: stays reachable as history");

        // Steam finished the reinstall in another library and reports the same app id there.
        Path newFolder = Files.createDirectories(dir.resolve("OtherLibrary/steamapps/common/Oni"));
        lib.reconcile(driveDRemoved(steam("30", "Moved game", newFolder.toString())), drives, shortcuts);
        Game moved = lib.get(oni.id());
        assertEquals(newFolder.toString(), moved.folder());
        assertEquals(InstallState.INSTALLED, lib.state(moved));
        assertEquals(19_000, moved.seconds());
        assertTrue(moved.favorite());
        assertEquals(1, lib.history(oni.id()).size());
        assertEquals(1, lib.snapshot().size(), "same id, no duplicate");
    }

    // ---- missing folders and temporary failures -------------------------------------------------

    @Test
    void aFolderRemovedSinceTheLastScanIsNotInstalledButAnUnreadableOneStays() throws Exception {
        Path common = Files.createDirectories(dir.resolve("Steam/steamapps/common"));
        Path kept = Files.createDirectories(common.resolve("Kept"));
        Path gone = Files.createDirectories(common.resolve("Gone"));
        Library lib = library();
        Game a = steam("40", "Kept", kept.toString());
        Game b = steam("41", "Gone", gone.toString());
        Game c = steam("42", "Parent unknown", dir.resolve("NoSuchLibrary/steamapps/common/X").toString());
        lib.reconcile(healthyScan(a, b, c), p -> true, shortcuts);
        assertEquals(InstallState.INSTALLED, lib.state(lib.get(b.id())));

        Files.delete(gone); // uninstalled outside GameOrbit, no launcher scan yet
        lib.refreshAvailability(p -> true, shortcuts);
        assertEquals(InstallState.INSTALLED, lib.state(lib.get(a.id())));
        assertEquals(InstallState.NOT_INSTALLED, lib.state(lib.get(b.id())), "its library folder is there, the game is not");
        assertFalse(lib.listed(lib.get(b.id())), "never played: hidden at once");
        assertTrue(lib.get(b.id()).installed(), "nothing is stored before a scan confirms it");
        assertEquals(InstallState.INSTALLED, lib.state(lib.get(c.id())), "a parent that cannot be read confirms nothing");
        assertFalse(InstallAvailability.removedSinceScan(dir.resolve("NoSuchLibrary/x")));
    }

    @Test
    void temporaryLauncherAndFileSystemFailuresNeverHideAGame() throws Exception {
        Library lib = library();
        Game a = steam("50", "Unread launcher", "C:\\GameOrbitSimulated\\S\\steamapps\\common\\A");
        Game b = steam("51", "Uncertain", "C:\\GameOrbitSimulated\\S\\steamapps\\common\\B");
        lib.reconcile(healthyScan(a, b), drives, shortcuts);
        // Steam could not be read at all, and one game could not be verified.
        lib.reconcile(new Detector.Result(List.of(), List.of("Steam: access denied"), Set.of(), Set.of(), Set.of(b.id())), drives, shortcuts);
        assertEquals(InstallState.UNKNOWN, lib.state(lib.get(a.id())));
        assertEquals(InstallState.UNKNOWN, lib.state(lib.get(b.id())));
        assertTrue(lib.listed(lib.get(a.id())));
        assertTrue(lib.listed(lib.get(b.id())));
        assertTrue(lib.get(a.id()).installed());

        // A drive check that throws counts as mounted.
        lib.refreshAvailability(p -> { throw new SecurityException("denied"); }, shortcuts);
        assertTrue(lib.listed(lib.get(a.id())));
    }

    // ---- League of Legends and Teamfight Tactics ------------------------------------------------

    private static void riotProduct(Path programData, String product, String installPath, String extra) throws Exception {
        Path meta = Files.createDirectories(programData.resolve("Metadata/" + product + ".live"));
        Files.writeString(meta.resolve(product + ".live.ok"), "");
        Files.writeString(meta.resolve(product + ".live.product_settings.yaml"),
                extra + "product_install_full_path: \"" + installPath.replace('\\', '/') + "\"\n");
    }

    @Test
    void leagueReinstalledOnAnotherDriveKeepsItsIdPlaytimeAndFavorite() throws Exception {
        String missing = InstallReconciliationTest.unusedDrive();
        Path programData = dir.resolve("ProgramData/Riot Games");
        Library lib = library();
        // Before: League on a drive that is now gone (stored record from an earlier scan).
        Game old = new Game("riot:league_of_legends", "League of Legends", "Riot Games", missing + "\\Riot Games\\League of Legends",
                missing + "\\Riot Games\\League of Legends\\Game\\League of Legends.exe", "", true, "", 5_106, false);
        lib.add(old);
        lib.favorite(old.id());
        lib.checkpoint(new Session("l1", old.id(), 1_000, 6_106, 5_106), 0);

        // After: reinstalled under a mounted drive; Riot's metadata now points there.
        Path lol = Files.createDirectories(dir.resolve("C_Drive/Riot Games/League of Legends"));
        Files.createFile(Files.createDirectories(lol.resolve("Game")).resolve("League of Legends.exe"));
        riotProduct(programData, "league_of_legends", lol.toString(), "");
        List<Game> found = RiotDetector.riot(programData, new File[0], List.of(), null);
        lib.reconcile(new Detector.Result(found, List.of()));

        Game now = lib.get("riot:league_of_legends");
        assertEquals(lol.toAbsolutePath().normalize().toString(), now.folder());
        assertEquals(InstallState.INSTALLED, lib.state(now));
        assertEquals(5_106, now.seconds());
        assertTrue(now.favorite());
        assertEquals(1, lib.history(now.id()).size());
        assertTrue(lib.availabilityView().stream().anyMatch(g -> g.id().equals(now.id()) && g.installed()), "Storage lists it");
    }

    @Test
    void standaloneTftOnAMissingDriveIsNotMappedOntoLeague() throws Exception {
        String missing = InstallReconciliationTest.unusedDrive();
        Path programData = dir.resolve("ProgramData/Riot Games");
        Path lol = Files.createDirectories(dir.resolve("C_Drive/Riot Games/League of Legends"));
        Files.createFile(Files.createDirectories(lol.resolve("Game")).resolve("League of Legends.exe"));
        riotProduct(programData, "league_of_legends", lol.toString(), "");
        riotProduct(programData, "teamfighttactics", missing + "\\Riot Games\\Teamfight Tactics\\Live",
                "product_dependency: \"league_of_legends.live\"\n");
        Set<Path> unavailable = new LinkedHashSet<>();
        Set<String> uncertain = new LinkedHashSet<>();
        List<Game> found = RiotDetector.riot(programData, new File[0], List.of(), null, unavailable, uncertain,
                new java.util.concurrent.atomic.AtomicBoolean(true));
        assertEquals(List.of("riot:league_of_legends"), found.stream().map(Game::id).toList(),
                "TFT's own installation is on the missing drive: unreachable, not League's folder");
        assertTrue(uncertain.contains("riot:teamfighttactics"));
        assertFalse(unavailable.isEmpty());
    }

    @Test
    void sharedLeagueAndTftFolderKeepsSeparateRecords() throws Exception {
        Path programData = dir.resolve("ProgramData/Riot Games");
        Path lol = Files.createDirectories(dir.resolve("C_Drive/Riot Games/League of Legends"));
        Files.createFile(Files.createDirectories(lol.resolve("Game")).resolve("League of Legends.exe"));
        riotProduct(programData, "league_of_legends", lol.toString(), "");
        // Older layout: TFT has no folder of its own and depends on League's installation.
        riotProduct(programData, "teamfighttactics", dir.resolve("C_Drive/Riot Games/Teamfight Tactics/Live").toString(),
                "product_dependency: \"league_of_legends.live\"\n");
        List<Game> found = RiotDetector.riot(programData, new File[0], List.of(), null);
        Library lib = library();
        lib.reconcile(new Detector.Result(found, List.of()));
        lib.checkpoint(new Session("t", "riot:teamfighttactics", 1, 61, 60), 60);
        Game league = lib.get("riot:league_of_legends"), tft = lib.get("riot:teamfighttactics");
        assertEquals(league.folder(), tft.folder(), "one installation on disk");
        assertEquals(0, league.seconds());
        assertEquals(60, lib.get(tft.id()).seconds(), "playtime stays with the game that was played");
        assertEquals(InstallState.INSTALLED, lib.state(league));
        assertEquals(InstallState.INSTALLED, lib.state(tft));
    }

    // ---- Library, Storage and Statistics agree ---------------------------------------------------

    @Test
    void libraryStorageAndStatisticsAgree() throws Exception {
        Library lib = library();
        Game c = steam("60", "Installed", "C:\\GameOrbitSimulated\\S\\steamapps\\common\\A");
        Game d = steam("61", "On removed drive, played", "D:\\GameOrbitSimulated\\SteamLibrary\\steamapps\\common\\B");
        Game z = steam("62", "On removed drive, never played", "D:\\GameOrbitSimulated\\SteamLibrary\\steamapps\\common\\C");
        lib.reconcile(healthyScan(c, d, z), drives, shortcuts);
        lib.checkpoint(new Session("d1", d.id(), 1_000_000, 1_003_600, 3_600), 3_600);
        mounted.remove('D');
        lib.reconcile(driveDRemoved(c), drives, shortcuts);

        Set<String> libraryInstalled = lib.snapshot().stream().filter(g -> lib.listed(g) && lib.state(g).available())
                .map(Game::id).collect(Collectors.toSet());
        Set<String> storageInstalled = lib.availabilityView().stream().filter(Game::installed).map(Game::id).collect(Collectors.toSet());
        assertEquals(Set.of("steam:60"), libraryInstalled);
        assertEquals(libraryInstalled, storageInstalled);

        PlayStats stats = PlayStats.compute(StatsPeriod.ALL_TIME, lib.history(null), lib.snapshot(),
                ZonedDateTime.of(2026, 12, 8, 12, 0, 0, 0, ZoneOffset.UTC));
        assertEquals(List.of("steam:61"), stats.games.stream().map(s -> s.game().id()).toList(),
                "the removed game keeps its statistics");
        assertEquals(3_600, stats.total);
        assertTrue(lib.listed(lib.get(d.id())), "and stays reachable from the library's history filters");
    }
}
