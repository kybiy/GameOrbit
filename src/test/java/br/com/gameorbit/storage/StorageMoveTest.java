package br.com.gameorbit.storage;

import br.com.gameorbit.Game;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static br.com.gameorbit.storage.StorageTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Storage after a game moved, left or shares its folder: temporary folders and a fake volume only. */
class StorageMoveTest {
    @TempDir Path dir;
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-08T12:00:00Z"), ZoneOffset.UTC);

    private StorageService service(Path cacheFile) {
        VolumeService vs = new VolumeService(probeFor(dir, 1000 * GIB, 400 * GIB));
        return new StorageService(vs, new InstallPathResolver(vs, List.of()), new ManifestSizes(dir.resolve("epic")),
                DirectorySizer::nio, new MeasurementCache(cacheFile, Duration.ofDays(7)), clock, 2, 1);
    }

    @Test
    void aCachedSizeFromTheOldFolderIsNotReusedAfterAMove() throws Exception {
        Path cacheFile = dir.resolve("data/storage-cache/measurements-v1.tsv");
        Path oldDir = dir.resolve("D_Drive/Riot Games/League of Legends");
        file(oldDir.resolve("old.bin"), 300);
        try (StorageService s = service(cacheFile)) {
            s.refresh(List.of(game("riot:league_of_legends", "Riot Games", oldDir)), false);
            assertTrue(await(s));
            assertEquals(300, s.measurements().get("riot:league_of_legends").logicalBytes());
        }
        assertTrue(Files.isRegularFile(cacheFile));

        // Reinstalled elsewhere; the old folder is gone. Same id, new folder.
        Files.delete(oldDir.resolve("old.bin"));
        Files.delete(oldDir);
        Path newDir = dir.resolve("C_Drive/Riot Games/League of Legends");
        file(newDir.resolve("new.bin"), 500);
        try (StorageService s = service(cacheFile)) {
            s.refresh(List.of(game("riot:league_of_legends", "Riot Games", newDir)), false);
            assertTrue(await(s));
            StorageMeasurement m = s.measurements().get("riot:league_of_legends");
            assertEquals(newDir.toRealPath().toString(), m.installDir(), "measured where the game is now");
            assertEquals(500, m.logicalBytes(), "the stale size of the old folder is not served");
            assertEquals(StorageMeasurement.Status.MEASURED, m.status());
        }
    }

    @Test
    void gamesThatLeaveTheInstalledListLeaveStorageAndUnmeasurableOnesStay() throws Exception {
        Path kept = dir.resolve("Games/Kept");
        file(kept.resolve("a.bin"), 100);
        Game keptGame = game("local:kept", "Local", kept);
        Game noPath = game("xbox:nopath", "Xbox", null);
        Game removed = game("steam:9", "Steam", dir.resolve("Steam/steamapps/common/Gone"));
        try (StorageService s = service(dir.resolve("c.tsv"))) {
            s.refresh(List.of(keptGame, noPath, removed), false);
            assertTrue(await(s));
            assertEquals(StorageMeasurement.Status.NOT_FOUND, s.measurements().get("steam:9").status());
            // The library now reports it as not installed (availabilityView): Storage drops it.
            s.refresh(List.of(keptGame, noPath, removed.withInstalled(false)), false);
            assertTrue(await(s));
            assertFalse(s.measurements().containsKey("steam:9"));
            assertEquals(StorageMeasurement.Status.NO_PATH, s.measurements().get("xbox:nopath").status(),
                    "an installation without a measurable size is still listed");
            assertEquals(100, s.measurements().get("local:kept").logicalBytes());
        }
    }

    @Test
    void leagueAndTftSharingOneFolderAreCountedOnce() throws Exception {
        Path lol = dir.resolve("C_Drive/Riot Games/League of Legends");
        file(lol.resolve("Game/data.bin"), 4096);
        Game league = game("riot:league_of_legends", "Riot Games", lol);
        Game tft = game("riot:teamfighttactics", "Riot Games", lol);
        try (StorageService s = service(dir.resolve("c.tsv"))) {
            s.refresh(List.of(league, tft), false);
            assertTrue(await(s));
            Map<String, StorageMeasurement> ms = s.measurements();
            assertEquals(2, ms.size(), "both games keep their own row");
            StorageVolume volume = s.volumes().getFirst();
            var usage = StorageAggregator.volume(volume, Map.of(league.id(), league, tft.id(), tft), ms);
            assertEquals(ms.get(league.id()).diskBytes(), usage.gameBytes(), "one folder on disk, counted once");
            assertEquals(Optional.of(league.id()), StorageAggregator.coveredBy(tft.id(), ms), "TFT's row says it shares League's folder");
            assertEquals(Optional.empty(), StorageAggregator.coveredBy(league.id(), ms));
        }
    }
}
