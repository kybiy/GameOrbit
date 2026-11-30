package br.com.gameorbit;

import br.com.gameorbit.service.i18n.LanguagePreference;
import br.com.gameorbit.service.i18n.LocalizationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

final class LauncherTest {
    @TempDir Path dir;

    private static final LocalizationService I18N = new LocalizationService(LanguagePreference.EN_US);

    private static final class FakeProbe implements Launcher.SystemProbe {
        final Map<String, String> reg = new HashMap<>();
        final Map<String, String> env = new HashMap<>();
        final List<Path> roots = new ArrayList<>();
        boolean windows = true;

        @Override public String registryValue(String key, String name) {
            return reg.getOrDefault(key + "|" + name, "");
        }
        @Override public String env(String key) {
            return env.getOrDefault(key, "");
        }
        @Override public List<Path> roots() {
            return List.copyOf(roots);
        }
        @Override public boolean isWindows() {
            return windows;
        }
        @Override public boolean isRegularFile(Path path) {
            return Files.isRegularFile(path);
        }
        @Override public boolean isDirectory(Path path) {
            return Files.isDirectory(path);
        }
        @Override public String readString(Path path) throws IOException {
            return Files.readString(path);
        }
    }

    private static final class RecordingExecutor implements Launcher.Executor {
        List<String> startedCommand;
        Path startedWorkDir;
        String shellVerb;
        String shellTarget;
        String shellWorkDir;
        int shellReturnCode = 42;
        Path openedFile;
        URI browsedUri;

        @Override
        public void startProcess(List<String> command, Path workingDirectory) {
            this.startedCommand = List.copyOf(command);
            this.startedWorkDir = workingDirectory;
        }

        @Override
        public int shellExecute(String verb, String target, String workingDirectory) {
            this.shellVerb = verb;
            this.shellTarget = target;
            this.shellWorkDir = workingDirectory;
            return shellReturnCode;
        }

        @Override
        public void desktopOpen(Path file) {
            this.openedFile = file;
        }

        @Override
        public void browse(URI uri) {
            this.browsedUri = uri;
        }
    }

    @Test
    void steamLaunchesViaSteamExeApplaunchAndNeverOpensBrowser() throws Exception {
        Path steamDir = Files.createDirectories(dir.resolve("D Drive/Games/Steam Client"));
        Path steamExe = Files.createFile(steamDir.resolve("steam.exe"));
        Path gameDir = Files.createDirectories(dir.resolve("E Drive/SteamLibrary/steamapps/common/CastleCrashers"));

        FakeProbe probe = new FakeProbe();
        probe.reg.put("HKCU\\Software\\Valve\\Steam|SteamExe", steamExe.toString().replace('\\', '/'));

        // Legacy steam://run/<id> stored in existing SQLite DBs must still launch via steam.exe -applaunch
        Game legacySteam = new Game("steam:204360", "Castle Crashers", "Steam", gameDir.toString(), "", "steam://run/204360", true, "", 0, false);
        RecordingExecutor exec = new RecordingExecutor();
        Launcher.LaunchAttempt attempt = Launcher.open(legacySteam, "", "", I18N, probe, exec);

        assertTrue(attempt.success());
        assertEquals(Launcher.LaunchKind.LOCAL_EXECUTABLE, attempt.kind());
        assertEquals("steam.exe -applaunch", attempt.method());
        assertEquals(steamExe.toAbsolutePath().normalize().toString(), attempt.resolvedExecutable());
        assertEquals(List.of(steamExe.toAbsolutePath().normalize().toString(), "-applaunch", "204360"), exec.startedCommand);
        assertEquals(steamDir.toAbsolutePath().normalize(), exec.startedWorkDir);
        assertNull(exec.browsedUri);
        assertNull(exec.shellTarget);
    }

    @Test
    void steamFallsBackToNativeProtocolWithoutBrowserAndRejectsStoreUrls() throws Exception {
        FakeProbe probe = new FakeProbe();
        RecordingExecutor exec = new RecordingExecutor();

        Game steamGame = new Game("steam:1091500", "Cyberpunk 2077", "Steam", dir.toString(), "", "steam://rungameid/1091500", true, "", 0, false);
        Launcher.LaunchAttempt attempt = Launcher.open(steamGame, "", "", I18N, probe, exec);

        assertTrue(attempt.success());
        assertEquals(Launcher.LaunchKind.CUSTOM_PROTOCOL, attempt.kind());
        assertEquals("open", exec.shellVerb);
        assertEquals("steam://rungameid/1091500", exec.shellTarget);
        assertNull(exec.browsedUri);

        Game storeUrlGame = new Game("steam:1091500", "Cyberpunk 2077", "Steam", dir.toString(), "", "https://store.steampowered.com/app/1091500", true, "", 0, false);
        assertThrows(Launcher.LaunchException.class, () -> Launcher.open(storeUrlGame, "", "", I18N, probe, exec));
        assertNull(exec.browsedUri);
    }

    @Test
    void epicLaunchesViaShellExecuteAndRejectsMalformedUris() throws Exception {
        Path epicDir = Files.createDirectories(dir.resolve("Epic/Portal/Binaries/Win64"));
        Path epicExe = Files.createFile(epicDir.resolve("EpicGamesLauncher.exe"));
        Path gameDir = Files.createDirectories(dir.resolve("GTAVEnhanced"));
        Path gameExe = Files.createFile(gameDir.resolve("PlayGTAV.exe"));

        FakeProbe probe = new FakeProbe();
        probe.reg.put("HKCR\\com.epicgames.launcher\\shell\\open\\command|", "\"" + epicExe + "\" %1");

        String uri = "com.epicgames.launcher://apps/b0cd075465c44f87be3b505ac04a2e46%3A122e5e90b7b8424d930be8bc1a7e05fb%3A8769e24080ea413b8ebca3f1b8c50951?action=launch&silent=true";
        Game epicGame = new Game("epic:8769e24080ea413b8ebca3f1b8c50951", "GTA V", "Epic Games", gameDir.toString(), gameExe.toString(), uri, true, "", 0, false);
        RecordingExecutor exec = new RecordingExecutor();

        Launcher.LaunchAttempt attempt = Launcher.open(epicGame, "", "", I18N, probe, exec);
        assertTrue(attempt.success());
        assertEquals(Launcher.LaunchKind.CUSTOM_PROTOCOL, attempt.kind());
        assertEquals("open", exec.shellVerb);
        assertEquals(uri, exec.shellTarget);
        assertEquals(epicExe.toAbsolutePath().normalize().toString(), attempt.resolvedExecutable());
        assertNull(exec.browsedUri);

        Game badEpic = new Game("epic:abc", "Bad", "Epic Games", gameDir.toString(), gameExe.toString(), "https://epicgames.com/store", true, "", 0, false);
        assertThrows(Launcher.LaunchException.class, () -> Launcher.open(badEpic, "", "", I18N, probe, exec));
    }

    @Test
    void riotLaunchesViaRiotClientServicesFromInstallsJsonOrSibling() throws Exception {
        Path programData = Files.createDirectories(dir.resolve("ProgramData"));
        Path riotClientDir = Files.createDirectories(dir.resolve("D/Riot Games/Riot Client"));
        Path riotClientExe = Files.createFile(riotClientDir.resolve("RiotClientServices.exe"));
        Path installsDir = Files.createDirectories(programData.resolve("Riot Games"));
        Files.writeString(installsDir.resolve("RiotClientInstalls.json"),
                "{\"rc_live\":\"" + riotClientExe.toString().replace("\\", "\\\\") + "\"}");

        Path lolDir = Files.createDirectories(dir.resolve("C/Riot Games/League of Legends"));
        FakeProbe probe = new FakeProbe();
        probe.env.put("ProgramData", programData.toString());

        Game lol = new Game("riot:league_of_legends", "League of Legends", "Riot Games", lolDir.toString(), "", "", true, "", 0, false);
        RecordingExecutor exec = new RecordingExecutor();
        Launcher.LaunchAttempt attempt = Launcher.open(lol, "", "", I18N, probe, exec);

        assertTrue(attempt.success());
        assertEquals(Launcher.LaunchKind.LOCAL_EXECUTABLE, attempt.kind());
        assertEquals(List.of(riotClientExe.toAbsolutePath().normalize().toString(),
                "--launch-product=league_of_legends", "--launch-patchline=live"), exec.startedCommand);
        assertEquals(riotClientDir.toAbsolutePath().normalize(), exec.startedWorkDir);

        Game invalidProduct = new Game("riot:bad;calc.exe", "Bad", "Riot Games", lolDir.toString(), "", "", true, "", 0, false);
        assertThrows(Launcher.LaunchException.class, () -> Launcher.open(invalidProduct, "", "", I18N, probe, exec));
    }

    @Test
    void localExeShortcutRobloxAndUnsupportedPlatformsAreSeparated() throws Exception {
        Path gameDir = Files.createDirectories(dir.resolve("My Game With Spaces"));
        Path workDir = Files.createDirectories(gameDir.resolve("bin"));
        Path exe = Files.createFile(gameDir.resolve("My Game.exe"));
        Path lnk = Files.createFile(gameDir.resolve("Shortcut.lnk"));

        FakeProbe probe = new FakeProbe();
        RecordingExecutor exec = new RecordingExecutor();

        Game localExe = new Game("local:1", "My Game", "Local", gameDir.toString(), exe.toString(), "", true, "", 0, false);
        Launcher.LaunchAttempt exeAttempt = Launcher.open(localExe, "-windowed\n--profile=Player 1\n", workDir.toString(), I18N, probe, exec);
        assertEquals(Launcher.LaunchKind.LOCAL_EXECUTABLE, exeAttempt.kind());
        assertEquals(List.of(exe.toAbsolutePath().normalize().toString(), "-windowed", "--profile=Player 1"), exec.startedCommand);
        assertEquals(workDir.toAbsolutePath().normalize(), exec.startedWorkDir);

        assertThrows(Launcher.LaunchException.class, () -> Launcher.open(localExe, "bad\0arg", "", I18N, probe, exec));
        assertThrows(Launcher.LaunchException.class, () -> Launcher.open(localExe, "", dir.resolve("missing-dir").toString(), I18N, probe, exec));

        Game shortcut = new Game("local:2", "Shortcut", "Local", gameDir.toString(), lnk.toString(), "", true, "", 0, false);
        Launcher.LaunchAttempt lnkAttempt = Launcher.open(shortcut, "", "", I18N, probe, exec);
        assertEquals(Launcher.LaunchKind.WINDOWS_SHORTCUT, lnkAttempt.kind());
        assertEquals(lnk.toAbsolutePath().normalize().toString(), exec.shellTarget);

        // Roblox resolves latest version dynamically and opens RobloxPlayerBeta.exe --app (no browser!)
        Path robloxVersions = Files.createDirectories(dir.resolve("Roblox/Versions"));
        Path oldVer = Files.createDirectories(robloxVersions.resolve("version-old"));
        Path oldBeta = Files.createFile(oldVer.resolve("RobloxPlayerBeta.exe"));
        Path newVer = Files.createDirectories(robloxVersions.resolve("version-new"));
        Path newBeta = Files.createFile(newVer.resolve("RobloxPlayerBeta.exe"));
        Files.setLastModifiedTime(oldBeta, java.nio.file.attribute.FileTime.fromMillis(1_000_000L));
        Files.setLastModifiedTime(newBeta, java.nio.file.attribute.FileTime.fromMillis(2_000_000L));

        FakeProbe robloxProbe = new FakeProbe();
        robloxProbe.env.put("LOCALAPPDATA", dir.toString());
        RecordingExecutor robloxExec = new RecordingExecutor();
        Game roblox = new Game("roblox:player", "Roblox", "Local", robloxVersions.toString(), oldBeta.toString(), "https://www.roblox.com/games", true, "", 0, false);
        Launcher.LaunchAttempt robloxAttempt = Launcher.open(roblox, "", "", I18N, robloxProbe, robloxExec);
        assertEquals(Launcher.LaunchKind.LOCAL_EXECUTABLE, robloxAttempt.kind());
        assertEquals("RobloxPlayerBeta.exe --app", robloxAttempt.method());
        assertEquals(List.of(newBeta.toAbsolutePath().normalize().toString(), "--app"), robloxExec.startedCommand);
        assertNull(robloxExec.browsedUri);

        // Roblox missing desktop throws LaunchException instead of silently opening browser
        Game missingRoblox = new Game("roblox:player", "Roblox", "Local", dir.resolve("missing").toString(), "", "https://www.roblox.com/games", true, "", 0, false);
        assertThrows(Launcher.LaunchException.class, () -> Launcher.open(missingRoblox, "", "", I18N, new FakeProbe(), robloxExec));
        assertNull(robloxExec.browsedUri);

        // Xbox / Microsoft Store AUMID opens via ShellExecuteW shell:AppsFolder\<AUMID>
        RecordingExecutor xboxExec = new RecordingExecutor();
        Game minecraftJava = new Game("xbox:minecraft_java", "Minecraft: Java Edition", "Xbox", dir.toString(), "", "shell:AppsFolder\\Microsoft.4297127D64EC6_8wekyb3d8bbwe!Minecraft", true, "", 0, false);
        Launcher.LaunchAttempt xboxAttempt = Launcher.open(minecraftJava, "", "", I18N, probe, xboxExec);
        assertEquals(Launcher.LaunchKind.CUSTOM_PROTOCOL, xboxAttempt.kind());
        assertEquals("ShellExecuteW (shell:AppsFolder)", xboxAttempt.method());
        assertEquals("shell:AppsFolder\\Microsoft.4297127D64EC6_8wekyb3d8bbwe!Minecraft", xboxExec.shellTarget);
        assertNull(xboxExec.browsedUri);

        Game badAumid = new Game("xbox:bad", "Bad", "Xbox", dir.toString(), "", "shell:AppsFolder\\bad aumid;cmd", true, "", 0, false);
        assertThrows(Launcher.LaunchException.class, () -> Launcher.open(badAumid, "", "", I18N, probe, xboxExec));

        Game unsupported = new Game("gog:123", "Fake GOG", "GOG", gameDir.toString(), exe.toString(), "goggalaxy://openGameView/123", true, "", 0, false);
        assertThrows(Launcher.LaunchException.class, () -> Launcher.open(unsupported, "", "", I18N, probe, exec));
    }

    @Test
    void shellExecuteErrorCodesProduceLaunchExceptionWithWindowsCode() {
        FakeProbe probe = new FakeProbe();
        RecordingExecutor exec = new RecordingExecutor();
        exec.shellReturnCode = 31; // SE_ERR_NOASSOC

        Game steamGame = new Game("steam:620", "Portal 2", "Steam", dir.toString(), "", "steam://rungameid/620", true, "", 0, false);
        Launcher.LaunchException ex = assertThrows(Launcher.LaunchException.class, () -> Launcher.open(steamGame, "", "", I18N, probe, exec));
        assertFalse(ex.attempt().success());
        assertEquals(31, ex.attempt().windowsErrorCode());
        assertTrue(ex.getMessage().contains("31"));
    }

    @Test
    void playtimeExcludesLaunchersAndTracksRealGameEvenWhenOpenedOutsideGameShelf() throws Exception {
        Path steamCommon = Files.createDirectories(dir.resolve("SteamLibrary/steamapps/common/CastleCrashers"));
        Path gameExe = Files.createFile(steamCommon.resolve("castle.exe"));
        Path steamExe = Files.createFile(Files.createDirectories(dir.resolve("Steam")).resolve("steam.exe"));

        Game steamGame = new Game("steam:204360", "Castle Crashers", "Steam", steamCommon.toString(), "", "steam://rungameid/204360", true, "", 0, false);
        assertFalse(ProcessMatcher.matches(steamGame, steamExe.toString()));
        assertFalse(ProcessMatcher.matches(steamGame, steamCommon.resolve("steamwebhelper.exe").toString()));
        assertFalse(ProcessMatcher.matches(steamGame, dir.resolve("Epic/EpicGamesLauncher.exe").toString()));
        assertFalse(ProcessMatcher.matches(steamGame, dir.resolve("Riot/RiotClientServices.exe").toString()));
        assertTrue(ProcessMatcher.matches(steamGame, gameExe.toString()));

        Library lib = new Library(dir.resolve("library.properties"));
        lib.add(steamGame);
        Playtime tracker = new Playtime(lib);
        tracker.tick(List.of(steamExe.toString(), gameExe.toString()), 0);
        assertTrue(tracker.sessions().containsKey("steam:204360"));
        tracker.tick(List.of(gameExe.toString()), 5_000_000_000L);
        assertEquals(5, lib.get("steam:204360").seconds());
        tracker.tick(List.of(), 7_000_000_000L);
        assertTrue(tracker.sessions().isEmpty());
    }
}
