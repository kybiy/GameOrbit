package br.com.gameorbit;

import br.com.gameorbit.service.i18n.LanguagePreference;
import br.com.gameorbit.service.i18n.LocalizationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

final class PlatformDetectorsTest {
    @TempDir Path dir;

    private static final LocalizationService I18N = new LocalizationService(LanguagePreference.EN_US);

    @Test
    void riotDetectorFinds2XkoLolValorantLorAcrossDrivesAndIgnoresPreviewOnlyStubs() throws Exception {
        Path programDataRiot = Files.createDirectories(dir.resolve("ProgramData/Riot Games"));
        Path metadata = Files.createDirectories(programDataRiot.resolve("Metadata"));

        // 2XKO (lion) installed on C-like drive with Lion-Win64-Shipping.exe
        Path lionDir = Files.createDirectories(dir.resolve("CDrive/Riot Games/2XKO/Live"));
        Path lionExe = Files.createFile(Files.createDirectories(lionDir.resolve("Lion/Binaries/Win64")).resolve("Lion-Win64-Shipping.exe"));
        Files.createFile(lionDir.resolve("Lion.exe"));
        Path lionMeta = Files.createDirectories(metadata.resolve("lion.live"));
        Files.createFile(lionMeta.resolve("lion.live.ok"));
        Files.writeString(lionMeta.resolve("lion.live.product_settings.yaml"),
                "product_install_full_path: \"" + lionDir.toString().replace('\\', '/') + "\"\nshortcut_name: \"2XKO.lnk\"\n");

        // League of Legends installed on D-like drive via RiotClientInstalls.json
        Path lolDir = Files.createDirectories(dir.resolve("DDrive/Riot Games/League of Legends"));
        Path lolExe = Files.createFile(Files.createDirectories(lolDir.resolve("Game")).resolve("League of Legends.exe"));
        Path riotClientDir = Files.createDirectories(dir.resolve("DDrive/Riot Games/Riot Client"));
        Path riotClientExe = Files.createFile(riotClientDir.resolve("RiotClientServices.exe"));
        Files.writeString(programDataRiot.resolve("RiotClientInstalls.json"),
                "{\"associated_client\":{\"" + lolDir.toString().replace("\\", "/") + "/\":\"" + riotClientExe.toString().replace("\\", "/") + "\"},"
                        + "\"rc_live\":\"" + riotClientExe.toString().replace("\\", "/") + "\"}");

        // VALORANT preview-only stub (no .ok/.manifest/.db and no install dir) -> MUST be ignored
        Path valMeta = Files.createDirectories(metadata.resolve("valorant.live"));
        Files.createFile(valMeta.resolve("valorant.live.preview.manifest"));

        // TFT metadata with non-existent standalone directory -> MUST be ignored
        Path tftMeta = Files.createDirectories(metadata.resolve("teamfighttactics.live"));
        Files.createFile(tftMeta.resolve("teamfighttactics.live.ok"));
        Files.writeString(tftMeta.resolve("teamfighttactics.live.product_settings.yaml"),
                "product_install_full_path: \"" + dir.resolve("Missing/TFT").toString().replace('\\', '/') + "\"\n");

        // Legends of Runeterra (bacon) in a custom user folder
        Path customDir = Files.createDirectories(dir.resolve("CustomLibrary"));
        Path lorDir = Files.createDirectories(customDir.resolve("Riot Games/LoR/live"));
        Path lorExe = Files.createFile(Files.createDirectories(lorDir.resolve("Game")).resolve("LoR.exe"));

        List<String> warnings = new ArrayList<>();
        List<Game> found = RiotDetector.riot(programDataRiot, new File[0], List.of(customDir), warnings::add);

        assertTrue(warnings.isEmpty());
        assertEquals(3, found.size());

        Game twoXko = found.stream().filter(g -> g.id().equals("riot:lion")).findFirst().orElseThrow();
        assertEquals("2XKO", twoXko.name());
        assertEquals("Riot Games", twoXko.platform());
        assertEquals(lionExe.toAbsolutePath().normalize().toString(), twoXko.executable());

        Game lol = found.stream().filter(g -> g.id().equals("riot:league_of_legends")).findFirst().orElseThrow();
        assertEquals("League of Legends", lol.name());
        assertEquals(lolExe.toAbsolutePath().normalize().toString(), lol.executable());

        Game lor = found.stream().filter(g -> g.id().equals("riot:bacon")).findFirst().orElseThrow();
        assertEquals("Legends of Runeterra", lor.name());
        assertEquals(lorExe.toAbsolutePath().normalize().toString(), lor.executable());

        // Playtime must match real game executables and ignore Riot Client / Lion bootstrapper
        assertTrue(ProcessMatcher.matches(twoXko, lionExe.toString()));
        assertFalse(ProcessMatcher.matches(twoXko, riotClientExe.toString()));
        assertFalse(ProcessMatcher.matches(twoXko, lionDir.resolve("Lion.exe").toString()));
    }

    @Test
    void loadingBayDetectorFindsMarvelRivalsAndAdditionalGamesIgnoresCacheAndLaunchesCorrectly() throws Exception {
        Path lbRoot = Files.createDirectories(dir.resolve("DDrive/Loading Bay Games"));

        // Marvel Rivals from registry entry
        Path marvelDir = Files.createDirectories(lbRoot.resolve("Marvel Rivals"));
        Files.createDirectories(marvelDir.resolve("loadingbay"));
        Path marvelLauncher = Files.createFile(marvelDir.resolve("MarvelRivals_Launcher.exe"));
        Path marvelExe = Files.createFile(Files.createDirectories(marvelDir.resolve("MarvelGame/Marvel/Binaries/Win64")).resolve("Marvel-Win64-Shipping.exe"));

        // Once Human in Loading Bay Games folder without registry entry
        Path onceHumanDir = Files.createDirectories(lbRoot.resolve("Once Human"));
        Files.createDirectories(onceHumanDir.resolve("loadingbay"));
        Path onceHumanExe = Files.createFile(onceHumanDir.resolve("ONCE_HUMAN.exe"));

        // Cache/empty directory without real game executable -> MUST be ignored
        Files.createDirectories(lbRoot.resolve("cache"));
        Files.createDirectories(Files.createDirectories(lbRoot.resolve("BrokenGame")).resolve("loadingbay"));

        List<LoadingBayDetector.LoadingBayRegistryEntry> regEntries = List.of(
                new LoadingBayDetector.LoadingBayRegistryEntry("31", "Marvel Rivals", marvelDir, "MarvelRivals_Launcher.exe", "MarvelRivals_Launcher.exe,BootstrapPackagedGame,Marvel.exe")
        );

        List<String> warnings = new ArrayList<>();
        List<Game> games = LoadingBayDetector.loadingBay(regEntries, List.of(lbRoot), warnings::add);
        assertTrue(warnings.isEmpty());
        assertEquals(2, games.size());

        Game rivals = games.stream().filter(g -> g.id().equals("loadingbay:31")).findFirst().orElseThrow();
        assertEquals("Marvel Rivals", rivals.name());
        assertEquals("Loading Bay", rivals.platform());
        assertEquals("loadingbay://mygame/?gameId=31", rivals.launchUri());
        assertEquals(marvelExe.toAbsolutePath().normalize().toString(), rivals.executable());

        Game onceHuman = games.stream().filter(g -> g.name().equals("Once Human")).findFirst().orElseThrow();
        assertEquals("Loading Bay", onceHuman.platform());
        assertEquals(onceHumanExe.toAbsolutePath().normalize().toString(), onceHuman.executable());

        // Playtime must track Marvel-Win64-Shipping.exe and NEVER count launchers or crash tools
        assertTrue(ProcessMatcher.matches(rivals, marvelExe.toString()));
        assertFalse(ProcessMatcher.matches(rivals, marvelLauncher.toString()));
        assertFalse(ProcessMatcher.matches(rivals, dir.resolve("Program Files/LoadingBay/LoadingBayLauncher.exe").toString()));
        assertFalse(ProcessMatcher.matches(rivals, marvelDir.resolve("UniCrashReporter.exe").toString()));

        // Verify Launcher builds LoadingBayLauncher.exe command (and never opens browser)
        Path launcherExe = Files.createFile(Files.createDirectories(dir.resolve("Program Files/LoadingBay")).resolve("LoadingBayLauncher.exe"));
        Launcher.SystemProbe probe = new Launcher.SystemProbe() {
            @Override public String registryValue(String key, String name) { return ""; }
            @Override public String env(String key) { return key.equals("ProgramFiles") ? dir.resolve("Program Files").toString() : ""; }
            @Override public List<Path> roots() { return List.of(); }
            @Override public boolean isWindows() { return true; }
            @Override public boolean isRegularFile(Path path) { return Files.isRegularFile(path); }
            @Override public boolean isDirectory(Path path) { return Files.isDirectory(path); }
            @Override public String readString(Path path) throws IOException { return Files.readString(path); }
        };
        List<String> launchedCmd = new ArrayList<>();
        Launcher.Executor exec = new Launcher.Executor() {
            @Override public void startProcess(List<String> command, Path workingDirectory) { launchedCmd.addAll(command); }
            @Override public int shellExecute(String verb, String target, String workingDirectory) { return 42; }
            @Override public void desktopOpen(Path file) {}
            @Override public void browse(URI uri) { fail("Browser must not be called for Loading Bay"); }
        };
        Launcher.LaunchAttempt attempt = Launcher.open(rivals, "", "", I18N, probe, exec);
        assertTrue(attempt.success());
        assertEquals(List.of(launcherExe.toAbsolutePath().normalize().toString(), "loadingbay://mygame/?gameId=31"), launchedCmd);
    }

    @Test
    void libraryMergePreservesExistingHoursFavoritesAndCustomCoversAcrossPlatforms() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        Game existing = new Game("loadingbay:31", "Marvel Rivals", "Loading Bay", "D:/Loading Bay Games/Marvel Rivals",
                "D:/Loading Bay Games/Marvel Rivals/MarvelGame/Marvel/Binaries/Win64/Marvel-Win64-Shipping.exe",
                "loadingbay://mygame/?gameId=31", true, "", 3600, true);
        lib.add(existing);
        lib.settingValue("cover.loadingbay:31", "D:/custom-cover.png");

        Game redetected = new Game("loadingbay:31", "Marvel Rivals", "Loading Bay", "D:/Loading Bay Games/Marvel Rivals",
                "D:/Loading Bay Games/Marvel Rivals/MarvelGame/Marvel/Binaries/Win64/Marvel-Win64-Shipping.exe",
                "loadingbay://mygame/?gameId=31", true, "", 0, false);
        lib.merge(List.of(redetected), true);
        lib.save();

        Library reopened = new Library(dir.resolve("library.properties"));
        Game merged = reopened.get("loadingbay:31");
        assertNotNull(merged);
        assertEquals(3600, merged.seconds());
        assertTrue(merged.favorite());
        assertEquals("Loading Bay", merged.platform());
        assertEquals("D:/custom-cover.png", reopened.setting("cover.loadingbay:31", ""));
    }

    @Test
    void excludesWallpaperEngineFromSteamAndCleansUpExistingDatabaseEntries() throws Exception {
        Path steamRoot = Files.createDirectories(dir.resolve("Steam"));
        Path apps = Files.createDirectories(steamRoot.resolve("steamapps"));
        Files.createDirectories(apps.resolve("common/wallpaper_engine"));
        Files.createDirectories(apps.resolve("common/PortalTwo"));
        Files.writeString(apps.resolve("appmanifest_431960.acf"),
                "\"AppState\" { \"appid\" \"431960\" \"name\" \"Wallpaper Engine\" \"installdir\" \"wallpaper_engine\" \"StateFlags\" \"4\" }");
        Files.writeString(apps.resolve("appmanifest_620.acf"),
                "\"AppState\" { \"appid\" \"620\" \"name\" \"Portal 2\" \"installdir\" \"PortalTwo\" \"StateFlags\" \"4\" }");

        List<String> warnings = new ArrayList<>();
        List<Game> steam = SteamDetector.steam(steamRoot, warnings::add);
        assertEquals(1, steam.size());
        assertEquals("steam:620", steam.getFirst().id());

        Path dbLegacy = dir.resolve("cleanup/library.properties");
        Library lib = new Library(dbLegacy);
        lib.add(new Game("steam:431960", "Wallpaper Engine", "Steam", dir.toString(), "", "steam://run/431960", true, "", 120, false));
        lib.checkpoint(new Session("s1", "steam:431960", 10, 130, 120), 0);
        lib.save();
        // Entries like this exist only in libraries written by Alpha 1-3 (schema v1); migration v2 removes them once.
        try (var c = java.sql.DriverManager.getConnection("jdbc:sqlite:" + lib.databaseFile()); var st = c.createStatement()) {
            st.execute("PRAGMA user_version=1");
        }

        Library reopened = new Library(dbLegacy);
        assertNull(reopened.get("steam:431960"));
        assertTrue(reopened.history("steam:431960").isEmpty());
    }
}
