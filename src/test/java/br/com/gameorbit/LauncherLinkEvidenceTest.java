package br.com.gameorbit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A launcher link (URI, Store app id, launcher executable with arguments) is never proof of an installation:
 * it only takes the state of the detected game it opens. Synthetic data only.
 */
final class LauncherLinkEvidenceTest {
    @TempDir Path dir;

    private final Set<Character> mounted = new HashSet<>(List.of('C', 'D'));
    private final Predicate<Path> drives = p -> {
        Path root = p.getRoot();
        return root == null || root.toString().length() < 2 || root.toString().charAt(1) != ':'
                || mounted.contains(Character.toUpperCase(root.toString().charAt(0)));
    };
    private final Map<String, WindowsShortcut.Target> links = new HashMap<>();
    private final WindowsShortcut.Resolver shortcuts = lnk -> links.getOrDefault(lnk.getFileName().toString(), WindowsShortcut.Target.UNREADABLE);

    private static final String SOLITAIRE_AUMID = "shell:AppsFolder\\Microsoft.MicrosoftSolitaireCollection_8wekyb3d8bbwe!App";

    private Game shortcut(String name, WindowsShortcut.Target target) throws Exception {
        Path lnk = Files.writeString(Files.createDirectories(dir.resolve("Desktop")).resolve(name + ".lnk"), "L");
        links.put(name + ".lnk", target);
        return new Game("local:" + name, name, "Local", "", lnk.toString(), "", true, "", 0, false);
    }

    private static WindowsShortcut.Target uri(String location) {
        return new WindowsShortcut.Target(WindowsShortcut.Kind.NO_PATH, null, "", location);
    }

    @Test
    void linksFollowTheDetectedGameTheyOpen() throws Exception {
        Path steamExe = Files.writeString(Files.createDirectories(dir.resolve("Steam")).resolve("steam.exe"), "MZ");
        Path riotExe = Files.writeString(Files.createDirectories(dir.resolve("Riot Client")).resolve("RiotClientServices.exe"), "MZ");
        Path explorer = Files.writeString(Files.createDirectories(dir.resolve("Windows")).resolve("explorer.exe"), "MZ");
        Path deletedLauncher = dir.resolve("Old\\EpicGamesLauncher.exe");

        Library lib = new Library(Files.createDirectories(dir.resolve("data")).resolve("library.properties"));
        Map<String, Game> manual = new LinkedHashMap<>();
        for (Game g : List.of(
                shortcut("steamUri", uri("steam://rungameid/10")),
                shortcut("steamUriOnRemovedDrive", uri("steam://rungameid/20")),
                shortcut("steamUriPrefix", uri("steam://rungameid/1")),
                shortcut("steamApplaunch", new WindowsShortcut.Target(WindowsShortcut.Kind.FILE, steamExe, "-applaunch 10", "")),
                shortcut("steamApplaunchUnknown", new WindowsShortcut.Target(WindowsShortcut.Kind.FILE, steamExe, "-applaunch 999", "")),
                shortcut("epicNotInstalled", uri("com.epicgames.launcher://apps/fn%3A4fe75bbc5a674f4f9b356b5c90567da5%3AFortnite?action=launch&silent=true")),
                shortcut("store", uri(SOLITAIRE_AUMID)),
                shortcut("storeViaExplorer", new WindowsShortcut.Target(WindowsShortcut.Kind.FILE, explorer, SOLITAIRE_AUMID, "")),
                shortcut("riot", new WindowsShortcut.Target(WindowsShortcut.Kind.FILE, riotExe, "--launch-product=league_of_legends --launch-patchline=live", "")),
                shortcut("loadingBay", uri("loadingbay://mygame/?gameId=31")),
                shortcut("website", uri("https://example.com/play")),
                shortcut("launcherOnly", new WindowsShortcut.Target(WindowsShortcut.Kind.FILE, steamExe, "", "")),
                shortcut("launcherDeleted", new WindowsShortcut.Target(WindowsShortcut.Kind.FILE, deletedLauncher, "com.epicgames.launcher://apps/X?action=launch", "")))) {
            manual.put(g.name(), g);
            lib.add(g);
        }
        // A manual game added as steam.exe itself, with the arguments stored in its settings.
        Game exeWithArgs = new Game("local:exeArgs", "exeArgs", "Local", steamExe.getParent().toString(), steamExe.toString(), "", true, "", 0, false);
        lib.add(exeWithArgs);
        lib.settingValue("args.local:exeArgs", "-applaunch 20");

        Game steam10 = new Game("steam:10", "Ten", "Steam", "C:\\GameOrbitSimulated\\Steam\\steamapps\\common\\Ten", "", "steam://rungameid/10", true, "", 0, false);
        Game steam20 = new Game("steam:20", "Twenty", "Steam", "D:\\GameOrbitSimulated\\SteamLibrary\\steamapps\\common\\Twenty", "", "steam://rungameid/20", true, "", 0, false);
        Game solitaire = new Game("xbox:microsoft.microsoftsolitairecollection", "Solitaire", "Xbox", InstallReconciliationTest.existing(dir, "Solitaire"), "", SOLITAIRE_AUMID, true, "", 0, false);
        Game lol = new Game("riot:league_of_legends", "League of Legends", "Riot Games", "D:\\GameOrbitSimulated\\Riot Games\\League of Legends", "D:\\GameOrbitSimulated\\Riot Games\\League of Legends\\Game\\League of Legends.exe", "", true, "", 0, false);
        Game marvel = new Game("loadingbay:31", "Marvel Rivals", "Loading Bay", "D:\\GameOrbitSimulated\\Loading Bay Games\\Marvel Rivals", "", "loadingbay://mygame/?gameId=31", true, "", 0, false);
        mounted.remove('D');
        lib.reconcile(new Detector.Result(List.of(steam10, solitaire), List.of(), Detector.ALL_DETECTED_PLATFORMS,
                Set.of(Path.of("D:\\GameOrbitSimulated\\SteamLibrary")), Set.of()), drives, shortcuts);
        // D: games known from before the drive was removed.
        lib.add(steam20);
        lib.add(lol);
        lib.add(marvel);
        lib.refreshAvailability(drives, shortcuts);

        Map<String, InstallState> expected = new LinkedHashMap<>();
        expected.put("steamUri", InstallState.INSTALLED);
        expected.put("steamUriOnRemovedDrive", InstallState.UNAVAILABLE);
        expected.put("steamUriPrefix", InstallState.NOT_INSTALLED);       // steam:1 is not steam:10, and Steam was read fully
        expected.put("steamApplaunch", InstallState.INSTALLED);
        expected.put("steamApplaunchUnknown", InstallState.NOT_INSTALLED);
        expected.put("epicNotInstalled", InstallState.NOT_INSTALLED);     // Epic read fully, Fortnite not listed
        expected.put("store", InstallState.INSTALLED);
        expected.put("storeViaExplorer", InstallState.INSTALLED);
        expected.put("riot", InstallState.UNAVAILABLE);
        expected.put("loadingBay", InstallState.UNAVAILABLE);
        expected.put("website", InstallState.UNKNOWN);
        expected.put("launcherOnly", InstallState.UNKNOWN);               // the launcher exists, which says nothing about a game
        expected.put("launcherDeleted", InstallState.NOT_INSTALLED);
        expected.forEach((name, state) -> assertEquals(state, lib.state(lib.get(manual.get(name).id())), name));
        assertEquals(InstallState.UNAVAILABLE, lib.state(lib.get("local:exeArgs")), "arguments stored in settings count too");

        // Without a complete Epic reading, an unknown Epic link is unverified, not uninstalled.
        lib.reconcile(new Detector.Result(List.of(steam10, solitaire), List.of("Epic: failed"), Set.of("Steam", "Xbox"),
                Set.of(), Set.of()), drives, shortcuts);
        assertEquals(InstallState.UNKNOWN, lib.state(lib.get("local:epicNotInstalled")));

        // D: comes back and the launchers list its games again: links to them follow.
        mounted.add('D');
        lib.refreshAvailability(drives, shortcuts);
        assertEquals(InstallState.UNKNOWN, lib.state(lib.get("local:riot")), "Riot was not read by the last scan");
        lib.reconcile(new Detector.Result(List.of(steam10, steam20, solitaire, lol, marvel), List.of(), Detector.ALL_DETECTED_PLATFORMS,
                Set.of(), Set.of()), drives, shortcuts);
        assertEquals(InstallState.INSTALLED, lib.state(lib.get("local:riot")));
        assertEquals(InstallState.INSTALLED, lib.state(lib.get("local:steamUriOnRemovedDrive")));
    }

    @Test
    void linkParsing() {
        List<Game> none = List.of();
        assertEquals(Optional.of("steam:620"), LauncherLink.gameId("steam://rungameid/620", none));
        assertEquals(Optional.of("steam:620"), LauncherLink.gameId("steam://run/620//", none));
        assertEquals(Optional.of("steam:620"), LauncherLink.gameId("-silent -applaunch 620 -novid", none));
        assertEquals(Optional.of("epic:Fortnite"), LauncherLink.gameId("com.epicgames.launcher://apps/fn%3Aabc%3AFortnite?action=launch", none));
        assertEquals(Optional.of("epic:Sugar"), LauncherLink.gameId("com.epicgames.launcher://apps/Sugar?action=launch", none));
        assertEquals(Optional.of("riot:valorant"), LauncherLink.gameId("--launch-product=VALORANT --launch-patchline=live", none));
        assertEquals(Optional.of("loadingbay:31"), LauncherLink.gameId("loadingbay://mygame/?gameId=31", none));
        assertEquals(Optional.of("xbox:microsoft.minecraftuwp"), LauncherLink.gameId("shell:AppsFolder\\Microsoft.MinecraftUWP_8wekyb3d8bbwe!App", none));
        assertEquals(Optional.empty(), LauncherLink.gameId("https://example.com", none));
        assertEquals(Optional.empty(), LauncherLink.gameId("", none));
        assertTrue(LauncherLink.containsLink("steam://rungameid/10", "steam://rungameid/10"));
        assertFalse(LauncherLink.containsLink("steam://rungameid/100", "steam://rungameid/10"));
        assertTrue(LauncherLink.isLauncherExecutable("Steam.exe"));
        assertFalse(LauncherLink.isLauncherExecutable("game.exe"));
        assertEquals("Epic Games", LauncherLink.platformOf("epic:x"));
        assertEquals("", LauncherLink.platformOf("local:x"));
        // Exact launch URI of a detected game wins (Store ids are slugs that may differ from the family name).
        Game custom = new Game("xbox:some_game", "Some game", "Xbox", "", "", "shell:AppsFolder\\Pub.SomeGame_abcdefghijklm!Game", true, "", 0, false);
        assertEquals(Optional.of("xbox:some_game"), LauncherLink.gameId("shell:AppsFolder\\Pub.SomeGame_abcdefghijklm!Game", List.of(custom)));
        assertEquals(WindowsShortcut.Kind.NO_PATH, WindowsShortcut.target("shell:AppsFolder\\X_abcdefghijklm!App").kind());
        assertEquals("steam://rungameid/1", WindowsShortcut.target("steam://rungameid/1").location());
    }
}
