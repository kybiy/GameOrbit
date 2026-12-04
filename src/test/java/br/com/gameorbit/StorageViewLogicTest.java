package br.com.gameorbit;

import br.com.gameorbit.service.i18n.LanguagePreference;
import br.com.gameorbit.service.i18n.LocalizationService;
import br.com.gameorbit.storage.StorageInsights;
import br.com.gameorbit.storage.StorageMeasurement;
import br.com.gameorbit.ui.ThemeAccessibilityTestAccess;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** Storage page logic without JavaFX: units, safe platform pages, filters, sort, dynamic i18n keys, colours. */
class StorageViewLogicTest {
    private static final Instant NOW = Instant.parse("2026-12-04T12:00:00Z");

    @Test
    void sizesUseBinaryUnitsWithIecSymbols() {
        var en = new LocalizationService(LanguagePreference.EN_US);
        var pt = new LocalizationService(LanguagePreference.PT_BR);
        assertEquals("512 B", StorageView.formatBytes(en, 512));
        assertEquals("1.0 KiB", StorageView.formatBytes(en, 1024));
        assertEquals("1.5 GiB", StorageView.formatBytes(en, 3L << 29));
        assertEquals("1,5 GiB", StorageView.formatBytes(pt, 3L << 29));
        assertEquals("120 GiB", StorageView.formatBytes(en, 120L << 30));
        assertEquals("2.0 TiB", StorageView.formatBytes(en, 2L << 40));
        assertEquals(en.t("common.unavailable"), StorageView.formatBytes(en, -1), "unknown is never 0 B");
    }

    @Test
    void platformPagesNeverStartTheGame() {
        Game steam = new Game("steam:620", "P", "Steam", "", "", "steam://rungameid/620", true, "", 0, false);
        assertEquals("steam://nav/games/details/620", StorageView.platformPage(steam).orElseThrow().toString());
        Game store = new Game("xbox:x", "X", "Xbox", "", "", "shell:AppsFolder\\Microsoft.MinecraftUWP_8wekyb3d8bbwe!App", true, "", 0, false);
        assertEquals("ms-windows-store://pdp/?PFN=Microsoft.MinecraftUWP_8wekyb3d8bbwe", StorageView.platformPage(store).orElseThrow().toString());
        assertTrue(StorageView.platformPage(new Game("epic:a", "A", "Epic Games", "", "", "com.epicgames.launcher://apps/a?action=launch", true, "", 0, false)).isEmpty());
        assertTrue(StorageView.platformPage(new Game("xbox:y", "Y", "Xbox", "", "", "shell:AppsFolder\\bad name!x", true, "", 0, false)).isEmpty());
        assertTrue(StorageView.platformPage(new Game("steam:1;calc", "S", "Steam", "", "", "", true, "", 0, false)).isEmpty());
    }

    private static StorageView.Row row(String name, long bytes, StorageInsights.Insight insight, String group, String vol) {
        Game g = new Game("local:" + name, name, "Local", "", "", "", true, "", 0, false);
        StorageMeasurement m = bytes < 0
                ? StorageMeasurement.without(g.id(), "C:\\" + name, vol, StorageMeasurement.Status.INACCESSIBLE, NOW)
                : new StorageMeasurement(g.id(), "C:\\" + name, vol, bytes, bytes, true, 1, StorageMeasurement.Source.DISK_WALK,
                NOW, StorageMeasurement.Accuracy.EXACT, StorageMeasurement.Status.MEASURED, "");
        return new StorageView.Row(g, m, insight, group, false, "");
    }

    @Test
    void filtersAndSortsFollowTheInsights() {
        var never = new StorageInsights.Insight(StorageInsights.LastPlay.NEVER, null, -1, false, false);
        var unknown = new StorageInsights.Insight(StorageInsights.LastPlay.UNKNOWN, null, -1, false, false);
        var old = new StorageInsights.Insight(StorageInsights.LastPlay.KNOWN, NOW.minusSeconds(100 * 86400L), 100, false, true);
        var mid = new StorageInsights.Insight(StorageInsights.LastPlay.KNOWN, NOW.minusSeconds(40 * 86400L), 40, true, false);
        var a = row("Alpha", 10, old, "Steam", "D:\\");
        var b = row("beta", 30, never, "Local", "C:\\");
        var c = row("Gamma", -1, unknown, "Xbox", "C:\\");
        var d = row("Delta", 20, mid, "Epic Games", "E:\\");
        List<StorageView.Row> all = List.of(a, b, c, d);

        assertEquals(List.of(b, d, a, c), sorted(all, StorageView.Sort.SIZE), "unknown sizes last, never as 0");
        assertEquals(List.of(a, b, d, c), sorted(all, StorageView.Sort.NAME));
        assertEquals(List.of(b, a, d, c), sorted(all, StorageView.Sort.LAST_PLAYED), "never first, unknown last");
        assertEquals(List.of(d, b, a, c), sorted(all, StorageView.Sort.PLATFORM));
        assertEquals(List.of(b, c, a, d), sorted(all, StorageView.Sort.DRIVE));

        assertEquals(List.of(a, d), filter(all, StorageView.Show.UNPLAYED_30), "30+ includes 90+");
        assertEquals(List.of(a), filter(all, StorageView.Show.UNPLAYED_90));
        assertEquals(List.of(b), filter(all, StorageView.Show.NEVER));
        assertEquals(List.of(c), filter(all, StorageView.Show.UNKNOWN));
        assertEquals(List.of(c), filter(all, StorageView.Show.NOT_MEASURED));
        assertEquals(all, filter(all, StorageView.Show.ALL));
        assertFalse(java.util.Arrays.stream(StorageView.Show.values()).anyMatch(v -> v.name().contains("LARGE")),
                "no 'large and little played' filter: missing history is not evidence of little play");
        assertEquals("storage-seg-unknown".substring(12), StorageView.groupKey("Something New"));
        assertEquals("epicgames", StorageView.groupKey("Epic Games"));
        assertEquals("RB", StorageView.code("Roblox"));
    }

    private static List<StorageView.Row> sorted(List<StorageView.Row> rows, StorageView.Sort s) {
        List<StorageView.Row> out = new ArrayList<>(rows);
        out.sort(StorageView.comparator(s));
        return out;
    }

    private static List<StorageView.Row> filter(List<StorageView.Row> rows, StorageView.Show s) {
        return rows.stream().filter(r -> StorageView.matches(s, r)).toList();
    }

    @Test
    void dynamicStorageKeysExistInEveryBundle() throws Exception {
        List<String> keys = new ArrayList<>(List.of("storage.userData", "nav.storage"));
        for (var s : StorageMeasurement.Status.values()) {
            keys.add("storage.status." + s.name());
            keys.add("storage.status.help." + s.name());
        }
        for (var s : StorageMeasurement.Source.values()) keys.add("storage.source." + s.name());
        for (var s : StorageView.Show.values()) keys.add("storage.show." + s.name().toLowerCase(Locale.ROOT));
        for (var s : StorageView.Sort.values()) keys.add("storage.sort." + s.name().toLowerCase(Locale.ROOT));
        for (String bundle : List.of("messages.properties", "messages_en_US.properties", "messages_pt_BR.properties")) {
            Properties p = new Properties();
            try (var in = getClass().getResourceAsStream("/i18n/" + bundle)) {
                p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            }
            List<String> missing = keys.stream().filter(k -> p.getProperty(k, "").isBlank()).toList();
            assertTrue(missing.isEmpty(), bundle + " misses " + missing);
        }
    }

    @Test
    void segmentColoursReadInBothThemes() throws Exception {
        String css;
        try (var in = getClass().getResourceAsStream("/css/gameorbit.css")) {
            css = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        Matcher m = Pattern.compile("\\.storage-seg-[a-z]+(?:, \\.storage-seg-[a-z]+)* \\{ -fx-background-color: (#[0-9a-fA-F]{6}); }").matcher(css);
        int found = 0;
        while (m.find()) {
            String fill = m.group(1);
            found++;
            assertTrue(ThemeAccessibilityTestAccess.contrast(fill, "#ffffff") >= 4.5, fill + ": white code text");
            for (String bg : List.of("#222735", "#1c202c", "#e7eaf2", "#ffffff")) {
                assertTrue(ThemeAccessibilityTestAccess.contrast(fill, bg) >= 3.0, fill + " on " + bg);
            }
        }
        assertEquals(8, found, "one rule per platform colour");
        assertTrue(css.contains(".storage-seg-other { -fx-background-color: linear-gradient"), "other files striped (not colour only)");
    }
}
