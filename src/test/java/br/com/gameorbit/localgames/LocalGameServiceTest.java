package br.com.gameorbit.localgames;

import br.com.gameorbit.Game;
import br.com.gameorbit.Library;
import br.com.gameorbit.localgames.LocalCandidate.Confidence;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static br.com.gameorbit.localgames.LocalFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

/** Accepting, rejecting, automatic mode and relinking against a real (temporary) library. */
class LocalGameServiceTest {
    @TempDir Path dir;
    private Library library;
    private final FakeSources sources = new FakeSources();
    private final FakeMetadata meta = new FakeMetadata();

    @BeforeEach
    void setUp() throws Exception {
        library = new Library(dir.resolve("library.properties"));
    }

    private LocalGameService service() {
        return new LocalGameService(library, sources, meta, new LocalGameDetector.Config(3000, 400, List.of()));
    }

    private Path highConfidenceUnity(String name) throws Exception {
        Path root = dir.resolve("Games/" + name);
        Path exe = exe(root.resolve(name.replace(" ", "") + ".exe"));
        touch(root.resolve("UnityPlayer.dll"));
        Files.createDirectories(root.resolve(name.replace(" ", "") + "_Data/Managed"));
        meta.put(exe, name, "Studio");
        sources.shortcuts.add(new LocalGameSources.ShortcutRef(dir.resolve("Desktop/" + name + ".lnk"), exe, false, false));
        sources.uninstall.add(new LocalGameSources.UninstallEntry(name, "Studio", root, exe));
        return exe;
    }

    private Path mediumUnreal(String name) throws Exception {
        Path root = dir.resolve("Games/" + name);
        Path exe = exe(root.resolve(name + "/Binaries/Win64/" + name + "-Win64-Shipping.exe"));
        touch(root.resolve(name + "/Content/Paks/p.pak"));
        return exe;
    }

    @Test
    void reviewModeSuggestsWithoutChangingTheLibraryAndAcceptingAddsALocalGame() throws Exception {
        highConfidenceUnity("Cool Game");
        sources.folders.add(dir.resolve("Games"));
        var s = service();
        assertEquals(LocalGameService.Mode.REVIEW, s.mode());
        var r = s.scan(() -> false);
        assertEquals(1, r.candidates().size());
        assertEquals(0, library.snapshot().size(), "scanning only suggests");
        LocalCandidate c = r.candidates().get(0);
        Game added = s.accept(c, "Cool Game (my name)", c.exe());
        assertTrue(added.id().startsWith("local:"));
        assertEquals("Local", added.platform());
        assertEquals("Cool Game (my name)", added.name());
        assertEquals(c.installDir().toString(), added.folder());
        assertEquals(c.exe().toString(), added.executable());
        assertEquals(0, added.seconds());
        assertTrue(s.scan(() -> false).candidates().isEmpty(), "once in the library it is never suggested again");
    }

    @Test
    void theUserCanCorrectTheExecutableToAnotherOneOfTheFolder() throws Exception {
        Path root = dir.resolve("Games/Duo");
        Path main = exe(root.resolve("Duo.exe"), GUI, 4000);
        Path second = exe(root.resolve("DuoPlay.exe"), GUI, 100);
        meta.put(main, "Duo", "Studio");
        sources.folders.add(dir.resolve("Games"));
        var s = service();
        LocalCandidate c = s.scan(() -> false).candidates().get(0);
        Game g = s.accept(c, "", second);
        assertEquals(second.toString(), g.executable());
        assertEquals("Duo", g.name(), "blank name keeps the suggestion");
    }

    @Test
    void aGameWhoseShortcutOpensItsLauncherStartsThereAndMonitorsTheGame() throws Exception {
        Path root = dir.resolve("Games/Port");
        Path launcher = exe(root.resolve("PortLauncher.exe"), GUI, 5000);
        Path game = exe(root.resolve("game/port_master.exe"), GUI, 9 * 1024 * 1024);
        exe(root.resolve("unins000.exe"));
        sources.shortcuts.add(new LocalGameSources.ShortcutRef(dir.resolve("Desktop/Port.lnk"), launcher, false, false));
        sources.uninstall.add(new LocalGameSources.UninstallEntry("Port", "", root, null));
        sources.folders.add(dir.resolve("Games"));
        var s = service();
        var found = s.scan(() -> false).candidates();
        assertEquals(1, found.size(), found.toString());
        LocalCandidate c = found.get(0);
        assertEquals(game, c.exe(), "the launcher is never the game");
        assertEquals(java.util.Optional.of(launcher), c.launcher());
        assertEquals(Confidence.MEDIUM, c.confidence(), "still asks the user");
        Game g = s.accept(c, "", c.exe());
        assertEquals(launcher.toString(), g.executable());
        assertEquals(game.toString(), g.monitorOverride());
        assertTrue(s.scan(() -> false).candidates().isEmpty(), "not suggested twice");
    }

    @Test
    void anUpdaterOrUninstallerShortcutIsNotTheLauncherOfAGame() throws Exception {
        Path root = dir.resolve("Games/Port");
        exe(root.resolve("port.exe"), GUI, 9 * 1024 * 1024);
        Path updater = exe(root.resolve("PortLauncherUpdater.exe"));
        sources.shortcuts.add(new LocalGameSources.ShortcutRef(dir.resolve("Desktop/Update.lnk"), updater, false, false));
        sources.folders.add(dir.resolve("Games"));
        var found = service().scan(() -> false).candidates();
        assertEquals(1, found.size(), found.toString());
        assertTrue(found.get(0).launcher().isEmpty());
    }

    @Test
    void rejectionsArePersistedAndCanBeUndone() throws Exception {
        highConfidenceUnity("Maybe Not");
        var s = service();
        LocalCandidate c = s.scan(() -> false).candidates().get(0);
        s.reject(c);
        assertTrue(service().scan(() -> false).candidates().isEmpty(), "a new service (restart) still hides it");
        assertTrue(library.setting("local.rejected", "").contains(c.identityKey()));
        service().rejected().forget(c.identityKey());
        assertEquals(1, service().scan(() -> false).candidates().size());
    }

    @Test
    void autoModeAddsOnlyHighConfidenceCandidates() throws Exception {
        highConfidenceUnity("Sure Thing");
        mediumUnreal("Maybe Game");
        sources.folders.add(dir.resolve("Games"));
        var s = service();
        s.mode(LocalGameService.Mode.AUTO_HIGH);
        var r = s.scan(() -> false);
        assertEquals(2, r.candidates().size());
        assertEquals(Confidence.HIGH, r.candidates().get(0).confidence());
        assertEquals(Confidence.MEDIUM, r.candidates().get(1).confidence());
        var added = s.autoAccept(r);
        assertEquals(1, added.size());
        assertEquals("Sure Thing", added.get(0).name());
        assertEquals(1, library.snapshot().size(), "the ambiguous one still waits for the user");
    }

    @Test
    void reviewAndOffModesNeverAddAutomatically() throws Exception {
        highConfidenceUnity("Sure Thing");
        var s = service();
        var r = s.scan(() -> false);
        assertTrue(s.autoAccept(r).isEmpty());
        s.mode(LocalGameService.Mode.OFF);
        assertTrue(s.scan(() -> false).candidates().isEmpty(), "detection off means nothing is scanned or suggested");
        assertEquals(0, library.snapshot().size());
        assertEquals(LocalGameService.Mode.REVIEW, LocalGameService.Mode.parse("nonsense"));
        assertEquals(LocalGameService.Mode.AUTO_HIGH, LocalGameService.Mode.parse("auto"));
    }

    @Test
    void aMovedGameIsOfferedAsARelinkAndKeepsItsHistory() throws Exception {
        Path oldExe = dir.resolve("Gone Drive/Moon Base/moonbase.exe"); // never created: the old drive is gone
        library.add(new Game("local:moon", "Moon Base", "Local", oldExe.getParent().toString(), oldExe.toString(), "", true, "", 7200, true));
        library.settingValue("local.product.local:moon", "Moon Base");
        library.settingValue("cover.local:moon", "cover.png");
        library.refreshAvailability();
        Path newExe = exe(dir.resolve("Games/Moon Base/moonbase.exe"));
        meta.put(newExe, "Moon Base", "Studio");
        sources.folders.add(dir.resolve("Games"));
        var s = service();
        LocalCandidate c = s.scan(() -> false).candidates().stream().filter(x -> x.exe().equals(newExe)).findFirst().orElseThrow();
        assertEquals("local:moon", c.relinkGameId());
        assertTrue(s.autoAccept(s.scan(() -> false)).isEmpty() || library.snapshot().size() == 1, "a relink target is never added as a second game");
        Game relinked = s.relink(c);
        assertEquals("local:moon", relinked.id());
        assertEquals(7200, relinked.seconds(), "playtime kept");
        assertTrue(relinked.favorite());
        assertEquals(newExe.toString(), relinked.executable());
        assertEquals(1, library.snapshot().stream().filter(g -> g.id().startsWith("local:")).count());
    }

    @Test
    void relinkNeedsTheSameProductNotJustTheSameFileNameOrTitle() throws Exception {
        Path oldExe = dir.resolve("Gone/game.exe");
        library.add(new Game("local:a", "Same Title", "Local", oldExe.getParent().toString(), oldExe.toString(), "", true, "", 100, false));
        library.settingValue("local.product.local:a", "Some Other Product");
        library.refreshAvailability();
        Path newExe = exe(dir.resolve("Games/Same Title/game.exe"));
        meta.put(newExe, "Same Title", "Studio");
        sources.folders.add(dir.resolve("Games"));
        LocalCandidate c = service().scan(() -> false).candidates().stream().filter(x -> x.exe().equals(newExe)).findFirst().orElseThrow();
        assertEquals("", c.relinkGameId(), "similar names and the same file name are not identity");
    }

    @Test
    void twoPossibleRelinkTargetsMeanNoSuggestion() throws Exception {
        for (String id : List.of("local:a", "local:b")) {
            Path oldExe = dir.resolve("Gone/" + id.substring(6) + "/game.exe");
            library.add(new Game(id, "Twin", "Local", oldExe.getParent().toString(), oldExe.toString(), "", true, "", 100, false));
            library.settingValue("local.product." + id, "Twin");
        }
        library.refreshAvailability();
        Path newExe = exe(dir.resolve("Games/Twin/game.exe"));
        meta.put(newExe, "Twin", "Studio");
        sources.folders.add(dir.resolve("Games"));
        LocalCandidate c = service().scan(() -> false).candidates().stream().filter(x -> x.exe().equals(newExe)).findFirst().orElseThrow();
        assertEquals("", c.relinkGameId(), "never guess between two");
    }

    /** Removed-drive behaviour of Beta 4 must not change: unavailable games stay, with their hours, and are never replaced by a scan. */
    @Test
    void scanningAndAcceptingNeverTouchUnavailableGamesOrTheirHistory() throws Exception {
        Path gone = dir.resolve("RemovedSsd/Games/Old Favorite/old.exe"); // the drive is not mounted: nothing exists here
        library.add(new Game("local:old", "Old Favorite", "Local", gone.getParent().toString(), gone.toString(), "", true, "", 36_000, true));
        library.refreshAvailability();
        var before = library.state(library.get("local:old"));
        assertNotEquals(br.com.gameorbit.InstallState.INSTALLED, before);
        highConfidenceUnity("New Game");
        var s = service();
        var r = s.scan(() -> false);
        s.accept(r.candidates().get(0), "", null);
        library.refreshAvailability();
        Game old = library.get("local:old");
        assertNotNull(old, "the unavailable game is never deleted");
        assertEquals(36_000, old.seconds());
        assertTrue(old.favorite());
        assertEquals(before, library.state(old), "its state did not change");
        assertEquals(2, library.snapshot().size());
    }

    @Test
    void elevationIsNeverEnabledByDetection() throws Exception {
        highConfidenceUnity("Normal Game");
        var s = service();
        LocalCandidate c = s.scan(() -> false).candidates().get(0);
        Game g = s.accept(c, "", null);
        assertEquals("", library.setting("admin." + g.id(), ""), "administrator launch is an explicit per-game choice of the user");
    }
}
