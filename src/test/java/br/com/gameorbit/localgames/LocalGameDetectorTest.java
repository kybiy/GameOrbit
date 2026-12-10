package br.com.gameorbit.localgames;

import br.com.gameorbit.Game;
import br.com.gameorbit.localgames.LocalCandidate.Confidence;
import br.com.gameorbit.localgames.LocalCandidate.Signal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static br.com.gameorbit.localgames.LocalFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

/** Detection of games outside the supported launchers, on synthetic installations only. */
class LocalGameDetectorTest {
    @TempDir Path dir;
    private final FakeSources sources = new FakeSources();
    private final FakeMetadata meta = new FakeMetadata();

    private LocalGameDetector.Config config() {
        return new LocalGameDetector.Config(3000, 400, List.of(dir.resolve("Windows")));
    }

    private LocalGameDetector.Result scan(Set<String> rejected, Game... known) {
        return new LocalGameDetector(sources, meta, config())
                .scan(new GameIdentity.Index(List.of(known)), rejected::contains, () -> false);
    }

    private LocalGameDetector.Result scan() {
        return scan(Set.of());
    }

    private static LocalCandidate byName(LocalGameDetector.Result r, String name) {
        return r.candidates().stream().filter(c -> c.displayName().equals(name)).findFirst().orElse(null);
    }

    @Test
    void aUnityGameWithShortcutAndUninstallEntryIsHighConfidence() throws Exception {
        Path root = dir.resolve("Games/Cool Game");
        Path exe = exe(root.resolve("CoolGame.exe"));
        touch(root.resolve("UnityPlayer.dll"));
        Files.createDirectories(root.resolve("CoolGame_Data/Managed"));
        meta.put(exe, "Cool Game", "Tiny Studio");
        sources.shortcuts.add(new LocalGameSources.ShortcutRef(dir.resolve("Desktop/Cool Game.lnk"), exe, false, false));
        sources.uninstall.add(new LocalGameSources.UninstallEntry("Cool Game", "Tiny Studio", root, exe));
        var r = scan();
        assertEquals(1, r.candidates().size());
        LocalCandidate c = r.candidates().get(0);
        assertEquals(Confidence.HIGH, c.confidence());
        assertEquals("Cool Game", c.displayName());
        assertEquals(Optional.of(GameEngine.UNITY), c.engine());
        assertTrue(c.reasons().containsAll(List.of(Signal.ENGINE_LAYOUT, Signal.SHORTCUT, Signal.UNINSTALL_ENTRY, Signal.VERSION_INFO)));
        assertEquals(root, c.installDir(), "the install root, not just the executable's folder");
    }

    @Test
    void unrealProjectsAreRecognisedAndRootedAboveTheBinaries() throws Exception {
        Path root = dir.resolve("Games/Big Game");
        exe(root.resolve("BigGame/Binaries/Win64/BigGame-Win64-Shipping.exe"));
        touch(root.resolve("BigGame/Content/Paks/pakchunk0.pak"));
        Files.createDirectories(root.resolve("Engine/Binaries"));
        sources.folders.add(dir.resolve("Games"));
        var r = scan();
        assertEquals(1, r.candidates().size());
        LocalCandidate c = r.candidates().get(0);
        assertEquals(Optional.of(GameEngine.UNREAL), c.engine());
        assertEquals(Confidence.MEDIUM, c.confidence(), "engine layout + games folder, no shortcut: ask the user");
        assertEquals(root, c.installDir());
        assertEquals("Big Game", c.displayName());
    }

    @Test
    void godotAndGameMakerLayoutsCount() throws Exception {
        Path godot = dir.resolve("Games/Pixel Quest");
        exe(godot.resolve("PixelQuest.exe"));
        touch(godot.resolve("PixelQuest.pck"));
        Path gm = dir.resolve("Games/Retro Run");
        exe(gm.resolve("RetroRun.exe"));
        touch(gm.resolve("data.win"));
        sources.folders.add(dir.resolve("Games"));
        var r = scan();
        assertEquals(Optional.of(GameEngine.GODOT), byName(r, "Pixel Quest").engine());
        assertEquals(Optional.of(GameEngine.GAMEMAKER), byName(r, "Retro Run").engine());
    }

    @Test
    void helpersInstallersAndRedistributablesAreNeverOffered() throws Exception {
        Path root = dir.resolve("Games/Foo");
        Path game = exe(root.resolve("Foo.exe"));
        exe(root.resolve("UnityCrashHandler64.exe"));
        exe(root.resolve("unins000.exe"));
        exe(root.resolve("Foo_Setup.exe"));
        exe(root.resolve("_CommonRedist/vc_redist.x64.exe"));
        exe(root.resolve("EasyAntiCheat_Setup.exe"));
        exe(root.resolve("FooLauncher.exe"));
        meta.put(game, "Foo", "Studio");
        sources.folders.add(dir.resolve("Games"));
        var r = scan();
        assertEquals(1, r.candidates().size());
        assertEquals(game, r.candidates().get(0).exe());
        assertTrue(r.stats().helpers() >= 4, "helpers were seen and rejected: " + r.stats());
        assertTrue(r.candidates().get(0).alternatives().isEmpty(), "helpers are not offered as alternatives either");
    }

    @Test
    void consoleToolsFilesThatAreNotProgramsAndSystemFoldersAreExcluded() throws Exception {
        Path tool = exe(dir.resolve("Games/CliTool/tool.exe"), CONSOLE, 0);
        Path fake = touch(dir.resolve("Games/Fake/fake.exe"));
        Path sys = exe(dir.resolve("Windows/System32/notepadish.exe"));
        Path store = exe(dir.resolve("Program Files/WindowsApps/Some.App_1.0/app.exe"));
        Path steam = exe(dir.resolve("Steam/steamapps/common/Valve Game/vg.exe"));
        for (Path p : List.of(tool, fake, sys, store, steam)) {
            sources.shortcuts.add(new LocalGameSources.ShortcutRef(dir.resolve("Desktop/" + p.getFileName() + ".lnk"), p, false, false));
        }
        sources.folders.add(dir.resolve("Games"));
        var r = scan();
        assertTrue(r.candidates().isEmpty(), r.candidates().toString());
        assertTrue(r.stats().excluded() >= 4, r.stats().toString());
    }

    @Test
    void gamesAlreadyInTheLibraryAreNeverDuplicated() throws Exception {
        Path steamGame = exe(dir.resolve("Library/Elden/eldenring.exe"));
        Path nested = exe(dir.resolve("Games/Known Game/bin/known.exe"));
        meta.put(steamGame, "Elden", "FromSoftware").put(nested, "Known Game", "X");
        sources.shortcuts.add(new LocalGameSources.ShortcutRef(dir.resolve("a.lnk"), steamGame, false, false));
        sources.folders.add(dir.resolve("Games"));
        Game byExe = new Game("steam:1245620", "Elden Ring", "Steam", "", steamGame.toString(), "steam://rungameid/1245620", true, "", 0, false);
        Game byFolder = new Game("epic:x", "Known Game (Epic)", "Epic Games", dir.resolve("Games/Known Game").toString(), "", "", true, "", 0, false);
        var r = scan(Set.of(), byExe, byFolder);
        assertTrue(r.candidates().isEmpty(), r.candidates().toString());
        assertEquals(2, r.stats().known());
    }

    @Test
    void aBroadLibraryFolderDoesNotHideOtherGames() throws Exception {
        Path other = exe(dir.resolve("Games/Other Game/other.exe"));
        meta.put(other, "Other Game", "Studio");
        sources.folders.add(dir.resolve("Games"));
        Game sloppy = new Game("local:1", "Everything", "Local", dir.resolve("Games").toString(), "", "", true, "", 0, false);
        assertEquals(1, scan(Set.of(), sloppy).candidates().size());
    }

    @Test
    void rejectedCandidatesStayHidden() throws Exception {
        Path exe = exe(dir.resolve("Games/Nope/nope.exe"));
        meta.put(exe, "Nope", "Studio");
        sources.folders.add(dir.resolve("Games"));
        assertEquals(1, scan().candidates().size());
        var r = scan(Set.of(GameIdentity.key(exe)));
        assertTrue(r.candidates().isEmpty());
        assertEquals(1, r.stats().rejected());
    }

    @Test
    void gamesWithTheSameNameInDifferentFoldersStayTwoCandidates() throws Exception {
        Path a = exe(dir.resolve("Games/Alpha/game.exe"));
        Path b = exe(dir.resolve("Games/Beta/game.exe"));
        meta.put(a, "Same Name", "Studio").put(b, "Same Name", "Studio");
        sources.folders.add(dir.resolve("Games"));
        var r = scan();
        assertEquals(2, r.candidates().size());
        assertNotEquals(r.candidates().get(0).identityKey(), r.candidates().get(1).identityKey());
    }

    @Test
    void weakOrNonGameEvidenceIsNotEnough() throws Exception {
        Path random = exe(dir.resolve("Stuff/thing/thing.exe"));
        Path vendor = exe(dir.resolve("Games/Driver Pack/vendortool.exe"));
        meta.put(vendor, "Graphics Driver Control Panel", "NVIDIA Corporation");
        sources.shortcuts.add(new LocalGameSources.ShortcutRef(dir.resolve("a.lnk"), random, false, false));
        sources.folders.add(dir.resolve("Games"));
        var r = scan();
        assertTrue(r.candidates().isEmpty(), "a shortcut alone, or a vendor utility in a Games folder, is not a game: " + r.candidates());
    }

    /** Found by scanning a real computer: shortcut, uninstall entry, version information and a big executable describe every program. */
    @Test
    void everyOrdinaryInstalledProgramLooksLikeThisAndIsNotAGame() throws Exception {
        Path root = dir.resolve("Programs/Remote Desk");
        Path exe = exe(root.resolve("RemoteDesk.exe"), GUI, 9 * 1024 * 1024);
        meta.put(exe, "Remote Desk", "Some Software GmbH");
        sources.shortcuts.add(new LocalGameSources.ShortcutRef(dir.resolve("Desktop/Remote Desk.lnk"), exe, false, false));
        sources.shortcuts.add(new LocalGameSources.ShortcutRef(dir.resolve("Menu/Remote Desk.lnk"), exe, true, false));
        sources.uninstall.add(new LocalGameSources.UninstallEntry("Remote Desk", "Some Software GmbH", root, exe));
        var r = scan();
        assertTrue(r.candidates().isEmpty(), "presence signals are capped and never enough without a game-specific one: " + r.candidates());
    }

    @Test
    void aGameFolderPlusPresenceSignalsReachesHighOnlyWithTwoGameSpecificSignals() throws Exception {
        Path root = dir.resolve("Games/Quiet Game");
        Path exe = exe(root.resolve("QuietGame.exe"), GUI, 9 * 1024 * 1024);
        meta.put(exe, "Quiet Game", "Studio");
        sources.shortcuts.add(new LocalGameSources.ShortcutRef(dir.resolve("Desktop/Quiet.lnk"), exe, false, false));
        sources.uninstall.add(new LocalGameSources.UninstallEntry("Quiet Game", "Studio", root, exe));
        assertEquals(Confidence.MEDIUM, scan().candidates().get(0).confidence(), "one game-specific signal (the Games folder): ask the user");
        touch(root.resolve("steam_api64.dll"));
        assertEquals(Confidence.HIGH, scan().candidates().get(0).confidence(), "Games folder + game middleware + presence");
    }

    @Test
    void publisherFoldersAreSplitIntoOneInstallationPerSubfolder() throws Exception {
        Path one = exe(dir.resolve("Games/Indie Co/Game One/one.exe"));
        Path two = exe(dir.resolve("Games/Indie Co/Game Two/two.exe"));
        meta.put(one, "Game One", "Indie Co").put(two, "Game Two", "Indie Co");
        sources.folders.add(dir.resolve("Games"));
        var r = scan();
        assertEquals(2, r.candidates().size());
        assertEquals(dir.resolve("Games/Indie Co/Game One"), byName(r, "Game One").installDir());
    }

    @Test
    void theExecutableInAConventionalBinSubfolderKeepsTheGameFolderAsRoot() throws Exception {
        Path exe = exe(dir.resolve("Games/Space Trader/bin/trader.exe"));
        meta.put(exe, "Space Trader", "Studio");
        sources.folders.add(dir.resolve("Games"));
        LocalCandidate c = scan().candidates().get(0);
        assertEquals(dir.resolve("Games/Space Trader"), c.installDir());
        assertEquals(exe, c.exe());
    }

    @Test
    void alternativeExecutablesAreOfferedForCorrection() throws Exception {
        Path root = dir.resolve("Games/Duo");
        Path main = exe(root.resolve("Duo.exe"), GUI, 4000);
        Path second = exe(root.resolve("DuoEditor.exe"), GUI, 100);
        meta.put(main, "Duo", "Studio");
        sources.folders.add(dir.resolve("Games"));
        LocalCandidate c = scan().candidates().get(0);
        assertEquals(main, c.exe());
        assertEquals(List.of(second), c.alternatives());
    }

    @Test
    void cancellationStopsEarlyAndSayso() throws Exception {
        for (int i = 0; i < 10; i++) {
            Path exe = exe(dir.resolve("Games/G" + i + "/g" + i + ".exe"));
            meta.put(exe, "G" + i, "Studio");
        }
        sources.folders.add(dir.resolve("Games"));
        AtomicInteger polls = new AtomicInteger();
        var r = new LocalGameDetector(sources, meta, config())
                .scan(new GameIdentity.Index(List.of()), k -> false, () -> polls.incrementAndGet() > 3);
        assertTrue(r.stats().cancelled());
        assertTrue(r.candidates().size() < 10);
    }

    @Test
    void theNumberOfExaminedFoldersIsBounded() throws Exception {
        for (int i = 0; i < 20; i++) exe(dir.resolve("Games/G" + i + "/g" + i + ".exe"));
        sources.folders.add(dir.resolve("Games"));
        var r = new LocalGameDetector(sources, meta, new LocalGameDetector.Config(5, 400, List.of()))
                .scan(new GameIdentity.Index(List.of()), k -> false, () -> false);
        assertTrue(r.stats().directories() <= 5, r.stats().toString());
    }

    private static final class Optional {
        static <T> java.util.Optional<T> of(T v) {
            return java.util.Optional.of(v);
        }
    }
}
