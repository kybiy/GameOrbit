package br.com.gameorbit;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Beta 2 -> Beta 3 regression: upgrading while GameOrbit was open asked for a Windows restart. The jpackage
 * launcher process has no window, so Restart Manager would not close GameOrbit without MSIRMSHUTDOWN=1
 * (scripts/new-installer-resources.ps1); the real upgrade is checked by scripts/installer-lifecycle-test.ps1.
 */
final class InstallerRestartTest {
    private static String script() throws Exception {
        return Files.readString(Path.of("scripts", "new-installer-resources.ps1"), StandardCharsets.UTF_8);
    }

    @Test
    void theInstallerLetsRestartManagerCloseARunningGameOrbit() throws Exception {
        String s = script();
        int declarations = s.indexOf("$declarations = @\"");
        int property = s.indexOf("<Property Id=\"MSIRMSHUTDOWN\" Value=\"1\" />");
        assertTrue(declarations > 0 && property > declarations, "MSIRMSHUTDOWN=1 is declared in the generated main.wxs");
        assertEquals(s.indexOf("Id=\"MSIRMSHUTDOWN\""), s.lastIndexOf("Id=\"MSIRMSHUTDOWN\""), "declared once");
        assertFalse(s.contains("MSIDISABLERMRESTART"), "applications registered for restart are reopened");
        assertFalse(s.contains("REBOOT=ReallySuppress") || s.contains("Id=\"REBOOT\""), "a genuinely needed restart is never suppressed");
    }

    @Test
    void theInspectorFailsWhenTheBuiltInstallerLacksTheProperty() throws Exception {
        String inspector = Files.readString(Path.of("scripts", "inspect-installer.ps1"), StandardCharsets.UTF_8);
        assertTrue(inspector.contains("MSIRMSHUTDOWN"));
    }

    @Test
    void restartRegistrationIsOnlyForTheRealProgramAndOnlyAfterAnInstallerClosedIt() {
        assertTrue(UpdateRestart.shouldRegister(true, false, "C:\\Programs\\GameOrbit\\GameOrbit.exe"));
        assertFalse(UpdateRestart.shouldRegister(true, true, "C:\\Programs\\GameOrbit\\GameOrbit.exe"),
                "an isolated test copy would restart without GAMEORBIT_DATA_DIR, on the real data");
        assertFalse(UpdateRestart.shouldRegister(true, false, null), "development run (no jpackage launcher)");
        assertFalse(UpdateRestart.shouldRegister(true, false, " "));
        assertFalse(UpdateRestart.shouldRegister(false, false, "/opt/gameorbit"));

        int flags = UpdateRestart.FLAGS;
        assertNotEquals(0, flags & UpdateRestart.RESTART_NO_REBOOT, "never reopened after a Windows Update reboot");
        assertNotEquals(0, flags & UpdateRestart.RESTART_NO_CRASH);
        assertNotEquals(0, flags & UpdateRestart.RESTART_NO_HANG);
        assertEquals(0, flags & UpdateRestart.RESTART_NO_PATCH, "reopened after an installer update");
    }

    @Test
    void startupRegistersForRestartBeforeLoadingTheLibrary() throws Exception {
        String app = Files.readString(Path.of("src", "main", "java", "br", "com", "gameorbit", "GameOrbitApp.java"), StandardCharsets.UTF_8);
        int register = app.indexOf("UpdateRestart.register(isolated);");
        int guard = app.indexOf("guard = InstanceGuard.acquireAndMigrate");
        assertTrue(guard > 0 && register > guard, "only the instance that owns the data folder registers");
    }
}
