package br.com.gameorbit;

import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.WinReg;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * "Start with Windows". Every test uses an in-memory Run key, except one that uses a temporary key
 * of its own under HKCU\Software (deleted at the end): the real Run key is never touched.
 */
final class StartupRegistrationTest {
    @TempDir Path dir;

    /** In-memory Run key that also holds entries of other programs. */
    static final class FakeRunKey implements StartupRegistration.RunKey {
        final Map<String, String> values = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        boolean fail;
        int writes;

        @Override public String read(String name) throws IOException {
            if (fail) throw new IOException("Access is denied");
            return values.get(name);
        }

        @Override public void write(String name, String data) throws IOException {
            if (fail) throw new IOException("Access is denied");
            writes++;
            values.put(name, data);
        }

        @Override public void delete(String name) throws IOException {
            if (fail) throw new IOException("Access is denied");
            values.remove(name);
        }
    }

    private Path exe(String folder) throws IOException {
        Path p = dir.resolve(folder).resolve("GameOrbit.exe");
        Files.createDirectories(p.getParent());
        Files.writeString(p, "MZ");
        return p;
    }

    @Test
    void enablingAndDisablingWritesOnlyTheGameOrbitValue() throws Exception {
        FakeRunKey key = new FakeRunKey();
        key.values.put("OneDrive", "\"C:\\Program Files\\Microsoft OneDrive\\OneDrive.exe\" /background");
        Path exe = exe("Program Files Games\\GameOrbit");
        var startup = new StartupRegistration(key, exe);

        assertEquals(StartupRegistration.State.DISABLED, startup.state(), "off by default");
        startup.enable();
        assertEquals("\"" + exe + "\" --startup", key.values.get("GameOrbit"));
        assertEquals(StartupRegistration.State.ENABLED, startup.state());

        startup.enable();
        assertEquals(2, key.values.size(), "a single named value cannot be duplicated");

        startup.disable();
        assertNull(key.values.get("GameOrbit"));
        assertEquals(StartupRegistration.State.DISABLED, startup.state());
        assertEquals("\"C:\\Program Files\\Microsoft OneDrive\\OneDrive.exe\" /background", key.values.get("OneDrive"),
                "other programs' entries are never changed");
        startup.disable();
        assertEquals(1, key.values.size());
    }

    @Test
    void pathsWithSpacesAreQuotedAndParsedBack() {
        Path exe = Path.of("C:\\Users\\Maria da Silva\\Jogos Portáteis\\GameOrbit\\GameOrbit.exe");
        String command = StartupRegistration.command(exe);
        assertEquals("\"C:\\Users\\Maria da Silva\\Jogos Portáteis\\GameOrbit\\GameOrbit.exe\" --startup", command);
        assertEquals(exe, StartupRegistration.executableOf(command).orElseThrow());
        assertEquals(Path.of("C:\\Apps\\GameOrbit\\GameOrbit.exe"),
                StartupRegistration.executableOf("C:\\Apps\\GameOrbit\\GameOrbit.exe --startup").orElseThrow());
        assertEquals(Path.of("C:\\Program Files\\GameOrbit\\GameOrbit.exe"),
                StartupRegistration.executableOf("C:\\Program Files\\GameOrbit\\GameOrbit.exe --startup").orElseThrow(),
                "an unquoted value is cut after .exe");
        assertTrue(StartupRegistration.executableOf("\"unterminated").isEmpty());
        assertTrue(StartupRegistration.executableOf("").isEmpty());
        assertTrue(StartupRegistration.executableOf(null).isEmpty());
    }

    @Test
    void startupArgumentsAndMinimizedLaunch() {
        assertTrue(StartupRegistration.isStartupLaunch(List.of("--startup")));
        assertTrue(StartupRegistration.isStartupLaunch(List.of("--STARTUP ")));
        assertFalse(StartupRegistration.isStartupLaunch(List.of()));
        assertFalse(StartupRegistration.isStartupLaunch(null));
        assertFalse(StartupRegistration.isStartupLaunch(List.of("--startup-other")));

        var autoMinimized = StartupRegistration.Launch.of(List.of("--startup"), true);
        assertTrue(autoMinimized.automatic());
        assertTrue(autoMinimized.hidden(), "automatic start honours 'start minimized'");
        assertFalse(autoMinimized.splash(), "no splash in the tray start");

        var autoShown = StartupRegistration.Launch.of(List.of("--startup"), false);
        assertFalse(autoShown.hidden());
        assertFalse(autoShown.splash());

        var manual = StartupRegistration.Launch.of(List.of(), true);
        assertFalse(manual.automatic());
        assertFalse(manual.hidden(), "opening the app manually always shows the window");
        assertTrue(manual.splash());
    }

    @Test
    void registryFailuresAreReportedAndChangeNothing() throws Exception {
        FakeRunKey key = new FakeRunKey();
        var startup = new StartupRegistration(key, exe("GameOrbit"));
        startup.enable();
        key.fail = true;
        assertEquals(StartupRegistration.State.ERROR, startup.state());
        assertThrows(IOException.class, startup::enable);
        assertThrows(IOException.class, startup::disable);
        assertThrows(IOException.class, startup::repair);
        assertTrue(startup.registeredExecutable().isEmpty());
        key.fail = false;
        assertEquals(StartupRegistration.State.ENABLED, startup.state(), "the entry survived the failures");
    }

    @Test
    void installedAndPortableCopiesKeepTheirOwnEntries() throws Exception {
        FakeRunKey key = new FakeRunKey();
        Path installed = exe("AppData\\Local\\GameOrbit");
        Path portable = exe("Jogos Portáteis\\GameOrbit");
        var inst = new StartupRegistration(key, installed);
        var port = new StartupRegistration(key, portable);

        inst.enable();
        assertEquals(StartupRegistration.State.ENABLED, inst.state());
        assertEquals(StartupRegistration.State.OTHER_COPY, port.state());
        assertEquals(installed, port.registeredExecutable().orElseThrow());
        port.disable();
        assertEquals(StartupRegistration.State.ENABLED, inst.state(), "another existing copy's entry is not removed");
        assertEquals(StartupRegistration.Repair.NONE, port.repair());
        assertEquals(StartupRegistration.State.ENABLED, inst.state());

        port.enable();
        assertEquals(StartupRegistration.State.ENABLED, port.state(), "the user can move the option to this copy");
        assertEquals(1, key.values.size());
    }

    @Test
    void movedOrUpdatedInstallationIsRepairedWithoutDuplicates() throws Exception {
        FakeRunKey key = new FakeRunKey();
        Path oldExe = exe("Old Folder\\GameOrbit");
        new StartupRegistration(key, oldExe).enable();
        Files.delete(oldExe);
        Path newExe = exe("New Folder\\GameOrbit");
        var current = new StartupRegistration(key, newExe);

        assertEquals(StartupRegistration.State.STALE, current.state());
        assertEquals(StartupRegistration.Repair.REWRITTEN, current.repair());
        assertEquals(StartupRegistration.command(newExe), key.values.get("GameOrbit"));
        assertEquals(1, key.values.size());
        int writes = key.writes;
        assertEquals(StartupRegistration.Repair.NONE, current.repair(), "repair is idempotent");
        assertEquals(writes, key.writes);

        key.values.put("GameOrbit", newExe.toString().toUpperCase(Locale.ROOT) + " --startup");
        assertEquals(StartupRegistration.State.ENABLED, current.state(), "Windows paths are case-insensitive");
        assertEquals(StartupRegistration.Repair.REWRITTEN, current.repair(), "older formats are normalized");
        assertEquals(StartupRegistration.command(newExe), key.values.get("GameOrbit"));
    }

    @Test
    void developmentRunsNeverTouchTheRegistry() throws Exception {
        FakeRunKey key = new FakeRunKey();
        key.values.put("GameOrbit", "\"C:\\Missing\\GameOrbit.exe\" --startup");
        var dev = new StartupRegistration(key, null);
        assertFalse(dev.supported());
        assertEquals(StartupRegistration.State.UNSUPPORTED, dev.state());
        assertEquals(StartupRegistration.Repair.NONE, dev.repair());
        assertThrows(IOException.class, dev::enable);
        assertEquals("\"C:\\Missing\\GameOrbit.exe\" --startup", key.values.get("GameOrbit"));
        assertEquals(0, key.writes);

        assertTrue(StartupRegistration.packagedExecutable(null).isEmpty());
        assertTrue(StartupRegistration.packagedExecutable(" ").isEmpty());
        assertTrue(StartupRegistration.packagedExecutable("C:\\jdk\\bin\\java.exe").isEmpty());
        assertTrue(StartupRegistration.packagedExecutable("C:\\jdk\\bin\\javaw.exe").isEmpty());
        assertTrue(StartupRegistration.packagedExecutable("C:\\GameOrbit\\app").isEmpty());
        assertEquals(Path.of("C:\\Program Files\\GameOrbit\\GameOrbit.exe"),
                StartupRegistration.packagedExecutable("C:\\Program Files\\GameOrbit\\GameOrbit.exe").orElseThrow());
    }

    @Test
    void automaticStartDoesNotOpenASecondWindow() throws Exception {
        Path data = dir.resolve("data");
        try (InstanceGuard first = InstanceGuard.acquireAndMigrate(dir.resolve("legacy"), data)) {
            assertNotNull(first);
            assertNull(InstanceGuard.acquireAndMigrate(dir.resolve("legacy"), data, false));
            assertFalse(Files.exists(data.resolve(InstanceGuard.SHOW_REQUEST)),
                    "an automatic start never brings the running window to the front");
            assertNull(InstanceGuard.acquireAndMigrate(dir.resolve("legacy"), data, true));
            assertTrue(Files.exists(data.resolve(InstanceGuard.SHOW_REQUEST)),
                    "a manual start still asks the running instance to show its window");
        }
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void windowsRegistryAccessWorksOnATemporaryKey() throws Exception {
        String path = "Software\\GameOrbitTest-" + UUID.randomUUID();
        var key = new StartupRegistration.WindowsRunKey(path);
        try {
            assertNull(key.read("GameOrbit"), "missing key reads as absent");
            Path exe = exe("Pasta Com Espaços\\GameOrbit");
            var startup = new StartupRegistration(key, exe);
            startup.enable();
            assertEquals(StartupRegistration.command(exe), key.read("GameOrbit"));
            key.write("Other", "value");
            startup.disable();
            assertNull(key.read("GameOrbit"));
            assertEquals("value", key.read("Other"));
        } finally {
            if (Advapi32Util.registryKeyExists(WinReg.HKEY_CURRENT_USER, path))
                Advapi32Util.registryDeleteKey(WinReg.HKEY_CURRENT_USER, path);
        }
        assertFalse(Advapi32Util.registryKeyExists(WinReg.HKEY_CURRENT_USER, path));
    }
}
