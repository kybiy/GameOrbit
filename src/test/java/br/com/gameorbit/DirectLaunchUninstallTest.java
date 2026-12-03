package br.com.gameorbit;

import br.com.gameorbit.directlaunch.MinecraftLauncherSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static br.com.gameorbit.DirectLaunchUninstall.Result.*;
import static org.junit.jupiter.api.Assertions.*;

/** Uninstall step of the installer, on temporary folders only (never the real launcher settings). */
class DirectLaunchUninstallTest {

    @Test
    void removesOnlyAnOptionGameOrbitAddedAndOnlyWithTheLauncherClosed(@TempDir Path dir) throws Exception {
        Path data = Files.createDirectories(dir.resolve("GameOrbit"));
        Path file = dir.resolve("launcher_settings.json");
        String original = "{\n  \"additionalCEFOptions\": [\"disable-gpu\"],\n  \"locale\": \"pt-BR\"\n}\n";
        Files.writeString(file, original);
        MinecraftLauncherSettings.forDataDir(file, data, () -> false).enable();

        assertEquals(LAUNCHER_OPEN, DirectLaunchUninstall.cleanup(file, data, () -> true));
        assertTrue(Files.readString(file).contains(MinecraftLauncherSettings.OPTION), "nothing written while open");

        // The user changed another setting later: kept (no backup is restored over it).
        String later = Files.readString(file).replace("pt-BR", "en-US");
        Files.writeString(file, later);
        assertEquals(REMOVED, DirectLaunchUninstall.cleanup(file, data, () -> false));
        assertEquals(original.replace("pt-BR", "en-US"), Files.readString(file));
        assertEquals(NOT_PRESENT, DirectLaunchUninstall.cleanup(file, data, () -> false));
    }

    @Test
    void neverRemovesAPreexistingOrUnprovenOption(@TempDir Path dir) throws Exception {
        Path data = Files.createDirectories(dir.resolve("GameOrbit"));
        Path file = dir.resolve("launcher_settings.json");
        String theirs = "{\"additionalCEFOptions\": [\"" + MinecraftLauncherSettings.OPTION + "\"]}";
        Files.writeString(file, theirs);
        assertEquals(KEPT_UNKNOWN_OWNER, DirectLaunchUninstall.cleanup(file, data, () -> false), "no record: not ours");
        MinecraftLauncherSettings.forDataDir(file, data, () -> false).enable(); // found it: the user's
        assertEquals(KEPT_PREEXISTING, DirectLaunchUninstall.cleanup(file, data, () -> false));
        assertEquals(theirs, Files.readString(file));

        Files.writeString(file, "not json");
        assertEquals(ERROR, DirectLaunchUninstall.cleanup(file, data, () -> false));
        assertEquals("not json", Files.readString(file));
        assertEquals(NO_SETTINGS, DirectLaunchUninstall.cleanup(dir.resolve("missing.json"), data, () -> false));
        assertEquals(NO_SETTINGS, DirectLaunchUninstall.cleanup(file, dir.resolve("no-data"), () -> false));
    }

    @Test
    void installerArgumentsResolveToThatUsersFolders(@TempDir Path dir) throws Exception {
        Path roaming = Files.createDirectories(dir.resolve("Roaming").resolve(".minecraft"));
        Path local = Files.createDirectories(dir.resolve("Local").resolve("GameOrbit"));
        Path file = roaming.resolve("launcher_settings.json");
        Files.writeString(file, "{\"additionalCEFOptions\": []}");
        MinecraftLauncherSettings.forDataDir(file, local, () -> false).enable();
        if (!DirectLaunchUninstall.minecraftLauncherRunning()) {
            // Folder properties of the installer end in "\" and get a "." appended: "<folder>\.".
            int code = DirectLaunchUninstall.run(List.of(DirectLaunchUninstall.FLAG,
                    "--appdata", dir.resolve("Roaming") + "\\.", "--localappdata", dir.resolve("Local") + "\\."));
            assertEquals(0, code);
            assertEquals("{\"additionalCEFOptions\": []}", Files.readString(file));
        }
        assertEquals(0, DirectLaunchUninstall.run(List.of(DirectLaunchUninstall.FLAG, "--appdata", "relative", "--localappdata", "x")),
                "relative paths are refused and still exit 0");
    }
}
