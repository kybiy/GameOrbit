package br.com.gameorbit;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;

/** The few package-private rules the local game detector reuses (helper executables, launchers, shortcuts). */
public final class LocalGameSupport {
    private LocalGameSupport() {}

    /** Crash handlers, installers, updaters, anti-cheat, mod tools: never the game itself. */
    public static boolean isHelperExecutable(String fileName) {
        return ExecutableRules.isHelper(fileName);
    }

    /** Executables that only open a launcher or the shell. */
    public static boolean isLauncherExecutable(String fileName) {
        return LauncherLink.isLauncherExecutable(fileName);
    }

    /** Executable a .lnk file points to (read only, never resolves or rewrites the shortcut), if it is a file path to an .exe. */
    public static Optional<Path> shortcutExecutable(Path shortcut) {
        WindowsShortcut.Target t = WindowsShortcut.SHELL.resolve(shortcut);
        if (t.kind() != WindowsShortcut.Kind.FILE || t.path() == null) return Optional.empty();
        String name = t.path().getFileName() == null ? "" : t.path().getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".exe") ? Optional.of(t.path()) : Optional.empty();
    }
}
