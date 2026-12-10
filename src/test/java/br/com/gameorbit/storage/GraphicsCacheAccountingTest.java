package br.com.gameorbit.storage;

import br.com.gameorbit.Game;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static br.com.gameorbit.storage.StorageTestSupport.GIB;
import static org.junit.jupiter.api.Assertions.*;

/** How measured graphics caches are split out of "Other files" on the drive bar. */
class GraphicsCacheAccountingTest {
    private static final Instant NOW = Instant.parse("2026-12-04T12:00:00Z");
    private static final StorageVolume C = new StorageVolume("C:\\", Path.of("C:\\"), "", "NTFS",
            StorageVolume.Media.SSD, StorageVolume.Bus.NVME, false, 1000 * GIB, 400 * GIB, 4096); // used: 600 GiB

    private static GraphicsCache cache(GraphicsCache.Vendor v, String label, String dir) {
        return GraphicsCache.of(v, label, Path.of(dir), "");
    }

    private static StorageMeasurement sized(GraphicsCache c, long bytes) {
        return new StorageMeasurement(c.id(), c.directory().toString(), "C:\\", bytes, bytes, true, 10,
                StorageMeasurement.Source.DISK_WALK, NOW, StorageMeasurement.Accuracy.EXACT, StorageMeasurement.Status.MEASURED, "");
    }

    private static StorageMeasurement pending(GraphicsCache c) {
        return StorageMeasurement.without(c.id(), c.directory().toString(), "C:\\", StorageMeasurement.Status.PENDING, NOW);
    }

    private static StorageMeasurement game(String id, String dir, long bytes) {
        return new StorageMeasurement(id, dir, "C:\\", bytes, bytes, true, 1, StorageMeasurement.Source.DISK_WALK, NOW,
                StorageMeasurement.Accuracy.EXACT, StorageMeasurement.Status.MEASURED, "");
    }

    private static Game g(String id) {
        return new Game(id, id, "Local", "", "", "", true, "", 0, false);
    }

    @Test
    void measuredCachesAreSeparateSegmentsAndLeaveOtherFilesIntact() {
        var dx = cache(GraphicsCache.Vendor.NVIDIA, "DXCache", "C:\\Users\\u\\AppData\\Local\\NVIDIA\\DXCache");
        var gl = cache(GraphicsCache.Vendor.NVIDIA, "GLCache", "C:\\Users\\u\\AppData\\Local\\NVIDIA\\GLCache");
        var d3d = cache(GraphicsCache.Vendor.MICROSOFT, "D3DSCache", "C:\\Users\\u\\AppData\\Local\\D3DSCache");
        var u = StorageAggregator.volume(C, Map.of("local:a", g("local:a")), Map.of("local:a", game("local:a", "C:\\Games\\A", 100 * GIB)),
                List.of(new StorageAggregator.CacheUsage(dx, sized(dx, 6 * GIB)), new StorageAggregator.CacheUsage(gl, sized(gl, 2 * GIB)),
                        new StorageAggregator.CacheUsage(d3d, sized(d3d, 4 * GIB))));
        assertEquals(12 * GIB, u.cacheBytes());
        assertEquals(2, u.cacheSegments().size());
        assertEquals("NVIDIA", u.cacheSegments().get(0).group());
        assertEquals(8 * GIB, u.cacheSegments().get(0).bytes());
        assertEquals(2, u.cacheSegments().get(0).games(), "two NVIDIA cache folders");
        assertEquals(600 * GIB - 100 * GIB - 12 * GIB, u.otherBytes(), "caches deducted from other files");
        assertFalse(u.overflow());
        assertEquals(0, u.unmeasuredCaches());
        double sum = u.segments().stream().mapToDouble(StorageAggregator.Segment::fraction).sum()
                + u.cacheSegments().stream().mapToDouble(StorageAggregator.Segment::fraction).sum()
                + u.otherFraction() + u.freeFraction();
        assertTrue(sum <= 1.0000001, "fractions never exceed the drive: " + sum);
    }

    @Test
    void aCacheInsideACountedFolderIsNotCountedTwice() {
        var inGame = cache(GraphicsCache.Vendor.STEAM, "730", "C:\\Games\\Big\\ShaderCache");
        var nestedInCache = cache(GraphicsCache.Vendor.AMD, "VkCache", "C:\\Users\\u\\AppData\\Local\\NVIDIA\\DXCache\\sub");
        var outer = cache(GraphicsCache.Vendor.NVIDIA, "DXCache", "C:\\Users\\u\\AppData\\Local\\NVIDIA\\DXCache");
        var u = StorageAggregator.volume(C, Map.of("local:big", g("local:big")), Map.of("local:big", game("local:big", "C:\\Games\\Big", 50 * GIB)),
                List.of(new StorageAggregator.CacheUsage(inGame, sized(inGame, 3 * GIB)),
                        new StorageAggregator.CacheUsage(outer, sized(outer, 5 * GIB)),
                        new StorageAggregator.CacheUsage(nestedInCache, sized(nestedInCache, 1 * GIB))));
        assertEquals(5 * GIB, u.cacheBytes(), "only the outer cache; the others are already inside counted folders");
        assertEquals(550 * GIB - 5 * GIB, u.otherBytes());
    }

    @Test
    void unmeasuredCachesStayInOtherFilesAndMakeTheVolumeAnEstimate() {
        var dx = cache(GraphicsCache.Vendor.NVIDIA, "DXCache", "C:\\x\\DXCache");
        var gl = cache(GraphicsCache.Vendor.NVIDIA, "GLCache", "C:\\x\\GLCache");
        var u = StorageAggregator.volume(C, Map.of(), Map.of(),
                List.of(new StorageAggregator.CacheUsage(dx, sized(dx, 4 * GIB)), new StorageAggregator.CacheUsage(gl, pending(gl))));
        assertEquals(4 * GIB, u.cacheBytes());
        assertEquals(1, u.unmeasuredCaches());
        assertTrue(u.estimate(), "an unmeasured cache makes the split an estimate");
        assertEquals(596 * GIB, u.otherBytes());
    }

    @Test
    void cacheBytesBeyondTheUsedSpaceAreFlaggedNeverNegative() {
        var big = cache(GraphicsCache.Vendor.NVIDIA, "DXCache", "C:\\x\\DXCache");
        var u = StorageAggregator.volume(C, Map.of("local:a", g("local:a")), Map.of("local:a", game("local:a", "C:\\Games\\A", 500 * GIB)),
                List.of(new StorageAggregator.CacheUsage(big, sized(big, 300 * GIB))));
        assertTrue(u.overflow(), "games + caches exceed what Windows reports as used");
        assertTrue(u.estimate());
        assertEquals(0, u.otherBytes());
        assertTrue(u.otherFraction() >= 0 && u.freeFraction() >= 0);
        double sum = u.segments().stream().mapToDouble(StorageAggregator.Segment::fraction).sum()
                + u.cacheSegments().stream().mapToDouble(StorageAggregator.Segment::fraction).sum()
                + u.otherFraction() + u.freeFraction();
        assertTrue(sum <= 1.0000001);
    }

    @Test
    void cachesOnAnotherVolumeAreIgnoredHere() {
        var d = cache(GraphicsCache.Vendor.STEAM, "730", "D:\\SteamLibrary\\steamapps\\shadercache\\730");
        var onD = new StorageMeasurement(d.id(), d.directory().toString(), "D:\\", 9 * GIB, 9 * GIB, true, 3,
                StorageMeasurement.Source.DISK_WALK, NOW, StorageMeasurement.Accuracy.EXACT, StorageMeasurement.Status.MEASURED, "");
        var u = StorageAggregator.volume(C, Map.of(), Map.of(), List.of(new StorageAggregator.CacheUsage(d, onD)));
        assertEquals(0, u.cacheBytes());
        assertEquals(600 * GIB, u.otherBytes());
    }

    @Test
    void withoutCachesTheResultMatchesThePreviousBehaviour() {
        var u = StorageAggregator.volume(C, Map.of("local:a", g("local:a")), Map.of("local:a", game("local:a", "C:\\Games\\A", 100 * GIB)));
        assertEquals(0, u.cacheBytes());
        assertTrue(u.cacheSegments().isEmpty());
        assertEquals(500 * GIB, u.otherBytes());
    }
}
