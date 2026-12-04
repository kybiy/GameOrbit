package br.com.gameorbit.storage;

import br.com.gameorbit.Game;
import br.com.gameorbit.Session;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static br.com.gameorbit.storage.StorageTestSupport.GIB;
import static org.junit.jupiter.api.Assertions.*;

/** Drive totals (dedupe, clamping, estimates) and informational hints. */
class StorageAggregationTest {
    private static final Instant NOW = Instant.parse("2026-12-04T12:00:00Z");
    private static final StorageVolume C = new StorageVolume("C:\\", Path.of("C:\\"), "", "NTFS",
            StorageVolume.Media.SSD, StorageVolume.Bus.NVME, false, 1000 * GIB, 400 * GIB, 4096);

    private static Game g(String id, String platform) {
        return new Game(id, id, platform, "", "", "", true, "", 0, false);
    }

    private static StorageMeasurement walked(String id, String dir, long bytes) {
        return new StorageMeasurement(id, dir, "C:\\", bytes, bytes, true, 1, StorageMeasurement.Source.DISK_WALK, NOW,
                StorageMeasurement.Accuracy.EXACT, StorageMeasurement.Status.MEASURED, "");
    }

    @Test
    void sharedAndNestedFoldersCountOnce() {
        Map<String, Game> games = new HashMap<>();
        for (Game x : List.of(g("riot:lol", "Riot Games"), g("riot:tft", "Riot Games"), g("local:outer", "Local"),
                g("local:inner", "Local"), g("steam:1", "Steam"), g("roblox:player", "Local"))) games.put(x.id(), x);
        Map<String, StorageMeasurement> ms = new HashMap<>();
        ms.put("riot:lol", walked("riot:lol", "C:\\Riot Games\\League of Legends", 20 * GIB));
        ms.put("riot:tft", walked("riot:tft", "C:\\Riot Games\\League of Legends\\", 20 * GIB));
        ms.put("local:outer", walked("local:outer", "C:\\Games\\Pack", 30 * GIB));
        ms.put("local:inner", walked("local:inner", "C:\\Games\\Pack\\Bonus", 5 * GIB));
        ms.put("steam:1", walked("steam:1", "C:\\Steam\\steamapps\\common\\X", 100 * GIB));
        ms.put("roblox:player", walked("roblox:player", "C:\\Users\\u\\AppData\\Local\\Roblox\\Versions", GIB));

        var u = StorageAggregator.volume(C, games, ms);
        assertEquals(151 * GIB, u.gameBytes(), "LoL+TFT once, Bonus inside Pack not added");
        assertEquals(600 * GIB - 151 * GIB, u.otherBytes());
        assertFalse(u.estimate());
        assertEquals(List.of("Steam", "Local", "Riot Games", "Roblox"), u.segments().stream().map(StorageAggregator.Segment::group).toList());
        assertEquals(1, u.segments().stream().filter(s -> s.group().equals("Riot Games")).findFirst().orElseThrow().games());
        double sum = u.otherFraction() + u.freeFraction() + u.segments().stream().mapToDouble(StorageAggregator.Segment::fraction).sum();
        assertEquals(1.0, sum, 1e-9);
        assertEquals(Optional.of("riot:lol"), StorageAggregator.coveredBy("riot:tft", ms));
        assertEquals(Optional.empty(), StorageAggregator.coveredBy("riot:lol", ms));
        assertEquals(Optional.of("local:outer"), StorageAggregator.coveredBy("local:inner", ms));
    }

    @Test
    void unknownSizesAreNeverZeroAndMakeTheTotalAnEstimate() {
        Map<String, Game> games = Map.of("a", g("a", "Xbox"), "b", g("b", "Epic Games"));
        var denied = StorageMeasurement.without("a", "C:\\WindowsApps\\X", "C:\\", StorageMeasurement.Status.INACCESSIBLE, NOW);
        assertFalse(denied.hasSize());
        assertEquals(-1, denied.logicalBytes(), "unknown, not 0 bytes");
        assertEquals(0, denied.diskBytes());
        var manifest = new StorageMeasurement("b", "C:\\Epic\\B", "C:\\", 50 * GIB, -1, false, 0,
                StorageMeasurement.Source.EPIC_MANIFEST, NOW, StorageMeasurement.Accuracy.EXACT, StorageMeasurement.Status.MEASURED, "");
        var u = StorageAggregator.volume(C, games, Map.of("a", denied, "b", manifest));
        assertEquals(1, u.unmeasuredGames());
        assertEquals(1, u.measuredGames());
        assertTrue(u.estimate(), "a game without size and a logical manifest size: other files is an estimate");
        assertEquals(50 * GIB, u.gameBytes());
    }

    @Test
    void gameBytesAboveUsedSpaceAreClampedNotNegative() {
        var small = new StorageVolume("D:\\", Path.of("D:\\"), "", "NTFS", null, null, false, 100 * GIB, 90 * GIB, 4096);
        Map<String, Game> games = Map.of("x", g("x", "Steam"));
        var m = new StorageMeasurement("x", "D:\\S\\common\\X", "D:\\", 40 * GIB, -1, false, 0,
                StorageMeasurement.Source.STEAM_MANIFEST, NOW, StorageMeasurement.Accuracy.EXACT, StorageMeasurement.Status.MEASURED, "");
        var u = StorageAggregator.volume(small, games, Map.of("x", m));
        assertTrue(u.overflow());
        assertTrue(u.estimate());
        assertEquals(0, u.otherBytes());
        assertEquals(0.10, u.segments().getFirst().fraction(), 1e-9, "scaled to the 10 GiB really in use");
        assertEquals(0.90, u.freeFraction(), 1e-9);
        // Uninstalled games and other volumes are ignored.
        var other = StorageAggregator.volume(C, Map.of("x", g("x", "Steam").withInstalled(false)), Map.of("x", m));
        assertEquals(0, other.gameBytes());
    }

    @Test
    void hintsDistinguishNeverFromUnknownAndSkipUserDataFolders() {
        Game never = g("steam:1", "Steam");
        var n = StorageInsights.of(never, List.of(), NOW);
        assertEquals(StorageInsights.LastPlay.NEVER, n.lastPlay());
        assertFalse(n.unplayed30() || n.unplayed90(), "no date: never 'not played for N days'");
        assertFalse(n.any(), "a huge game with no recorded hours is never called rarely played");

        Game hoursWithoutDates = never.withSeconds(50 * 3600);
        var u = StorageInsights.of(hoursWithoutDates, List.of(), NOW);
        assertEquals(StorageInsights.LastPlay.UNKNOWN, u.lastPlay());
        assertFalse(u.any());

        long t = NOW.minus(Duration.ofDays(100)).getEpochSecond();
        var old = StorageInsights.of(hoursWithoutDates, List.of(new Session("s", "steam:1", t - 60, t, 60)), NOW);
        assertTrue(old.unplayed90());
        assertFalse(old.unplayed30(), "only the stronger hint");
        assertEquals(100, old.daysSince());
        long t2 = NOW.minus(Duration.ofDays(45)).getEpochSecond();
        var mid = StorageInsights.of(hoursWithoutDates, List.of(new Session("s", "steam:1", t2 - 60, t2, 60)), NOW);
        assertTrue(mid.unplayed30());

        Game minecraft = new Game("xbox:minecraft_java", "Minecraft", "Xbox", "C:\\.minecraft", "", "", true, "", 0, false);
        assertTrue(StorageInsights.holdsUserData(minecraft));
        assertFalse(StorageInsights.of(minecraft, List.of(new Session("s", minecraft.id(), t - 60, t, 60)), NOW).any(),
                "worlds and mods are never suggested as removable");
        assertEquals("Roblox", StorageAggregator.group(g("roblox:player", "Local")));
        assertEquals("Outros", StorageAggregator.group(g("x", "")));
    }
}
