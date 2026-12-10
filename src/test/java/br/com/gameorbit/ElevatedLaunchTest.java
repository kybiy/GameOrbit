package br.com.gameorbit;

import br.com.gameorbit.service.i18n.LanguagePreference;
import br.com.gameorbit.service.i18n.LocalizationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Administrator launch: argument quoting, the plan, UAC cancellation and refusal to fall back silently. */
final class ElevatedLaunchTest {
    @TempDir Path dir;
    private static final LocalizationService EN = new LocalizationService(LanguagePreference.EN_US);

    private static final class Probe implements Launcher.SystemProbe {
        @Override public String registryValue(String key, String name) { return ""; }
        @Override public String env(String key) { return ""; }
        @Override public List<Path> roots() { return List.of(); }
        @Override public boolean isWindows() { return true; }
        @Override public boolean isRegularFile(Path p) { return Files.isRegularFile(p); }
        @Override public boolean isDirectory(Path p) { return Files.isDirectory(p); }
        @Override public String readString(Path p) throws IOException { return Files.readString(p); }
    }

    private static class Exec implements Launcher.Executor {
        List<String> normal;
        List<String> elevated;
        Path elevatedDir;
        ElevatedLaunch.Result answer = new ElevatedLaunch.Result(ElevatedLaunch.Status.STARTED, 0);
        boolean supportsElevation = true;
        int shell;

        @Override public void startProcess(List<String> command, Path wd) { normal = List.copyOf(command); }
        @Override public int shellExecute(String verb, String target, String wd) { shell++; return 42; }
        @Override public void desktopOpen(Path file) { shell++; }
        @Override public void browse(URI uri) { shell++; }
        @Override public ElevatedLaunch.Result startElevated(List<String> command, Path wd) throws IOException {
            if (!supportsElevation) return Launcher.Executor.super.startElevated(command, wd);
            elevated = List.copyOf(command);
            elevatedDir = wd;
            return answer;
        }
    }

    /** Reference parser of the Windows rules (CommandLineToArgvW / the C runtime), to prove quoting round-trips. */
    static List<String> parse(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false, any = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            int backslashes = 0;
            while (i < line.length() && line.charAt(i) == '\\') {
                backslashes++;
                i++;
            }
            if (i < line.length() && line.charAt(i) == '"') {
                cur.append("\\".repeat(backslashes / 2));
                if (backslashes % 2 == 0) {
                    inQuotes = !inQuotes;
                    any = true;
                } else {
                    cur.append('"');
                }
                continue;
            }
            cur.append("\\".repeat(backslashes));
            if (i >= line.length()) break;
            c = line.charAt(i);
            if ((c == ' ' || c == '\t') && !inQuotes) {
                if (cur.length() > 0 || any) out.add(cur.toString());
                cur.setLength(0);
                any = false;
            } else {
                cur.append(c);
            }
        }
        if (cur.length() > 0 || any) out.add(cur.toString());
        return out;
    }

    @Test
    void quotingRoundTripsThroughTheWindowsRules() {
        List<String> args = List.of("-windowed", "--profile=Player 1", "", "C:\\Program Files\\Game\\", "C:\\Program Files\\Game\\save dir\\",
                "say \"hello\"", "back\\\\slash\\\\\"quote", "tab\there", "ünïcødé 日本語", "trailing\\", "a\\b", "--flag=\"x y\"", "\\\\server\\share name\\");
        String line = ElevatedLaunch.join(args);
        assertEquals(args, parse(line), line);
        assertEquals("simple", ElevatedLaunch.quote("simple"));
        assertEquals("\"\"", ElevatedLaunch.quote(""));
        assertEquals("\"two words\"", ElevatedLaunch.quote("two words"));
        assertEquals("\"C:\\dir with space\\\\\"", ElevatedLaunch.quote("C:\\dir with space\\"), "trailing backslashes are doubled before the closing quote");
    }

    @Test
    void theRequestKeepsTheExecutableAndWorkingDirectoryApartFromTheArguments() {
        var r = ElevatedLaunch.request(List.of("C:\\Games\\My Game\\Game.exe", "-a b", "c"), Path.of("C:\\Games\\My Game\\bin"));
        assertEquals("C:\\Games\\My Game\\Game.exe", r.file(), "never quoted or split: it is a file, not a command line");
        assertEquals("\"-a b\" c", r.parameters());
        assertEquals("C:\\Games\\My Game\\bin", r.directory());
        assertEquals("", ElevatedLaunch.request(List.of("x.exe"), null).parameters());
        assertNull(ElevatedLaunch.request(List.of("x.exe"), null).directory());
        assertThrows(IllegalArgumentException.class, () -> ElevatedLaunch.request(List.of(), null));
    }

    private Game localGame() throws Exception {
        Path gameDir = Files.createDirectories(dir.resolve("My Game"));
        Path exe = gameDir.resolve("Game.exe");
        if (!Files.exists(exe)) Files.createFile(exe);
        return new Game("local:x", "My Game", "Local", gameDir.toString(), exe.toString(), "", true, "", 0, false);
    }

    @Test
    void anElevatedLaunchGoesThroughTheElevationPathWithTheSameCommandAndFolder() throws Exception {
        Game g = localGame();
        Path work = Files.createDirectories(dir.resolve("My Game/bin"));
        Exec exec = new Exec();
        var attempt = Launcher.open(g, "-windowed\n--profile=Player 1", work.toString(), EN, new Probe(), exec, true);
        assertTrue(attempt.success());
        assertEquals(Launcher.LaunchKind.LOCAL_EXECUTABLE_ELEVATED, attempt.kind());
        assertNull(exec.normal, "not started normally as well");
        assertEquals(List.of(Path.of(g.executable()).toAbsolutePath().normalize().toString(), "-windowed", "--profile=Player 1"), exec.elevated);
        assertEquals(work.toAbsolutePath().normalize(), exec.elevatedDir);
    }

    @Test
    void withoutTheOptionTheGameStartsNormally() throws Exception {
        Exec exec = new Exec();
        var attempt = Launcher.open(localGame(), "", "", EN, new Probe(), exec, false);
        assertEquals(Launcher.LaunchKind.LOCAL_EXECUTABLE, attempt.kind());
        assertNotNull(exec.normal);
        assertNull(exec.elevated);
    }

    @Test
    void cancellingTheUacPromptIsReportedAndNeverFallsBackToANormalStart() throws Exception {
        Exec exec = new Exec();
        exec.answer = new ElevatedLaunch.Result(ElevatedLaunch.Status.CANCELLED, ElevatedLaunch.ERROR_CANCELLED);
        var e = assertThrows(Launcher.LaunchException.class, () -> Launcher.open(localGame(), "", "", EN, new Probe(), exec, true));
        assertTrue(e.getMessage().contains("administrator confirmation was cancelled"), e.getMessage());
        assertFalse(e.attempt().success());
        assertEquals(1223, e.attempt().windowsErrorCode());
        assertNull(exec.normal, "a declined prompt must not start the game without administrator rights");
        var pt = assertThrows(Launcher.LaunchException.class, () -> Launcher.open(localGame(), "", "", new LocalizationService(LanguagePreference.PT_BR), new Probe(), exec, true));
        assertTrue(pt.getMessage().contains("cancelada"), pt.getMessage());
    }

    @Test
    void otherWindowsFailuresAreReportedWithTheirCode() throws Exception {
        Exec exec = new Exec();
        exec.answer = new ElevatedLaunch.Result(ElevatedLaunch.Status.FAILED, 5);
        var e = assertThrows(Launcher.LaunchException.class, () -> Launcher.open(localGame(), "", "", EN, new Probe(), exec, true));
        assertTrue(e.getMessage().contains("code 5"), e.getMessage());
        assertEquals(5, e.attempt().windowsErrorCode());
        assertNull(exec.normal);
    }

    @Test
    void anExecutorThatCannotElevateFailsInsteadOfStartingNormally() throws Exception {
        Exec exec = new Exec();
        exec.supportsElevation = false;
        assertThrows(IOException.class, () -> Launcher.open(localGame(), "", "", EN, new Probe(), exec, true));
        assertNull(exec.normal);
    }

    @Test
    void launcherUrisAndShortcutsAreNeverElevated() throws Exception {
        Exec exec = new Exec();
        Game steam = new Game("steam:620", "Portal 2", "Steam", "", "", "steam://rungameid/620", true, "", 0, false);
        var e = assertThrows(Launcher.LaunchException.class, () -> Launcher.open(steam, "", "", EN, new Probe(), exec, true));
        assertTrue(e.getMessage().contains("only works for games started from their own executable"), e.getMessage());
        Path lnk = Files.createFile(dir.resolve("Shortcut.lnk"));
        Game shortcut = new Game("local:s", "Shortcut", "Local", dir.toString(), lnk.toString(), "", true, "", 0, false);
        assertThrows(Launcher.LaunchException.class, () -> Launcher.open(shortcut, "", "", EN, new Probe(), exec, true));
        assertNull(exec.normal);
        assertNull(exec.elevated);
        assertEquals(0, exec.shell, "nothing was opened at all");
    }

    // The real ShellExecuteEx call is deliberately not exercised here: even for a missing program Windows raises the
    // UAC consent prompt first (observed: the call blocked until Windows cancelled it, reported as CANCELLED / 1223).
    // A test must never open a prompt on someone's desktop.
}
