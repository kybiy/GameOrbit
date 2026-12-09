package br.com.gameorbit;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Files in use during an upgrade (Beta 2 -> Beta 3 asked for a Windows restart). The installer never
 * force-closes programs: it asks GameOrbit itself to close (close-for-update.request) and lets Restart
 * Manager only detect files in use. The real behaviour is checked by scripts/installer-lifecycle-test.ps1.
 */
final class InstallerRestartTest {
    private static String script() throws Exception {
        return Files.readString(Path.of("scripts", "new-installer-resources.ps1"), StandardCharsets.UTF_8);
    }

    /** The part of the script that becomes main.wxs, and the close script, without the explanatory comments. */
    private static String generated() throws Exception {
        String s = script();
        return s.substring(s.indexOf("$closeScript = @'"));
    }

    @Test
    void noForcedShutdownAndRestartManagerOnlyDetects() throws Exception {
        String g = generated();
        assertFalse(g.contains("MSIRMSHUTDOWN"), "MSIRMSHUTDOWN 1/2 force-close any program holding a file");
        assertTrue(g.contains("<Property Id=\"MSIRESTARTMANAGERCONTROL\" Value=\"Disable\" />"));
        assertFalse(g.contains("REBOOT=ReallySuppress") || g.contains("Id=\"REBOOT\""), "a genuinely needed restart is never suppressed");
    }

    @Test
    void theCloseStepOnlyAsksAndWaitsForThisInstallationsGameOrbit() throws Exception {
        String s = script();
        String close = s.substring(s.indexOf("$closeScript = @'"), s.indexOf("'@", s.indexOf("$closeScript = @'")));
        assertTrue(close.contains(InstanceGuard.CLOSE_FOR_UPDATE_REQUEST), "the request the app reads");
        assertTrue(close.contains("instance.lock"), "waits for the instance that holds the data folder");
        assertTrue(close.contains("JarsInUse"), "and until its program files are closed");
        assertTrue(close.contains("AddSeconds(8)"), "an older version that ignores the request is not waited for");
        for (String kill : new String[]{"Stop-Process", "Kill(", "taskkill", "TerminateProcess", "-Force -Id"}) {
            assertFalse(close.contains(kill), "never kills: " + kill);
        }
        assertTrue(close.contains("AddSeconds(60)"), "bounded wait");
        assertTrue(close.contains("WriteAllText($req, $exe)"), "the request names this installation");
        assertTrue(close.contains("exit 0"), "never fails the installation");
        assertFalse(close.contains("\""), "passed inside -Command \"...\"");

        String g = generated();
        assertTrue(g.contains("<CustomAction Id=\"GameOrbitCloseForUpdate\" Directory=\"TARGETDIR\" Execute=\"immediate\" Return=\"ignore\""));
        assertTrue(g.contains("<Custom Action=\"GameOrbitCloseForUpdate\" After=\"GameOrbitSetDataDir\">JP_UPGRADABLE_FOUND OR REMOVE=\"ALL\"</Custom>"),
                "before Restart Manager checks files in use; upgrades and uninstalls only");
    }

    @Test
    void theInspectorRejectsForcedShutdownAndAMissingCloseStep() throws Exception {
        String inspector = Files.readString(Path.of("scripts", "inspect-installer.ps1"), StandardCharsets.UTF_8);
        assertTrue(inspector.contains("if ($rmShutdown) { $problems +="));
        assertTrue(inspector.contains("-ne 'Disable'"));
        assertTrue(inspector.contains("GameOrbitCloseForUpdate"));
    }

    @Test
    void noRestartRegistration() throws Exception {
        String app = Files.readString(Path.of("src", "main", "java", "br", "com", "gameorbit", "GameOrbitApp.java"), StandardCharsets.UTF_8);
        assertFalse(app.contains("RegisterApplicationRestart") || app.contains("UpdateRestart"),
                "nothing is reopened by Restart Manager: it no longer closes GameOrbit");
    }
}
