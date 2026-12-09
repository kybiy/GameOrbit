package br.com.gameorbit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** Isolated test mode (GAMEORBIT_DATA_DIR): never falls back to, or points at, the real data folder. */
final class IsolatedDataDirectoryTest {
    static final Path NORMAL = Path.of("C:\\Users\\someone\\AppData\\Local\\GameOrbit");

    @TempDir Path dir;

    @Test
    void notSetMeansTheNormalFolder() throws Exception {
        assertNull(GameOrbitApp.isolatedDataDirectory(null, null, NORMAL));
        assertNull(GameOrbitApp.isolatedDataDirectory("  ", "", NORMAL));
    }

    @Test
    void absoluteFolderIsUsedAndThePropertyWins() throws Exception {
        assertEquals(Path.of("D:\\GameOrbit-test\\data"), GameOrbitApp.isolatedDataDirectory(null, "  D:\\GameOrbit-test\\data\\ ", NORMAL));
        assertEquals(Path.of("E:\\a"), GameOrbitApp.isolatedDataDirectory("E:\\a", "D:\\b", NORMAL));
        assertEquals(Path.of("D:\\t"), GameOrbitApp.isolatedDataDirectory(null, "D:\\x\\..\\t", NORMAL), "normalized");
    }

    @Test
    void unusableValuesStopStartupInsteadOfUsingTheRealData() {
        for (String bad : new String[]{"relative\\folder", "GameOrbit", ".", "C:\\Users\\someone\\AppData\\Local\\GameOrbit",
                "c:\\users\\SOMEONE\\appdata\\local\\gameorbit\\", "C:\\Users\\someone\\AppData\\Local\\GameOrbit\\x\\..", "D:\\bad\u0000name"}) {
            assertThrows(GameOrbitApp.IsolatedDataException.class, () -> GameOrbitApp.isolatedDataDirectory(null, bad, NORMAL), bad);
        }
    }

    @Test
    void disabledStartupRegistrationNeverTouchesTheRegistry() throws Exception {
        StartupRegistration s = StartupRegistration.disabled();
        assertFalse(s.supported());
        assertEquals(StartupRegistration.State.UNSUPPORTED, s.state());
        assertEquals(StartupRegistration.Repair.NONE, s.repair());
    }

    @Test
    void anIsolatedFolderNeverMigratesGameShelfData() throws Exception {
        Path legacy = Files.createDirectories(dir.resolve("GameShelf"));
        Files.writeString(legacy.resolve("library.properties"), "x=1");
        Path test = dir.resolve("isolated");
        // What GameOrbitApp passes as the legacy folder in isolated mode:
        try (InstanceGuard g = InstanceGuard.acquireAndMigrate(test.resolve(".no-legacy-migration"), test, false)) {
            assertNotNull(g);
        }
        assertFalse(Files.exists(test.resolve("library.properties")));
        assertTrue(Files.exists(legacy.resolve("library.properties")), "legacy folder untouched");
    }
}
