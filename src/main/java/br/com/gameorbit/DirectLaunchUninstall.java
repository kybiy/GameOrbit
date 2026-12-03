package br.com.gameorbit;

import br.com.gameorbit.directlaunch.MinecraftLauncherSettings;
import br.com.gameorbit.service.diagnostics.AppLogger;
import br.com.gameorbit.service.i18n.LanguagePreference;
import br.com.gameorbit.service.i18n.LocalizationService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Uninstall step of the installer ({@code GameOrbit.exe --cleanup-direct-launch ...}), run headless
 * before the files are removed, never during an upgrade (see scripts/new-installer-resources.ps1).
 *
 * <p>Removes {@code force-renderer-accessibility} from the Minecraft Launcher settings of the user
 * running the uninstall only when GameOrbit recorded that it added it, through the same rules as the
 * Settings switch ({@link MinecraftLauncherSettings#disable()}): pre-existing or unproven options stay,
 * nothing else in the file changes, no backup is restored, no process is closed. While the launcher is
 * open nothing is written; with the full installer UI the user is told how to remove it by hand.
 * Always exits 0, so a failure here never blocks uninstalling.
 */
final class DirectLaunchUninstall {
    static final String FLAG = "--cleanup-direct-launch";

    private DirectLaunchUninstall() {}

    /** user32 MessageBoxW (W32APIOptions maps the name to the Unicode function). */
    private interface Dialogs extends com.sun.jna.win32.StdCallLibrary {
        Dialogs INSTANCE = com.sun.jna.Native.load("user32", Dialogs.class, com.sun.jna.win32.W32APIOptions.DEFAULT_OPTIONS);
        int MessageBox(com.sun.jna.platform.win32.WinDef.HWND owner, String text, String caption, int type);
    }

    /** What happened; also the code written to the log. */
    enum Result { REMOVED, NOT_PRESENT, KEPT_PREEXISTING, KEPT_UNKNOWN_OWNER, LAUNCHER_OPEN, NO_SETTINGS, ERROR }

    /** Entry point from {@link Main}: arguments after the flag are {@code --appdata <dir> --localappdata <dir> [--ui]}. */
    static int run(List<String> args) {
        Path appData = pathAfter(args, "--appdata", System.getenv("APPDATA"));
        Path localAppData = pathAfter(args, "--localappdata", System.getenv("LOCALAPPDATA"));
        if (appData == null || localAppData == null) return 0;
        Path data = localAppData.resolve("GameOrbit");
        Result result = cleanup(appData.resolve(".minecraft").resolve("launcher_settings.json"), data,
                DirectLaunchUninstall::minecraftLauncherRunning);
        try {
            if (Files.isDirectory(data)) new AppLogger(data).info("DirectLaunch", "Uninstall cleanup: " + result);
        } catch (RuntimeException ignored) {
            // The log is optional here: uninstalling continues either way.
        }
        if (result == Result.LAUNCHER_OPEN && args.contains("--ui")) showLauncherOpen();
        return 0;
    }

    static Result cleanup(Path settingsFile, Path data, BooleanSupplier launcherRunning) {
        if (settingsFile == null || !Files.isRegularFile(settingsFile) || !Files.isDirectory(data)) return Result.NO_SETTINGS;
        var settings = MinecraftLauncherSettings.forDataDir(settingsFile, data, launcherRunning);
        try {
            return switch (settings.disable()) {
                case REMOVED -> Result.REMOVED;
                case NOT_PRESENT -> Result.NOT_PRESENT;
                case KEPT_PREEXISTING -> Result.KEPT_PREEXISTING;
                case KEPT_UNKNOWN_OWNER -> Result.KEPT_UNKNOWN_OWNER;
            };
        } catch (MinecraftLauncherSettings.LauncherOpenException e) {
            return Result.LAUNCHER_OPEN;
        } catch (IOException | RuntimeException e) {
            return Result.ERROR;
        }
    }

    /** The official Minecraft Launcher process (not the game, which is javaw.exe). No JavaFX needed. */
    static boolean minecraftLauncherRunning() {
        return com.sun.jna.Platform.isWindows() && WindowsProcessApi.snapshotWindowsProcessNames().values().stream()
                .anyMatch(n -> n.equalsIgnoreCase("Minecraft.exe"));
    }

    private static Path pathAfter(List<String> args, String name, String fallback) {
        int i = args.indexOf(name);
        String value = i >= 0 && i + 1 < args.size() ? args.get(i + 1) : fallback;
        if (value == null || value.isBlank()) return null;
        try {
            Path p = Path.of(value.strip()).normalize(); // "C:\...\Roaming\." from the installer
            return p.isAbsolute() ? p : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static void showLauncherOpen() {
        try {
            var i18n = new LocalizationService(LanguagePreference.SYSTEM);
            Dialogs.INSTANCE.MessageBox(null, i18n.t("uninstall.directLaunch.launcherOpen"),
                    i18n.t("uninstall.directLaunch.title"), 0x30 | 0x40000); // MB_ICONWARNING | MB_TOPMOST
        } catch (RuntimeException | LinkageError ignored) {
            // Without a message the manual procedure is still documented (docs/DIRECT_LAUNCH.md).
        }
    }
}
