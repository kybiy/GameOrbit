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

    /** In-memory StartupApproved\Run key, with entries of other programs. */
    static final class FakeApprovalKey implements StartupRegistration.ApprovalKey {
        final Map<String, byte[]> values = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        boolean fail;

        @Override public byte[] read(String name) throws IOException {
            if (fail) throw new IOException("Access is denied");
            return values.get(name);
        }

        @Override public void write(String name, byte[] data) throws IOException {
            if (fail) throw new IOException("Access is denied");
            values.put(name, data);
        }

        @Override public void delete(String name) throws IOException {
            if (fail) throw new IOException("Access is denied");
            values.remove(name);
        }
    }

    /** Bytes read from a real Windows 11 StartupApproved\Run key (2026-12-02). */
    static final byte[] WINDOWS_ENABLED = {2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
    static final byte[] WINDOWS_DISABLED = {3, 0, 0, 0, (byte) 0x63, (byte) 0x93, (byte) 0x80, (byte) 0x86, (byte) 0xD3, 0x41, (byte) 0xDD, 1};

    @Test
    void windowsStartupSwitchFormatObservedOnWindows11() {
        assertEquals(StartupRegistration.Approval.NONE, StartupRegistration.approvalOf(null), "never toggled = enabled");
        assertEquals(StartupRegistration.Approval.ENABLED, StartupRegistration.approvalOf(WINDOWS_ENABLED));
        assertEquals(StartupRegistration.Approval.DISABLED, StartupRegistration.approvalOf(WINDOWS_DISABLED));
        assertEquals(StartupRegistration.Approval.UNKNOWN, StartupRegistration.approvalOf(new byte[0]));
        assertEquals(StartupRegistration.Approval.UNKNOWN, StartupRegistration.approvalOf(new byte[]{6, 0, 0, 0}),
                "formats not observed are not guessed");
        assertEquals(StartupRegistration.Approval.UNKNOWN, StartupRegistration.approvalOf(new byte[]{7, 0, 0, 0}));
        assertArrayEquals(WINDOWS_ENABLED, StartupRegistration.APPROVED_ENABLED);
    }

    @Test
    void entryTurnedOffInWindowsIsReportedAndNeverReEnabledSilently() throws Exception {
        FakeRunKey run = new FakeRunKey();
        FakeApprovalKey approved = new FakeApprovalKey();
        approved.values.put("Steam", WINDOWS_DISABLED.clone());
        Path exe = exe("GameOrbit");
        var startup = new StartupRegistration(run, approved, exe);
        startup.enable();
        assertEquals(StartupRegistration.State.ENABLED, startup.state());
        assertNull(approved.values.get("GameOrbit"), "enabling a never-toggled entry writes no switch value");

        approved.values.put("GameOrbit", WINDOWS_DISABLED.clone()); // user turns it off in Task Manager
        assertEquals(StartupRegistration.State.DISABLED_BY_WINDOWS, startup.state());
        assertEquals(StartupRegistration.Repair.NONE, startup.repair());
        assertArrayEquals(WINDOWS_DISABLED, approved.values.get("GameOrbit"), "startup repair keeps Windows' choice");
        Files.delete(exe);
        Path moved = exe("Moved");
        var after = new StartupRegistration(run, approved, moved);
        assertEquals(StartupRegistration.Repair.REWRITTEN, after.repair(), "path repaired after moving");
        assertArrayEquals(WINDOWS_DISABLED, approved.values.get("GameOrbit"), "...and still off");
        assertEquals(StartupRegistration.State.DISABLED_BY_WINDOWS, after.state());

        after.enable(); // the user turns it on again in GameOrbit
        assertEquals(StartupRegistration.State.ENABLED, after.state());
        assertArrayEquals(StartupRegistration.APPROVED_ENABLED, approved.values.get("GameOrbit"));
        assertArrayEquals(WINDOWS_DISABLED, approved.values.get("Steam"), "other programs untouched");
        assertEquals(1, run.values.size());

        after.disable();
        assertNull(run.values.get("GameOrbit"));
        assertNull(approved.values.get("GameOrbit"), "our switch value is removed with the entry");
        assertNotNull(approved.values.get("Steam"));
    }

    @Test
    void unrecognizedOrUnreadableWindowsSwitch() throws Exception {
        FakeRunKey run = new FakeRunKey();
        FakeApprovalKey approved = new FakeApprovalKey();
        var startup = new StartupRegistration(run, approved, exe("GameOrbit"));
        startup.enable();
        approved.values.put("GameOrbit", new byte[]{9, 9});
        assertEquals(StartupRegistration.State.ENABLED_UNVERIFIED, startup.state());
        startup.enable();
        assertEquals(StartupRegistration.State.ENABLED, startup.state(), "turning on in GameOrbit writes the known enabled format");
        approved.fail = true;
        assertEquals(StartupRegistration.State.ERROR, startup.state());
        assertThrows(IOException.class, startup::enable);
    }

    @Test
    void anotherCopyKeepsItsWindowsSwitch() throws Exception {
        FakeRunKey run = new FakeRunKey();
        FakeApprovalKey approved = new FakeApprovalKey();
        var installed = new StartupRegistration(run, approved, exe("Installed"));
        var portable = new StartupRegistration(run, approved, exe("Portable"));
        installed.enable();
        approved.values.put("GameOrbit", WINDOWS_DISABLED.clone());
        assertEquals(StartupRegistration.State.OTHER_COPY, portable.state());
        portable.disable();
        assertNotNull(run.values.get("GameOrbit"));
        assertArrayEquals(WINDOWS_DISABLED, approved.values.get("GameOrbit"));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void windowsSwitchAccessWorksOnATemporaryKey() throws Exception {
        String suffix = UUID.randomUUID().toString();
        String runPath = "Software\\GameOrbitTest-" + suffix + "\\Run";
        String approvedPath = "Software\\GameOrbitTest-" + suffix + "\\StartupApproved\\Run";
        try {
            var approved = new StartupRegistration.WindowsApprovalKey(approvedPath);
            var startup = new StartupRegistration(new StartupRegistration.WindowsRunKey(runPath), approved, exe("Temp Key"));
            startup.enable();
            approved.write("GameOrbit", WINDOWS_DISABLED.clone());
            assertArrayEquals(WINDOWS_DISABLED, approved.read("GameOrbit"));
            assertEquals(StartupRegistration.State.DISABLED_BY_WINDOWS, startup.state());
            startup.enable();
            assertArrayEquals(StartupRegistration.APPROVED_ENABLED, approved.read("GameOrbit"));
            startup.disable();
            assertNull(approved.read("GameOrbit"));
        } finally {
            Advapi32Util.registryDeleteKey(WinReg.HKEY_CURRENT_USER, "Software\\GameOrbitTest-" + suffix + "\\StartupApproved\\Run");
            Advapi32Util.registryDeleteKey(WinReg.HKEY_CURRENT_USER, "Software\\GameOrbitTest-" + suffix + "\\StartupApproved");
            Advapi32Util.registryDeleteKey(WinReg.HKEY_CURRENT_USER, "Software\\GameOrbitTest-" + suffix + "\\Run");
            Advapi32Util.registryDeleteKey(WinReg.HKEY_CURRENT_USER, "Software\\GameOrbitTest-" + suffix);
        }
        assertFalse(Advapi32Util.registryKeyExists(WinReg.HKEY_CURRENT_USER, "Software\\GameOrbitTest-" + suffix));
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

        String installedCommand = key.values.get("GameOrbit");
        assertThrows(StartupRegistration.OtherCopyException.class, port::enable,
                "a portable copy never takes over the installed app's entry");
        assertEquals(installedCommand, key.values.get("GameOrbit"));
        assertEquals(StartupRegistration.State.ENABLED, inst.state());

        inst.disable();
        port.enable();
        assertEquals(StartupRegistration.State.ENABLED, port.state(), "after turning it off in the other copy, this copy can use it");
        assertEquals(StartupRegistration.State.OTHER_COPY, inst.state());
        assertThrows(StartupRegistration.OtherCopyException.class, inst::enable, "and the installed app does not take it back silently");
        assertEquals(1, key.values.size());
    }

    @Test
    void upgradeKeepsTheStartupPreferenceIncludingAnEntryTurnedOffInWindows() throws Exception {
        FakeRunKey run = new FakeRunKey();
        FakeApprovalKey approved = new FakeApprovalKey();
        Path installed = exe("AppData\\Local\\GameOrbit");
        new StartupRegistration(run, approved, installed).enable();
        String before = run.values.get("GameOrbit");

        // Same folder after an upgrade (the MSI never touches the Run value while upgrading): nothing is rewritten.
        var upgraded = new StartupRegistration(run, approved, installed);
        int writes = run.writes;
        assertEquals(StartupRegistration.Repair.NONE, upgraded.repair());
        assertEquals(writes, run.writes);
        assertEquals(before, run.values.get("GameOrbit"));
        assertEquals(StartupRegistration.State.ENABLED, upgraded.state());

        // Turned off in Task Manager, then the app moves to another folder: the entry follows, still off.
        approved.values.put("GameOrbit", WINDOWS_DISABLED.clone());
        Files.delete(installed);
        var moved = new StartupRegistration(run, approved, exe("AppData\\Local\\Programs\\GameOrbit"));
        assertEquals(StartupRegistration.Repair.REWRITTEN, moved.repair());
        assertEquals(StartupRegistration.State.DISABLED_BY_WINDOWS, moved.state(), "an update never re-enables an entry turned off in Windows");
        assertArrayEquals(WINDOWS_DISABLED, approved.values.get("GameOrbit"));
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

    @Test
    void installerMovesAnEntryOfThePreviousInstallFolderAndLeavesEverythingElse() throws Exception {
        FakeRunKey run = new FakeRunKey();
        FakeApprovalKey approved = new FakeApprovalKey();
        Path oldFolder = dir.resolve("Local/GameOrbit");
        Path oldExe = exe("Local/GameOrbit");
        Path newExe = exe("Local/Programs/GameOrbit");
        var installed = new StartupRegistration(run, approved, newExe);

        // No entry: the installer never creates one.
        assertEquals(StartupRegistration.Repair.NONE, installed.repairAfterInstall(oldFolder));
        assertTrue(run.values.isEmpty());

        // Beta 1 entry, turned off in Task Manager; its exe may still be in use while the upgrade runs.
        new StartupRegistration(run, approved, oldExe).enable();
        approved.values.put("GameOrbit", WINDOWS_DISABLED.clone());
        assertEquals(StartupRegistration.Repair.REWRITTEN, installed.repairAfterInstall(oldFolder));
        assertEquals(StartupRegistration.command(newExe), run.values.get("GameOrbit"));
        assertArrayEquals(WINDOWS_DISABLED, approved.values.get("GameOrbit"), "Windows' choice is kept");
        assertEquals(StartupRegistration.State.DISABLED_BY_WINDOWS, installed.state());
        int writes = run.writes;
        assertEquals(StartupRegistration.Repair.NONE, installed.repairAfterInstall(oldFolder), "idempotent");
        assertEquals(writes, run.writes);

        // A portable copy that still exists keeps its entry.
        Path portable = exe("Portable/GameOrbit");
        run.values.put("GameOrbit", StartupRegistration.command(portable));
        assertEquals(StartupRegistration.Repair.NONE, installed.repairAfterInstall(oldFolder));
        assertEquals(StartupRegistration.command(portable), run.values.get("GameOrbit"));

        // An entry whose exe no longer exists anywhere points to the installed app.
        Files.delete(portable);
        assertEquals(StartupRegistration.Repair.REWRITTEN, installed.repairAfterInstall(oldFolder));
        assertEquals(StartupRegistration.command(newExe), run.values.get("GameOrbit"));
    }
}
