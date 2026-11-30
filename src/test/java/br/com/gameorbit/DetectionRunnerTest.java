package br.com.gameorbit;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Stage 5: the detector split keeps the Alpha 3 merge rules and isolates failing platforms. */
class DetectionRunnerTest {
    private static Game game(String id, String platform) {
        return new Game(id, id, platform, "C:/g/" + id, "", "", true, "", 0, false);
    }

    private record Fake(String platform, String label, PlatformScan result, RuntimeException failure)
            implements PlatformDetector {
        @Override public String warningLabel() { return label; }
        @Override public PlatformScan scan(Context context) {
            if (failure != null) throw failure;
            return result;
        }
    }

    @Test
    void failingPlatformBecomesAWarningAndOthersStillRun() {
        PlatformScan steam = new PlatformScan("Steam", List.of(game("steam:1", "Steam")), List.of(), true,
                Set.of(Path.of("E:/SteamLibrary")), Set.of("steam:2"));
        PlatformScan xbox = new PlatformScan("Xbox", List.of(game("xbox:a", "Xbox")), List.of("Store timed out"), false,
                Set.of(), Set.of());
        Detector.Result r = DetectionRunner.run(List.of(
                new Fake("Steam", "Steam", steam, null),
                new Fake("Epic Games", "Epic", null, new IllegalStateException("manifest folder locked")),
                new Fake("Xbox", "Xbox", xbox, null)), new PlatformDetector.Context(List.of()));

        assertEquals(List.of("steam:1", "xbox:a"), r.games().stream().map(Game::id).toList());
        assertEquals(List.of("Epic: manifest folder locked", "Store timed out"), r.warnings());
        assertEquals(Set.of("Steam"), r.healthyPlatforms(), "failed or warned platforms are not healthy");
        assertEquals(Set.of(Path.of("E:/SteamLibrary")), r.unavailableRoots());
        assertEquals(Set.of("steam:2"), r.uncertainGameIds());
    }

    @Test
    void firstOccurrenceOfAGameIdWinsInDetectorOrder() {
        PlatformScan a = new PlatformScan("Roblox", List.of(game("roblox:player", "Local")), List.of(), true, Set.of(), Set.of());
        PlatformScan b = new PlatformScan("Xbox", List.of(new Game("roblox:player", "Other", "Xbox", "", "", "", true, "", 0, false)),
                List.of(), true, Set.of(), Set.of());
        Detector.Result r = DetectionRunner.run(List.of(new Fake("Roblox", "Roblox", a, null), new Fake("Xbox", "Xbox", b, null)),
                new PlatformDetector.Context(null));
        assertEquals(1, r.games().size());
        assertEquals("Local", r.games().getFirst().platform());
    }

    @Test
    void defaultDetectorsKeepTheAlpha3OrderAndPlatformNames() {
        List<PlatformDetector> ds = DetectionRunner.defaultDetectors();
        assertEquals(List.of("Steam", "Epic Games", "Roblox", "Riot Games", "Loading Bay", "Xbox"),
                ds.stream().map(PlatformDetector::platform).toList());
        assertEquals(List.of("Steam", "Epic", "Roblox", "Riot", "Loading Bay", "Xbox"),
                ds.stream().map(PlatformDetector::warningLabel).toList());
        assertEquals(Detector.ALL_DETECTED_PLATFORMS, Set.copyOf(ds.stream().map(PlatformDetector::platform).toList()));
    }

    @Test
    void scanResultIsImmutable() {
        PlatformScan.Collector c = new PlatformScan.Collector();
        c.games.add(game("x", "Steam"));
        PlatformScan s = c.build("Steam");
        assertThrows(UnsupportedOperationException.class, () -> s.games().add(game("y", "Steam")));
        assertTrue(s.healthy());
    }
}
