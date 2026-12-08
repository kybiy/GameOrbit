package br.com.gameorbit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Real .lnk files in a temporary folder, read with the Windows shell (IShellLinkW) without resolving them. */
@EnabledOnOs(OS.WINDOWS)
final class WindowsShortcutTest {
    @TempDir Path dir;

    /** Creates a shortcut with the shell's own scripting object (test setup only). */
    private Path shortcut(String name, String target) throws Exception {
        return shortcut(name, target, "");
    }

    private Path shortcut(String name, String target, String arguments) throws Exception {
        Path lnk = dir.resolve(name + ".lnk");
        String script = "$s=(New-Object -ComObject WScript.Shell).CreateShortcut('" + lnk.toString().replace("'", "''") + "');"
                + "$s.TargetPath='" + target.replace("'", "''") + "';$s.Arguments='" + arguments.replace("'", "''") + "';$s.Save()";
        Process p = new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-Command", script)
                .redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(p.waitFor(60, TimeUnit.SECONDS), "powershell timed out");
        assertTrue(Files.isRegularFile(lnk), "shortcut not created: " + out);
        return lnk;
    }

    @Test
    void readsTargetsOfValidStaleAndBrokenShortcutsWithoutChangingThem() throws Exception {
        Path exe = Files.writeString(dir.resolve("game.exe"), "MZ");
        Path valid = shortcut("valid", exe.toString());
        String gone = InstallReconciliationTest.unusedDrive() + "\\Games\\Old\\old.exe";
        Path stale = shortcut("stale", gone);
        byte[] before = Files.readAllBytes(stale);
        long modified = Files.getLastModifiedTime(stale).toMillis();

        WindowsShortcut.Target t = WindowsShortcut.SHELL.resolve(valid);
        assertEquals(WindowsShortcut.Kind.FILE, t.kind());
        assertEquals(exe.toAbsolutePath().normalize().toString().toLowerCase(), t.path().toString().toLowerCase());

        WindowsShortcut.Target s = WindowsShortcut.SHELL.resolve(stale);
        assertEquals(WindowsShortcut.Kind.FILE, s.kind(), "a target on a missing drive is still reported, never searched for");
        assertTrue(s.path().toString().equalsIgnoreCase(gone));
        assertArrayEquals(before, Files.readAllBytes(stale), "the shortcut is only read");
        assertEquals(modified, Files.getLastModifiedTime(stale).toMillis());

        // Indirect shortcut: the shell opens a Store app; arguments are read too.
        String explorer = Path.of(System.getenv().getOrDefault("SystemRoot", "C:\\Windows"), "explorer.exe").toString();
        String store = "shell:AppsFolder\\Microsoft.MicrosoftSolitaireCollection_8wekyb3d8bbwe!App";
        Path viaExplorer = shortcut("store", explorer, store);
        WindowsShortcut.Target e = WindowsShortcut.SHELL.resolve(viaExplorer);
        assertEquals(WindowsShortcut.Kind.FILE, e.kind());
        assertTrue(e.path().toString().equalsIgnoreCase(explorer));
        assertEquals(store, e.arguments());
        assertTrue(LauncherLink.isLauncherExecutable(e.path().getFileName().toString()));
        assertEquals(java.util.Optional.of("xbox:microsoft.microsoftsolitairecollection"), LauncherLink.gameId(e.arguments(), java.util.List.of()));

        Path broken = Files.writeString(dir.resolve("broken.lnk"), "not a shortcut");
        assertEquals(WindowsShortcut.Kind.UNREADABLE, WindowsShortcut.SHELL.resolve(broken).kind());
        assertEquals(WindowsShortcut.Kind.UNREADABLE, WindowsShortcut.SHELL.resolve(dir.resolve("absent.lnk")).kind());
    }
}
