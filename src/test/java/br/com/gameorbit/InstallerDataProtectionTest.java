package br.com.gameorbit;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Beta 1 regression: the installer folder (%LOCALAPPDATA%\GameOrbit) is also the data folder, and the
 * RemoveFolderEx row jpackage generates erased it on every upgrade and uninstall. These checks keep the
 * protection and the upgrade conditions in scripts/new-installer-resources.ps1; the built MSI is checked
 * by scripts/inspect-installer.ps1 (which fails if a RemoveFolderEx row is left unprotected).
 */
final class InstallerDataProtectionTest {
    private static final String PROPERTY = "RM_RF48431AECBD69377EA800D62616352F20";

    private static String script() throws Exception {
        return Files.readString(Path.of("scripts", "new-installer-resources.ps1"), StandardCharsets.UTF_8);
    }

    @Test
    void theRemoveFolderPropertyIsClearedInThisPackageBeforeItCanRun() throws Exception {
        String s = script();
        assertTrue(s.contains("$removeFolderProperty = '" + PROPERTY + "'"));
        assertTrue(s.contains("<CustomAction Id=\"GameOrbitKeepDataInThisUninstall\" Property=\"$removeFolderProperty\" Value=\"[GAMEORBIT_NO_FOLDER_TO_REMOVE]\" />"),
                "the property is set to an undefined (empty) property, so WixRemoveFoldersEx skips the row");
        assertTrue(s.contains("<Custom Action=\"GameOrbitKeepDataInThisUninstall\" After=\"AppSearch\" />"),
                "unconditional, right after the registry search that fills the property");
    }

    @Test
    void thePreviousVersionsUninstallCannotRemoveTheDataFolderDuringAnUpgrade() throws Exception {
        String s = script();
        assertTrue(s.contains("<Custom Action=\"GameOrbitKeepDataInOldUninstall\" Before=\"InstallInitialize\" />"));
        int start = s.indexOf("<CustomAction Id=\"GameOrbitKeepDataInOldUninstall\"");
        String action = s.substring(start, s.indexOf("/>", start));
        assertTrue(action.contains("Return=\"ignore\"") && action.contains("Execute=\"immediate\""));
        assertTrue(action.contains("query HKCU\\Software\\kybiy\\GameOrbit')"), "only GameOrbit's own version keys");
        assertTrue(action.contains("delete &quot;%k&quot; /v $removeFolderProperty /f"), "only that value, never a whole key");
        assertFalse(action.contains("/va"), "no other value is deleted");
    }

    @Test
    void upgradesStillKeepTheStartupEntryAndTheMinecraftOption() throws Exception {
        String s = script();
        for (String id : new String[] {"GameOrbitRemoveRunValue", "GameOrbitRemoveApprovedValue", "GameOrbitCleanupDirectLaunch"}) {
            int at = s.indexOf("<Custom Action=\"" + id + "\"");
            assertTrue(at > 0, id);
            String condition = s.substring(at, s.indexOf("</Custom>", at));
            assertTrue(condition.contains("REMOVE=\"ALL\" AND NOT UPGRADINGPRODUCTCODE"), id + " runs only on a full uninstall");
        }
    }

    private static String build() throws Exception {
        return Files.readString(Path.of("build-windows.ps1"), StandardCharsets.UTF_8);
    }

    private static String customAction(String s, String id) {
        int at = s.indexOf("<CustomAction Id=\"" + id + "\"");
        assertTrue(at > 0, id);
        return s.substring(at, s.indexOf("/>", at));
    }

    @Test
    void theProgramIsInstalledOutsideTheDataFolderAndAnOverlappingFolderIsRejected() throws Exception {
        String b = build(), s = script();
        assertTrue(b.contains("--install-dir \"Programs" + (char) 92 + "GameOrbit\""), "installer: %LOCALAPPDATA%/Programs/GameOrbit");
        assertTrue(Files.readString(Path.of("scripts", "inspect-installer.ps1"), StandardCharsets.UTF_8)
                .contains("--install-dir \"Programs" + (char) 92 + "GameOrbit\""), "the inspected MSI matches the real one");
        assertTrue(s.contains("<CustomAction Id=\"GameOrbitSetDataDir\" Property=\"GAMEORBIT_DATA_DIR\" Value=\"[LocalAppDataFolder]GameOrbit" + (char) 92 + "\" />"));
        assertTrue(s.contains("<Custom Action=\"GameOrbitSetDataDir\" After=\"CostFinalize\" />"), "after the folder chosen in the dialog is resolved");
        assertTrue(s.contains("<Custom Action=\"GameOrbitRejectDataDirOverlap\" After=\"GameOrbitSetDataDir\">NOT REMOVE AND "
                + "(INSTALLDIR ~&lt;&lt; GAMEORBIT_DATA_DIR OR GAMEORBIT_DATA_DIR ~&lt;&lt; INSTALLDIR)</Custom>"),
                "the same folder, a folder inside the data folder, or one that contains it is refused");
        assertTrue(customAction(s, "GameOrbitRejectDataDirOverlap").contains("Error="), "type 19: stops the installation");
        // Beta 1's folder is still the data folder: the Programs parent is removed only when empty.
        assertTrue(s.contains("<RemoveFolder Id=\"GameOrbitRemoveProgramsFolderIfEmpty\" On=\"uninstall\" />"));
        assertFalse(s.contains("<util:RemoveFolderEx") || s.contains("<RemoveFolderEx"), "no recursive removal is ever added");
    }

    @Test
    void aVerifiedRecoveryCopyIsMadeBeforeThePreviousVersionIsRemoved() throws Exception {
        String s = script();
        String copy = customAction(s, "GameOrbitRecoveryCopy");
        assertTrue(copy.contains("Execute=\"deferred\"") && copy.contains("Return=\"check\"") && copy.contains("Impersonate=\"yes\""),
                "inside the transaction, as the user, and a failure rolls the installation back");
        assertTrue(copy.contains("--installer-recovery-copy --localappdata &quot;[LocalAppDataFolder].&quot;"));
        assertTrue(s.contains("<Custom Action=\"GameOrbitRecoveryCopy\" After=\"InstallFiles\">NOT REMOVE</Custom>"));
        // jpackage removes the previous version before CostInitialize; the script moves it after the
        // transaction that holds the copy, so the old version is still installed if the copy fails.
        assertTrue(s.contains("$earlyRemove = '<RemoveExistingProducts Before=\"CostInitialize\"/>'"));
        assertTrue(s.contains("'<InstallExecute Before=\"InstallFinalize\"/>'") && s.contains("'<RemoveExistingProducts After=\"InstallExecute\"/>'"));
        String repair = customAction(s, "GameOrbitFinishUpgrade");
        assertTrue(repair.contains("Return=\"ignore\"") && repair.contains("--installer-finish-upgrade"));
        assertTrue(s.contains("<Custom Action=\"GameOrbitFinishUpgrade\" After=\"RemoveExistingProducts\">NOT REMOVE</Custom>"));
        assertEquals(InstallerRecovery.COPY_FLAG, "--installer-recovery-copy");
        assertEquals(InstallerRecovery.FINISH_FLAG, "--installer-finish-upgrade");
    }

    @Test
    void theRealInstallerTestRunsOnlyOnADisposableRunner() throws Exception {
        String s = Files.readString(Path.of("scripts", "installer-lifecycle-test.ps1"), StandardCharsets.UTF_8);
        int guard = s.indexOf("if ($env:GITHUB_ACTIONS -ne 'true' -or $env:RUNNER_ENVIRONMENT -ne 'github-hosted') {");
        assertTrue(guard > 0, "refuses to run outside a GitHub-hosted runner");
        assertTrue(guard < s.indexOf("New-Item") && guard < s.indexOf("function "), "before anything is created, installed or removed");
    }
}
