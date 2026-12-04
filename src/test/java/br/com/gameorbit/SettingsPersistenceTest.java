package br.com.gameorbit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Beta 1 regression: user preferences survive restarts and updates. The database lives in a temporary
 * folder; the SteamGridDB key is a dummy value sealed by {@link StorageReliabilityTest.FakeCodec}.
 */
final class SettingsPersistenceTest {
    @TempDir Path dir;

    /** Every kind of preference GameOrbit persists, with non-default values. */
    private static final Map<String, String> PREFERENCES = new LinkedHashMap<>();
    static {
        PREFERENCES.put("language", "en_US");
        PREFERENCES.put("settings.lightTheme", "true");
        PREFERENCES.put("accent", "#3366ff");
        PREFERENCES.put("settings.animations", "false");
        PREFERENCES.put("settings.compactMenu", "true");
        PREFERENCES.put("coverSize", "222");
        PREFERENCES.put("cacheMb", "512");
        PREFERENCES.put("tray", "true");
        PREFERENCES.put("startup.minimized", "true");
        PREFERENCES.put("settings.offline", "true");
        PREFERENCES.put("settings.scanOnStart", "false");
        PREFERENCES.put("update.auto", "false");
        PREFERENCES.put("update.channel", "experimental");
        PREFERENCES.put("update.ignored", "0.1.0-beta.2");
        PREFERENCES.put("directLaunch.minecraft", "true");
        PREFERENCES.put("customSearchDirs", "D:\\Jogos|E:\\Portáteis");
        PREFERENCES.put("cover.steam:1091500", "https://cdn2.steamgriddb.com/grid/x.png");
        PREFERENCES.put("args.local:game", "-windowed");
    }

    private Path legacy() { return dir.resolve("library.properties"); }

    private Map<String, String> storedRows() throws Exception {
        Map<String, String> rows = new TreeMap<>();
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("library.db"));
             var r = c.createStatement().executeQuery("SELECT name,value FROM setting")) {
            while (r.next()) rows.put(r.getString(1), r.getString(2));
        }
        return rows;
    }

    @Test
    void everyPreferenceAndTheEncryptedKeySurviveRestartsAndUpdates() throws Exception {
        var codec = new StorageReliabilityTest.FakeCodec();
        Library first = new Library(legacy(), codec);
        first.add(new Game("local:game", "Game", "Local", "", "Game.exe", "", true, "", 0, true));
        PREFERENCES.forEach(first::settingValue);
        first.settingValue("gridDbKey", "dummy-test-key");
        first.save();

        String sealed = storedRows().get("gridDbKey");
        assertTrue(sealed.startsWith(Credential.PREFIX), "the key is encrypted at rest");
        assertFalse(sealed.contains("dummy-test-key"), "no plaintext copy on disk");

        // Each new Library is a restart; the same file opened by the next version is an update.
        for (int restart = 0; restart < 3; restart++) {
            Library reopened = new Library(legacy(), codec);
            PREFERENCES.forEach((k, v) -> assertEquals(v, reopened.setting(k, "<missing>"), k));
            assertEquals("dummy-test-key", reopened.setting("gridDbKey", ""));
            assertTrue(reopened.get("local:game").favorite(), "favorites are kept");
            reopened.checkpoint(new Session("s" + restart, "local:game", 10L * restart + 1, 10L * restart + 6, 5), 5);
            reopened.save(); // a save with only playtime changes must not reset or re-write preferences
            assertEquals(sealed, storedRows().get("gridDbKey"), "the sealed key is never rewritten without a change");
        }
        assertEquals(15, new Library(legacy(), codec).get("local:game").seconds());
    }

    @Test
    void defaultsAreOnlyUsedForMissingSettingsAndNeverWritten() throws Exception {
        var codec = new StorageReliabilityTest.FakeCodec();
        Library lib = new Library(legacy(), codec);
        lib.settingValue("update.channel", "experimental");
        lib.save();
        Map<String, String> before = storedRows();

        Library reopened = new Library(legacy(), codec);
        assertEquals("experimental", reopened.setting("update.channel", "stable"), "a stored value wins over the default");
        assertEquals("system", reopened.setting("language", "system"), "a missing value falls back to the default");
        assertEquals("false", reopened.setting("startup.minimized", "false"));
        reopened.save();
        assertEquals(before, storedRows(), "reading defaults never stores them, so nothing is reset later");
    }

    @Test
    void temporaryDecryptionFailureKeepsTheKeyAndEveryOtherPreference() throws Exception {
        var codec = new StorageReliabilityTest.FakeCodec();
        Library lib = new Library(legacy(), codec);
        lib.settingValue("gridDbKey", "dummy-test-key");
        lib.settingValue("language", "pt_BR");
        lib.save();
        String sealed = storedRows().get("gridDbKey");

        var broken = new StorageReliabilityTest.FakeCodec();
        broken.unlockFails = true; // e.g. DPAPI unavailable for a moment after an update
        Library degraded = new Library(legacy(), broken);
        assertEquals(Credential.Status.UNLOCK_FAILED, degraded.credentialStatus());
        degraded.settingValue("coverSize", "176"); // the user changes something else meanwhile
        degraded.save();
        assertEquals(sealed, storedRows().get("gridDbKey"), "the encrypted value is not erased");

        Library recovered = new Library(legacy(), codec);
        assertEquals("dummy-test-key", recovered.setting("gridDbKey", ""));
        assertEquals("pt_BR", recovered.setting("language", ""));
        assertEquals("176", recovered.setting("coverSize", ""));
    }

    @Test
    void anUnreadableDatabaseIsReportedAndNeverReplaced() throws Exception {
        Path db = dir.resolve("library.db");
        byte[] damaged = "not a SQLite database, but maybe recoverable user data".getBytes(StandardCharsets.UTF_8);
        Files.write(db, damaged);

        assertThrows(Exception.class, () -> new Library(legacy(), new StorageReliabilityTest.FakeCodec()),
                "loading fails visibly instead of starting with empty settings");
        assertArrayEquals(damaged, Files.readAllBytes(db), "the original file is left exactly as it was");
    }
}
