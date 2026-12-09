package br.com.gameorbit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Installed-game reconciliation after a drive is removed, reconnected or relettered. Everything is synthetic:
 * temporary folders, a simulated set of mounted drives and an isolated database. No real drive, launcher
 * manifest, shortcut or game is touched.
 */
final class InstallReconciliationTest {
    @TempDir Path dir;

    /** Drives mounted in the simulation (upper-case letters). */
    private final Set<Character> mounted = new HashSet<>(List.of('C', 'D', 'E'));
    private final Predicate<Path> drives = p -> {
        Path root = p.getRoot();
        return root == null || root.toString().length() < 2 || root.toString().charAt(1) != ':'
                || mounted.contains(Character.toUpperCase(root.toString().charAt(0)));
    };
    /** Shortcut targets in the simulation, by shortcut file name. */
    private final Map<String, WindowsShortcut.Target> links = new HashMap<>();
    private final WindowsShortcut.Resolver shortcuts = lnk -> links.getOrDefault(lnk.getFileName().toString(), WindowsShortcut.Target.UNREADABLE);

    private static Game steam(String id, String name, String folder) {
        return new Game("steam:" + id, name, "Steam", folder, "", "steam://rungameid/" + id, true, "", 0, false);
    }

    private static Detector.Result healthyScan(Game... found) {
        return new Detector.Result(List.of(found), List.of(), Detector.ALL_DETECTED_PLATFORMS, Set.of(), Set.of());
    }

    private Library library() throws Exception {
        return new Library(Files.createDirectories(dir.resolve("data")).resolve("library.properties"));
    }

    private static long installedCount(Library lib) {
        return lib.snapshot().stream().filter(g -> lib.state(g).available()).count();
    }

    // ---- drive removal and reconnection -------------------------------------------------------

    @Test
    void removedDriveHidesItsGamesWithoutTouchingHistoryAndReconnectionRestoresThem() throws Exception {
        Library lib = library();
        Game onC = steam("10", "On C", "C:\\GameOrbitSimulated\\Steam\\steamapps\\common\\OnC");
        Game onD = steam("20", "On D", "D:\\GameOrbitSimulated\\SteamLibrary\\steamapps\\common\\OnD");
        lib.reconcile(healthyScan(onC, onD), drives, shortcuts);
        lib.checkpoint(new Session("s1", onD.id(), 1_000, 4_600, 3_600), 3_600);
        lib.favorite(onD.id());
        lib.settingValue("cover." + onD.id(), "C:\\GameOrbitSimulated\\art\\cover.png");
        assertEquals(2, installedCount(lib));

        // The SSD is removed: Steam still lists the library but cannot reach it.
        mounted.remove('D');
        lib.reconcile(new Detector.Result(List.of(onC), List.of("Steam library unavailable: D:\\SteamLibrary"),
                Detector.ALL_DETECTED_PLATFORMS, Set.of(Path.of("D:\\GameOrbitSimulated\\SteamLibrary")), Set.of()), drives, shortcuts);
        Game kept = lib.get(onD.id());
        assertEquals(InstallState.UNAVAILABLE, lib.state(kept));
        assertTrue(kept.installed(), "a missing drive is never stored as an uninstall");
        assertEquals(1, installedCount(lib));
        assertEquals(3_600, kept.seconds());
        assertTrue(kept.favorite());
        assertEquals(1, lib.history(onD.id()).size());
        assertEquals("C:\\GameOrbitSimulated\\art\\cover.png", lib.setting("cover." + onD.id(), ""));

        // Reconnected: Steam reads the library again.
        mounted.add('D');
        lib.reconcile(healthyScan(onC, onD), drives, shortcuts);
        assertEquals(InstallState.INSTALLED, lib.state(lib.get(onD.id())));
        assertEquals(2, installedCount(lib));
        assertEquals(2, lib.snapshot().size(), "no duplicate entries");
        assertEquals(3_600, lib.get(onD.id()).seconds());
        assertTrue(lib.get(onD.id()).favorite());
    }

    @Test
    void driveChangeIsReflectedWithoutALauncherScan() throws Exception {
        Library lib = library();
        lib.reconcile(healthyScan(steam("20", "On D", "D:\\GameOrbitSimulated\\Games\\OnD")), drives, shortcuts);
        mounted.remove('D');
        lib.refreshAvailability(drives, shortcuts);
        assertEquals(InstallState.UNAVAILABLE, lib.state(lib.get("steam:20")));
        mounted.add('D');
        lib.refreshAvailability(drives, shortcuts);
        assertEquals(InstallState.INSTALLED, lib.state(lib.get("steam:20")));
    }

    @Test
    void stateIsNeverStoredSoARestartWithTheDriveBackShowsTheGameInstalled() throws Exception {
        Library lib = library();
        lib.reconcile(healthyScan(steam("20", "On D", "D:\\GameOrbitSimulated\\Games\\OnD")), drives, shortcuts);
        mounted.remove('D');
        lib.reconcile(new Detector.Result(List.of(), List.of(), Detector.ALL_DETECTED_PLATFORMS, Set.of(), Set.of()), drives, shortcuts);
        assertEquals(InstallState.UNAVAILABLE, lib.state(lib.get("steam:20")));
        lib.save();

        Library reopened = library();
        assertTrue(reopened.get("steam:20").installed());
        mounted.add('D');
        reopened.refreshAvailability(drives, shortcuts);
        assertEquals(InstallState.INSTALLED, reopened.state(reopened.get("steam:20")));
        assertEquals("v" + GameDatabase.SCHEMA_VERSION, reopened.schemaVersion(), "no schema change");
    }

    @Test
    void changedDriveLetterUpdatesThePathOfTheSameGame() throws Exception {
        Library lib = library();
        lib.reconcile(healthyScan(steam("30", "Moved", "D:\\GameOrbitSimulated\\SteamLibrary\\steamapps\\common\\Moved")), drives, shortcuts);
        lib.checkpoint(new Session("s", "steam:30", 1, 601, 600), 600);
        mounted.remove('D');
        mounted.add('F');
        lib.reconcile(healthyScan(steam("30", "Moved", "F:\\GameOrbitSimulated\\SteamLibrary\\steamapps\\common\\Moved")), drives, shortcuts);
        Game g = lib.get("steam:30");
        assertEquals("F:\\GameOrbitSimulated\\SteamLibrary\\steamapps\\common\\Moved", g.folder());
        assertEquals(InstallState.INSTALLED, lib.state(g));
        assertEquals(600, g.seconds());
        assertEquals(1, lib.snapshot().size());
    }

    @Test
    void reusedDriveLetterWithoutTheLibraryFolderIsUnavailableNotInstalled() throws Exception {
        Library lib = library();
        lib.reconcile(healthyScan(steam("31", "Old SSD", dir.resolve("old-ssd\\steamapps\\common\\Game").toString())), drives, shortcuts);
        // A different drive now has this letter: the library folder does not exist on it.
        Path missingLibrary = dir.resolve("old-ssd");
        lib.reconcile(new Detector.Result(List.of(), List.of(), Detector.ALL_DETECTED_PLATFORMS, Set.of(missingLibrary), Set.of()), drives, shortcuts);
        assertEquals(InstallState.UNAVAILABLE, lib.state(lib.get("steam:31")));
        assertTrue(lib.get("steam:31").installed());
    }

    @Test
    void anotherInstallationKeepsTheGameAvailable() throws Exception {
        Library lib = library();
        lib.reconcile(healthyScan(steam("40", "Twice", "D:\\GameOrbitSimulated\\SteamLibrary\\steamapps\\common\\Twice")), drives, shortcuts);
        mounted.remove('D');
        // The D: copy is gone, the C: copy is found: the found installation wins.
        lib.reconcile(new Detector.Result(List.of(steam("40", "Twice", "C:\\GameOrbitSimulated\\Steam\\steamapps\\common\\Twice")), List.of(),
                Detector.ALL_DETECTED_PLATFORMS, Set.of(Path.of("D:\\GameOrbitSimulated\\SteamLibrary")), Set.of("steam:40")), drives, shortcuts);
        assertEquals(InstallState.INSTALLED, lib.state(lib.get("steam:40")));
        assertEquals("C:\\GameOrbitSimulated\\Steam\\steamapps\\common\\Twice", lib.get("steam:40").folder());

        // Detection order: the first reachable copy is the one kept.
        Detector.Result merged = DetectionRunner.run(List.of(
                fixed("Steam", steam("41", "Dup", "C:\\GameOrbitSimulated\\A\\steamapps\\common\\Dup")),
                fixed("Epic Games", steam("41", "Dup", "E:\\GameOrbitSimulated\\B\\steamapps\\common\\Dup"))), new PlatformDetector.Context(List.of()));
        assertEquals(1, merged.games().size());
    }

    private static PlatformDetector fixed(String platform, Game game) {
        return new PlatformDetector() {
            @Override public String platform() { return platform; }
            @Override public PlatformScan scan(Context c) {
                return new PlatformScan(platform, List.of(game), List.of(), true, Set.of(), Set.of());
            }
        };
    }

    // ---- uninstall, reinstall, failures -------------------------------------------------------

    @Test
    void uninstallAndReinstallKeepTheOriginalRecord() throws Exception {
        Library lib = library();
        Game g = steam("50", "Gone", "C:\\GameOrbitSimulated\\Steam\\steamapps\\common\\Gone");
        lib.reconcile(healthyScan(g), drives, shortcuts);
        lib.checkpoint(new Session("s", g.id(), 1, 121, 120), 120);
        lib.reconcile(healthyScan(), drives, shortcuts);
        assertEquals(InstallState.NOT_INSTALLED, lib.state(lib.get(g.id())));
        assertEquals(0, installedCount(lib));
        lib.reconcile(healthyScan(steam("50", "Gone", "E:\\GameOrbitSimulated\\Other\\steamapps\\common\\Gone")), drives, shortcuts);
        assertEquals(InstallState.INSTALLED, lib.state(lib.get(g.id())));
        assertEquals(120, lib.get(g.id()).seconds());
        assertEquals(1, lib.history(g.id()).size());
    }

    @Test
    void incompleteOrFailedScansNeverUninstall() throws Exception {
        Library lib = library();
        Game g = new Game("epic:x", "Epic game", "Epic Games", "C:\\GameOrbitSimulated\\Epic\\X", "C:\\GameOrbitSimulated\\Epic\\X\\x.exe", "", true, "", 10, false);
        lib.reconcile(healthyScan(g), drives, shortcuts);
        // Epic could not be read at all (platform not healthy).
        lib.reconcile(new Detector.Result(List.of(), List.of("Epic: access denied"), Set.of("Steam"), Set.of(), Set.of()), drives, shortcuts);
        Game kept = lib.get(g.id());
        assertTrue(kept.installed());
        assertEquals(InstallState.UNKNOWN, lib.state(kept));
        assertTrue(lib.state(kept).available(), "unverified games stay with the installed ones");
        // The legacy incomplete merge keeps it too.
        lib.merge(List.of(), false);
        assertTrue(lib.get(g.id()).installed());
    }

    @Test
    void temporaryAccessFailureOnAnExistingLibraryIsUnknownNotUnavailable() throws Exception {
        Path library = Files.createDirectories(dir.resolve("lib\\steamapps\\common\\Locked"));
        Library lib = library();
        lib.reconcile(healthyScan(steam("60", "Locked", library.toString())), drives, shortcuts);
        lib.reconcile(new Detector.Result(List.of(), List.of("Steam (lib): access denied"), Detector.ALL_DETECTED_PLATFORMS,
                Set.of(dir.resolve("lib")), Set.of()), drives, shortcuts);
        assertEquals(InstallState.UNKNOWN, lib.state(lib.get("steam:60")));
        assertTrue(lib.get("steam:60").installed());
    }

    @Test
    void aFailingDriveCheckNeverHidesAGame() throws Exception {
        Library lib = library();
        lib.reconcile(healthyScan(steam("61", "X", unusedDrive() + "\\X")), drives, shortcuts);
        lib.refreshAvailability(p -> { throw new IllegalStateException("device busy"); }, shortcuts);
        assertEquals(InstallState.INSTALLED, lib.state(lib.get("steam:61")));
    }

    // ---- launcher manifests (real detector code, synthetic files) ------------------------------

    @Test
    void staleSteamManifestsOnRemovedOrPresentDrives() throws Exception {
        String gone = unusedDrive();
        Path root = Files.createDirectories(dir.resolve("Steam"));
        Path apps = Files.createDirectories(root.resolve("steamapps"));
        Files.createDirectories(apps.resolve("common").resolve("Here"));
        Files.writeString(apps.resolve("libraryfolders.vdf"), "\"libraryfolders\" { \"0\" { \"path\" \"" + root.toString().replace("\\", "\\\\")
                + "\" } \"1\" { \"path\" \"" + gone + "\\\\SteamLibrary\" } }");
        Files.writeString(apps.resolve("appmanifest_1.acf"), "\"AppState\" { \"appid\" \"1\" \"name\" \"Here\" \"installdir\" \"Here\" \"StateFlags\" \"4\" }");
        // Stale manifest: the folder was deleted but the manifest stayed.
        Files.writeString(apps.resolve("appmanifest_2.acf"), "\"AppState\" { \"appid\" \"2\" \"name\" \"Stale\" \"installdir\" \"Stale\" \"StateFlags\" \"4\" }");

        Set<Path> unavailable = new LinkedHashSet<>();
        Set<String> uncertain = new LinkedHashSet<>();
        AtomicBoolean healthy = new AtomicBoolean(true);
        List<Game> found = SteamDetector.steam(root, w -> {}, unavailable, uncertain, healthy);
        assertEquals(List.of("steam:1"), found.stream().map(Game::id).toList());
        assertTrue(healthy.get());
        assertTrue(unavailable.stream().anyMatch(p -> p.toString().startsWith(gone)));

        Library lib = library();
        lib.reconcile(healthyScan(found.getFirst(), steam("2", "Stale", apps.resolve("common\\Stale").toString()),
                steam("3", "On removed SSD", gone + "\\SteamLibrary\\steamapps\\common\\Far")), Detector::isDriveRootAvailable, shortcuts);
        lib.reconcile(new Detector.Result(found, List.of(), Detector.ALL_DETECTED_PLATFORMS, unavailable, uncertain), Detector::isDriveRootAvailable, shortcuts);
        assertEquals(InstallState.INSTALLED, lib.state(lib.get("steam:1")));
        assertEquals(InstallState.NOT_INSTALLED, lib.state(lib.get("steam:2")));
        assertEquals(InstallState.UNAVAILABLE, lib.state(lib.get("steam:3")));
    }

    @Test
    void staleEpicManifestOnARemovedDriveIsUnavailable() throws Exception {
        String gone = unusedDrive();
        Path manifests = Files.createDirectories(dir.resolve("Manifests"));
        Files.writeString(manifests.resolve("a.item"), "{\"AppName\":\"Far\",\"DisplayName\":\"Far\",\"InstallLocation\":\""
                + gone.replace("\\", "\\\\") + "\\\\Epic\\\\Far\",\"LaunchExecutable\":\"far.exe\"}");
        Set<Path> unavailable = new LinkedHashSet<>();
        Set<String> uncertain = new LinkedHashSet<>();
        assertTrue(EpicDetector.epic(manifests, w -> {}, unavailable, uncertain, new AtomicBoolean(true)).isEmpty());
        assertEquals(Set.of("epic:Far"), uncertain);

        Library lib = library();
        lib.reconcile(healthyScan(new Game("epic:Far", "Far", "Epic Games", gone + "\\Epic\\Far", gone + "\\Epic\\Far\\far.exe", "", true, "", 0, true)),
                Detector::isDriveRootAvailable, shortcuts);
        lib.reconcile(new Detector.Result(List.of(), List.of(), Detector.ALL_DETECTED_PLATFORMS, unavailable, uncertain), Detector::isDriveRootAvailable, shortcuts);
        assertEquals(InstallState.UNAVAILABLE, lib.state(lib.get("epic:Far")));
        assertTrue(lib.get("epic:Far").favorite());
    }

    @Test
    void microsoftStoreAndLauncherManagedGamesStayInstalled() throws Exception {
        Library lib = library();
        Game store = new Game("xbox:solitaire", "Solitaire", "Xbox", existing(dir, "Solitaire_1.0_x64"), "",
                "shell:AppsFolder\\Solitaire!App", true, "", 0, false);
        Game launcher = new Game("xbox:cloudonly", "Launcher only", "Xbox", "", "", "ms-xbl-xyz://launch", true, "", 0, false);
        lib.reconcile(healthyScan(store, launcher), drives, shortcuts);
        assertEquals(InstallState.INSTALLED, lib.state(lib.get(store.id())));
        assertEquals(InstallState.INSTALLED, lib.state(lib.get(launcher.id())), "no file system path is not evidence of removal");
        mounted.remove('D');
        lib.refreshAvailability(drives, shortcuts);
        assertEquals(InstallState.INSTALLED, lib.state(lib.get(launcher.id())));
    }

    // ---- manual games and shortcuts ------------------------------------------------------------

    @Test
    void manualGamesArePreservedAndFollowTheirFile() throws Exception {
        Path exe = Files.writeString(Files.createDirectories(dir.resolve("Manual")).resolve("game.exe"), "MZ");
        Library lib = library();
        Game manual = new Game("local:1", "Manual", "Local", exe.getParent().toString(), exe.toString(), "", true, "", 900, true);
        lib.add(manual);
        lib.reconcile(healthyScan(), drives, shortcuts);
        assertEquals(InstallState.INSTALLED, lib.state(lib.get("local:1")));
        Files.delete(exe);
        lib.reconcile(healthyScan(), drives, shortcuts);
        assertEquals(InstallState.NOT_INSTALLED, lib.state(lib.get("local:1")));
        assertNotNull(lib.get("local:1"), "manual games are never removed");
        Files.writeString(exe, "MZ");
        lib.reconcile(healthyScan(), drives, shortcuts);
        assertEquals(InstallState.INSTALLED, lib.state(lib.get("local:1")));
        assertEquals(900, lib.get("local:1").seconds());

        Game onD = new Game("local:2", "Manual on D", "Local", "D:\\GameOrbitSimulated\\Games\\M", "D:\\GameOrbitSimulated\\Games\\M\\m.exe", "", true, "", 0, false);
        lib.add(onD);
        mounted.remove('D');
        lib.reconcile(healthyScan(), drives, shortcuts);
        assertTrue(lib.get("local:2").installed(), "not stored as uninstalled while its drive is missing");
        assertEquals(InstallState.UNAVAILABLE, lib.state(lib.get("local:2")));
    }

    @Test
    void desktopShortcutsAreOnlyEvidenceThroughTheirTarget() throws Exception {
        Path desktop = Files.createDirectories(dir.resolve("Desktop"));
        Path target = Files.writeString(Files.createDirectories(dir.resolve("Real")).resolve("real.exe"), "MZ");
        Map<String, Game> games = new LinkedHashMap<>();
        for (String name : List.of("valid", "removedDrive", "missingTarget", "launcherUri", "damaged")) {
            Path lnk = Files.writeString(desktop.resolve(name + ".lnk"), "L");
            games.put(name, new Game("local:" + name, name, "Local", "", lnk.toString(), "", true, "", 60, false));
        }
        links.put("valid.lnk", new WindowsShortcut.Target(WindowsShortcut.Kind.FILE, target));
        links.put("removedDrive.lnk", new WindowsShortcut.Target(WindowsShortcut.Kind.FILE, Path.of("D:\\GameOrbitSimulated\\Games\\Old\\old.exe")));
        links.put("missingTarget.lnk", new WindowsShortcut.Target(WindowsShortcut.Kind.FILE, dir.resolve("Deleted\\gone.exe")));
        links.put("launcherUri.lnk", WindowsShortcut.Target.NO_PATH);
        // damaged.lnk is not in the map: unreadable

        Library lib = library();
        games.values().forEach(lib::add);
        mounted.remove('D');
        lib.reconcile(healthyScan(), drives, shortcuts);
        assertEquals(InstallState.INSTALLED, lib.state(lib.get("local:valid")));
        assertEquals(InstallState.UNAVAILABLE, lib.state(lib.get("local:removedDrive")));
        assertEquals(InstallState.NOT_INSTALLED, lib.state(lib.get("local:missingTarget")));
        assertEquals(InstallState.UNKNOWN, lib.state(lib.get("local:launcherUri")), "a link that opens no detected game is never \"installed\"");
        assertEquals(InstallState.UNKNOWN, lib.state(lib.get("local:damaged")));
        for (Game g : games.values()) {
            assertTrue(Files.exists(Path.of(g.executable())), "shortcuts are never deleted or changed");
            assertEquals(60, lib.get(g.id()).seconds());
        }
        assertEquals("L", Files.readString(desktop.resolve("valid.lnk")));
        assertEquals(WindowsShortcut.Kind.NO_PATH, WindowsShortcut.target("steam://rungameid/10").kind());
        assertEquals(WindowsShortcut.Kind.NO_PATH, WindowsShortcut.target("relative\\x.exe").kind());
        assertEquals(WindowsShortcut.Kind.FILE, WindowsShortcut.target("D:\\GameOrbitSimulated\\Games\\x.exe").kind());
    }

    // ---- counts and Storage --------------------------------------------------------------------

    @Test
    void countsAndStorageAgreeWithTheLibrary() throws Exception {
        Library lib = library();
        lib.reconcile(healthyScan(steam("1", "C game", "C:\\GameOrbitSimulated\\S\\steamapps\\common\\A"), steam("2", "D game", "D:\\GameOrbitSimulated\\S\\steamapps\\common\\B"),
                steam("3", "E game", "E:\\GameOrbitSimulated\\S\\steamapps\\common\\C")), drives, shortcuts);
        lib.add(steam("4", "Old", "C:\\GameOrbitSimulated\\S\\steamapps\\common\\Old").withInstalled(false));
        mounted.remove('D');
        lib.refreshAvailability(drives, shortcuts);
        assertEquals(Map.of(InstallState.INSTALLED, 2, InstallState.UNAVAILABLE, 1, InstallState.NOT_INSTALLED, 1), lib.stateCounts());
        Set<String> storageInstalled = new TreeSet<>();
        for (Game g : lib.availabilityView()) if (g.installed()) storageInstalled.add(g.id());
        Set<String> libraryInstalled = new TreeSet<>();
        for (Game g : lib.snapshot()) if (lib.state(g).available()) libraryInstalled.add(g.id());
        assertEquals(libraryInstalled, storageInstalled);
        assertEquals(Set.of("steam:1", "steam:3"), storageInstalled);
        assertTrue(lib.get("steam:2").installed(), "Storage's view changes nothing in the library");
    }

    @Test
    void restoreRecomputesAvailabilityForTheRestoredGames() throws Exception {
        Library lib = library();
        lib.reconcile(healthyScan(steam("70", "Gone drive", "Q:\\NoSuchLibrary\\steamapps\\common\\G")), p -> true, shortcuts);
        Path backup = Files.createDirectories(dir.resolve("bk")).resolve("library.db");
        lib.backup(backup);
        lib.restore(backup);
        InstallState s = lib.state(lib.get("steam:70"));
        assertEquals(Detector.isDriveRootAvailable(Path.of("Q:\\")) ? InstallState.INSTALLED : InstallState.UNAVAILABLE, s);
    }

    /** A drive letter that is not mounted on this machine, e.g. "Q:". */
    /**
     * A Store package folder that exists. Tests must not rely on C:\Program Files\WindowsApps being
     * unreadable: it is readable for administrators (CI runners), where a missing folder means removed.
     */
    static String existing(Path dir, String name) throws java.io.IOException {
        return Files.createDirectories(dir.resolve("WindowsApps").resolve(name)).toString();
    }

    static String unusedDrive() {
        Set<Character> used = new HashSet<>();
        File[] roots = File.listRoots();
        if (roots != null) for (File r : roots) used.add(Character.toUpperCase(r.getPath().charAt(0)));
        for (char c = 'Z'; c >= 'G'; c--) if (!used.contains(c)) return c + ":";
        throw new IllegalStateException("no free drive letter");
    }
}
