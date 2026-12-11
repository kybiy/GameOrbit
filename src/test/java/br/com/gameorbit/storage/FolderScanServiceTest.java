package br.com.gameorbit.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static br.com.gameorbit.storage.StorageTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** On-demand folder measurements: cached, cancellable, separate from games and caches. */
class FolderScanServiceTest {
    @TempDir Path dir;
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC);

    private StorageService service(AtomicInteger uses, Path cacheFile) {
        VolumeService vs = new VolumeService(probeFor(dir, 1000 * GIB, 400 * GIB));
        return new StorageService(vs, new InstallPathResolver(vs, List.of()), new ManifestSizes(dir.resolve("epic")),
                () -> {
                    uses.incrementAndGet();
                    return DirectorySizer.nio();
                }, new MeasurementCache(cacheFile, Duration.ofDays(7)), clock, 2, 1);
    }

    @Test
    void foldersAreMeasuredOnceCachedAndKeptApartFromGamesAndCaches() throws Exception {
        Path a = dir.resolve("Users/me/Downloads");
        Path b = dir.resolve("Users/me/Documents");
        file(a.resolve("x.bin"), 700);
        file(b.resolve("sub/y.bin"), 300);
        AtomicInteger uses = new AtomicInteger();
        Path cacheFile = dir.resolve("data/m.tsv");
        try (StorageService s = service(uses, cacheFile)) {
            s.measureFolders(List.of(a, b), false);
            assertTrue(await(s));
            var ms = s.folderMeasurements();
            assertEquals(700, ms.get(StorageService.folderId(a)).logicalBytes());
            assertEquals(300, ms.get(StorageService.folderId(b)).logicalBytes());
            assertEquals(2, uses.get());
            assertTrue(s.measurements().isEmpty());
            assertTrue(s.cacheMeasurements().isEmpty());
            assertTrue(s.busyGames().isEmpty(), "folder jobs are not games");
            s.measureFolders(List.of(a, b), false);
            assertTrue(await(s));
            assertEquals(2, uses.get(), "served from the cache");
            s.measureFolders(List.of(a), true);
            assertTrue(await(s));
            assertEquals(3, uses.get(), "forced walk");
        }
    }

    @Test
    void cancellingKeepsKnownSizesAndMarksTheRestCancelled() throws Exception {
        Path a = dir.resolve("A");
        Path b = dir.resolve("B");
        file(a.resolve("x.bin"), 10);
        file(b.resolve("y.bin"), 10);
        try (StorageService s = service(new AtomicInteger(), dir.resolve("m.tsv"))) {
            s.setPaused(true);
            s.measureFolders(List.of(a, b), false);
            assertEquals(2, s.folderJobs());
            s.cancelFolderScan();
            assertEquals(0, s.folderJobs());
            assertTrue(s.folderMeasurements().values().stream().allMatch(m -> m.status() == StorageMeasurement.Status.CANCELLED));
            assertTrue(s.folderMeasurements().values().stream().noneMatch(StorageMeasurement::hasSize));
        }
    }

    @Test
    void aMissingFolderIsReportedAsNotFoundNeverAsZeroBytes() throws Exception {
        Path gone = dir.resolve("Gone");
        try (StorageService s = service(new AtomicInteger(), dir.resolve("m.tsv"))) {
            s.measureFolders(List.of(gone), false);
            assertTrue(await(s));
            var m = s.folderMeasurements().get(StorageService.folderId(gone));
            assertEquals(StorageMeasurement.Status.NOT_FOUND, m.status());
            assertFalse(m.hasSize());
        }
    }
}
