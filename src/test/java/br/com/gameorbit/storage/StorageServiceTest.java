package br.com.gameorbit.storage;

import br.com.gameorbit.Game;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static br.com.gameorbit.storage.StorageTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** The page's facade end to end, on temporary folders, fake manifests and a fake volume. */
class StorageServiceTest {
    @TempDir Path dir;
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC);

    private StorageService service(Path cacheFile, AtomicInteger sizerUses) {
        VolumeService vs = new VolumeService(probeFor(dir, 1000 * GIB, 400 * GIB));
        return new StorageService(vs, new InstallPathResolver(vs, List.of()), new ManifestSizes(dir.resolve("epic")),
                () -> {
                    sizerUses.incrementAndGet();
                    return DirectorySizer.nio();
                }, new MeasurementCache(cacheFile, Duration.ofDays(7)), clock, 2, 1);
    }

    @Test
    void manifestSizesWalksCacheAndRemeasure() throws Exception {
        Path steamapps = dir.resolve("Lib/steamapps");
        Path portal = steamapps.resolve("common/Portal 2");
        file(portal.resolve("game.bin"), 777);
        Files.writeString(steamapps.resolve("appmanifest_620.acf"),
                "\"AppState\" { \"appid\" \"620\" \"installdir\" \"Portal 2\" \"StateFlags\" \"4\" \"SizeOnDisk\" \"5000\" }",
                StandardCharsets.UTF_8);
        Path manual = dir.resolve("Games/Indie");
        file(manual.resolve("a.bin"), 300);
        file(manual.resolve("b/c.bin"), 200);
        Game steam = game("steam:620", "Steam", portal);
        Game indie = game("local:indie", "Local", manual);
        Game missing = game("local:gone", "Local", dir.resolve("Games/Gone"));
        Game noPath = game("xbox:nopath", "Xbox", null);
        Game removed = game("local:old", "Local", manual).withInstalled(false);
        List<Game> games = List.of(steam, indie, missing, noPath, removed);
        Path cacheFile = dir.resolve("data/storage-cache/measurements-v1.tsv");

        AtomicInteger walks = new AtomicInteger();
        AtomicInteger notified = new AtomicInteger();
        try (StorageService s = service(cacheFile, walks)) {
            s.addListener(notified::incrementAndGet);
            s.refresh(games, false);
            assertTrue(await(s));
            var ms = s.measurements();
            assertEquals(4, ms.size(), "uninstalled games are not counted");
            assertEquals(StorageMeasurement.Source.STEAM_MANIFEST, ms.get("steam:620").source());
            assertEquals(5000, ms.get("steam:620").logicalBytes(), "Steam's own size, no walk");
            assertEquals(StorageMeasurement.Source.DISK_WALK, ms.get("local:indie").source());
            assertEquals(500, ms.get("local:indie").logicalBytes());
            assertEquals(StorageMeasurement.Status.NOT_FOUND, ms.get("local:gone").status());
            assertEquals(-1, ms.get("local:gone").logicalBytes(), "unknown, never 0");
            assertEquals(StorageMeasurement.Status.NO_PATH, ms.get("xbox:nopath").status());
            assertEquals(1, walks.get(), "only the folder without a manifest size was walked");
            assertEquals(1, s.walkStats()[0]);
            assertTrue(notified.get() > 0);
            assertEquals(1, s.volumes().size());

            s.remeasure(steam);
            assertTrue(await(s));
            assertEquals(StorageMeasurement.Source.DISK_WALK, s.measurements().get("steam:620").source());
            assertEquals(777, s.measurements().get("steam:620").logicalBytes(), "measured on disk on request");
        }
        assertTrue(Files.isRegularFile(cacheFile), "cache written on idle/close");

        AtomicInteger walks2 = new AtomicInteger();
        try (StorageService s = service(cacheFile, walks2)) {
            s.refresh(games, false);
            assertTrue(await(s));
            assertEquals(0, walks2.get(), "a restart reuses cached walks");
            assertEquals(777, s.measurements().get("steam:620").logicalBytes(), "the requested walk stays while the manifest is unchanged");
            s.refresh(games, true);
            assertTrue(await(s));
            assertEquals(1, walks2.get(), "force walks again (manifest games keep their manifest size)");
            assertEquals(5000, s.measurements().get("steam:620").logicalBytes());
        }
    }

    @Test
    void pausedServiceMeasuresNothingUntilResumed() throws Exception {
        Path manual = dir.resolve("Games/Indie");
        file(manual.resolve("a.bin"), 300);
        AtomicInteger walks = new AtomicInteger();
        try (StorageService s = service(dir.resolve("c.tsv"), walks)) {
            s.setPaused(true);
            assertTrue(s.paused());
            s.refresh(List.of(game("local:indie", "Local", manual)), false);
            Thread.sleep(200);
            assertEquals(0, walks.get(), "no scan while minimized or in the tray");
            assertTrue(s.busy());
            assertEquals(StorageMeasurement.Status.PENDING, s.measurements().get("local:indie").status());
            assertEquals(java.util.Set.of("local:indie"), s.busyGames());
            s.setPaused(false);
            assertTrue(await(s));
            assertEquals(300, s.measurements().get("local:indie").logicalBytes());
            s.refresh(List.of(), false);
            assertTrue(s.measurements().isEmpty(), "games that left the library are dropped");
        }
    }

    @Test
    void walkOutcomesMapToStatuses() {
        var now = clock.instant();
        var partial = new DirectorySizer.Result(10, 20, true, 1, 2, 0, 1, 0, 0, DirectorySizer.Outcome.PARTIAL);
        var m = StorageService.toMeasurement("g", "C:\\X", "C:\\", partial, "", now);
        assertEquals(StorageMeasurement.Status.PARTIAL, m.status());
        assertEquals(StorageMeasurement.Accuracy.PARTIAL, m.accuracy());
        assertEquals(20, m.diskBytes(), "real allocation when the file system reported it");
        for (var o : List.of(DirectorySizer.Outcome.ACCESS_DENIED, DirectorySizer.Outcome.NOT_FOUND, DirectorySizer.Outcome.FAILED,
                DirectorySizer.Outcome.CANCELLED)) {
            var r = new DirectorySizer.Result(0, -1, false, 0, 0, 0, 0, 0, 0, o);
            assertFalse(StorageService.toMeasurement("g", "C:\\X", "C:\\", r, "", now).hasSize(), o.name());
        }
        for (var st : InstallPathResolver.Status.values()) assertNotNull(StorageService.map(st));
    }
}
