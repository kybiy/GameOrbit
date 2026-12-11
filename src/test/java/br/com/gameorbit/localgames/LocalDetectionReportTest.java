package br.com.gameorbit.localgames;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static br.com.gameorbit.localgames.LocalFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

/** The shareable report keeps the reasons and removes the person; plus edge cases of the sources it reports on. */
class LocalDetectionReportTest {
    @TempDir Path dir;

    @Test
    void theReportListsConfidenceAndReasonsAndRedactsPersonalInformation() throws Exception {
        Path profile = dir.resolve("Users/jane.doe");
        Path exe = exe(profile.resolve("Games/Cool Game/CoolGame.exe"));
        touch(profile.resolve("Games/Cool Game/UnityPlayer.dll"));
        Files.createDirectories(profile.resolve("Games/Cool Game/CoolGame_Data/Managed"));
        FakeSources src = new FakeSources();
        src.folders.add(profile.resolve("Games"));
        var det = new LocalGameDetector(src, new FakeMetadata().put(exe, "Cool Game", "Tiny Studio"), new LocalGameDetector.Config(3000, 400, List.of()));
        var result = det.scan(new GameIdentity.Index(List.of()), k -> false, () -> false);
        Map<String, String> env = Map.of("USERPROFILE", profile.toString(), "USERNAME", "jane.doe", "COMPUTERNAME", "JANES-PC");
        String text = LocalDetectionReport.build(result, "0.1.0-test", LocalDetectionReport.redactor(env::get));
        assertTrue(text.contains("Cool Game") && text.contains("ENGINE_LAYOUT") && text.contains("UNITY"), text);
        assertTrue(text.contains("MEDIUM") || text.contains("HIGH"));
        assertTrue(text.contains("%USERPROFILE%\\Games\\Cool Game"), "known folders become variables: " + text);
        assertFalse(text.toLowerCase().contains("jane.doe") || text.contains("JANES-PC"), "no user or machine name: " + text);
        assertTrue(LocalDetectionReport.redactor(env::get).apply("Hello JANES-PC and Jane.Doe").equals("Hello <computer> and <user>"), "case-insensitive");
    }

    @Test
    void aStaleShortcutAnUnavailableFolderAndAnUnreadablePathNeverBreakTheScan() throws Exception {
        Path gone = dir.resolve("RemovedDrive/Game/game.exe"); // never created: the drive is not mounted
        Path file = touch(dir.resolve("not-a-folder.txt"));    // listing a file as a folder fails
        FakeSources src = new FakeSources();
        src.shortcuts.add(new LocalGameSources.ShortcutRef(dir.resolve("Desktop/Stale.lnk"), gone, false, false));
        src.uninstall.add(new LocalGameSources.UninstallEntry("Ghost", "X", dir.resolve("RemovedDrive/Game"), gone));
        src.folders.add(gone.getParent());
        src.folders.add(file);
        var r = new LocalGameDetector(src, new FakeMetadata(), new LocalGameDetector.Config(3000, 400, List.of()))
                .scan(new GameIdentity.Index(List.of()), k -> false, () -> false);
        assertTrue(r.candidates().isEmpty());
        assertFalse(r.stats().cancelled());
    }

    @Test
    void anEmptyReportSaysSo() {
        var r = new LocalGameDetector.Result(List.of(), new LocalGameDetector.Stats(0, 0, 0, 0, 0, 0, 0, false));
        assertTrue(LocalDetectionReport.build(r, "x", LocalDetectionReport.redactor(k -> null)).contains("No candidates."));
    }
}
