package br.com.gameorbit.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static br.com.gameorbit.storage.StorageTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Cache scans on the shared scheduler: measured once, served from the cache, cancellable and read only. */
class GraphicsCacheServiceTest {
    @TempDir Path dir;
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC);

    private StorageService service(AtomicInteger sizerUses, Path cacheFile) {
        VolumeService vs = new VolumeService(probeFor(dir, 1000 * GIB, 400 * GIB));
        return new StorageService(vs, new InstallPathResolver(vs, List.of()), new ManifestSizes(dir.resolve("epic")),
                () -> {
                    sizerUses.incrementAndGet();
                    return DirectorySizer.nio();
                }, new MeasurementCache(cacheFile, Duration.ofDays(7)), clock, 2, 1);
    }

    @Test
    void cachesAreMeasuredOnceThenServedFromTheCacheUntilForced() throws Exception {
        Path dx = dir.resolve("NVIDIA/DXCache");
        file(dx.resolve("a.bin"), 400);
        file(dx.resolve("sub/b.bin"), 600);
        Path steam = dir.resolve("Lib/steamapps/shadercache/1245620");
        file(steam.resolve("c.bin"), 250);
        List<GraphicsCache> found = List.of(GraphicsCache.of(GraphicsCache.Vendor.NVIDIA, "DXCache", dx, ""),
                GraphicsCache.of(GraphicsCache.Vendor.STEAM, "1245620", steam, "1245620"));
        Path cacheFile = dir.resolve("data/storage-cache/measurements-v1.tsv");
        AtomicInteger uses = new AtomicInteger();
        try (StorageService s = service(uses, cacheFile)) {
            s.cacheSource(() -> found);
            s.refreshCaches(false);
            assertTrue(await(s));
            var ms = s.cacheMeasurements();
            assertEquals(2, ms.size());
            assertEquals(1000, ms.get(found.get(0).id()).logicalBytes());
            assertEquals(250, ms.get(found.get(1).id()).logicalBytes());
            assertNotNull(ms.get(found.get(0).id()).measuredAt(), "the age of the result is known");
            assertEquals(2, uses.get());
            assertTrue(s.measurements().isEmpty(), "caches never leak into the game measurements");

            s.refreshCaches(false);
            assertTrue(await(s));
            assertEquals(2, uses.get(), "second scan reads the cache, no new walk");

            file(dx.resolve("d.bin"), 100);
            s.refreshCaches(true);
            assertTrue(await(s));
            assertEquals(4, uses.get());
            assertEquals(1100, s.cacheMeasurements().get(found.get(0).id()).logicalBytes());
        }
        try (StorageService again = service(new AtomicInteger(), cacheFile)) {
            again.cacheSource(() -> found);
            again.refreshCaches(false);
            assertTrue(await(again));
            assertEquals(1100, again.cacheMeasurements().get(found.get(0).id()).logicalBytes(), "survives a restart");
        }
    }

    @Test
    void aCancelledScanKeepsKnownSizesAndMarksTheRestCancelled() throws Exception {
        Path a = dir.resolve("c/a");
        Path b = dir.resolve("c/b");
        file(a.resolve("x.bin"), 10);
        file(b.resolve("y.bin"), 10);
        List<GraphicsCache> found = List.of(GraphicsCache.of(GraphicsCache.Vendor.AMD, "DxCache", a, ""),
                GraphicsCache.of(GraphicsCache.Vendor.AMD, "VkCache", b, ""));
        try (StorageService s = service(new AtomicInteger(), dir.resolve("m.tsv"))) {
            s.cacheSource(() -> found);
            s.setPaused(true);              // nothing runs, so the scan is still queued
            s.refreshCaches(false);
            assertTrue(s.cacheScanBusy());
            s.cancelCacheScan();
            assertFalse(s.cacheScanBusy());
            assertTrue(s.cacheMeasurements().values().stream().allMatch(m -> m.status() == StorageMeasurement.Status.CANCELLED));
            assertTrue(s.cacheMeasurements().values().stream().noneMatch(StorageMeasurement::hasSize), "never shown as 0 bytes");
            s.setPaused(false);
            assertTrue(s.awaitIdle(5, TimeUnit.SECONDS));
            assertTrue(Files.exists(a.resolve("x.bin")) && Files.exists(b.resolve("y.bin")), "read only: nothing was touched");
        }
    }

    @Test
    void aCacheFolderThatDisappearsIsDroppedAndAFailingSourceIsHarmless() throws Exception {
        Path a = dir.resolve("gone/a");
        file(a.resolve("x.bin"), 10);
        var holder = new java.util.concurrent.atomic.AtomicReference<List<GraphicsCache>>(
                List.of(GraphicsCache.of(GraphicsCache.Vendor.INTEL, "ShaderCache", a, "")));
        try (StorageService s = service(new AtomicInteger(), dir.resolve("m.tsv"))) {
            s.cacheSource(holder::get);
            s.refreshCaches(false);
            assertTrue(await(s));
            assertEquals(1, s.cacheMeasurements().size());
            holder.set(List.of());
            s.refreshCaches(false);
            assertTrue(s.cacheMeasurements().isEmpty());
            s.cacheSource(() -> { throw new IllegalStateException("registry unavailable"); });
            assertDoesNotThrow(() -> s.refreshCaches(true));
            assertTrue(s.graphicsCaches().isEmpty());
        }
    }
}
