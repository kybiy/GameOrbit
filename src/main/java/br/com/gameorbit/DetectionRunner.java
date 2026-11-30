package br.com.gameorbit;

import java.nio.file.Path;
import java.util.*;

/**
 * Runs every {@link PlatformDetector} and merges their {@link PlatformScan}s into one
 * {@link Detector.Result}. This is the single place where a failing platform is handled: its
 * exception becomes a warning ("Steam: ...") and the platform is reported as not healthy, while the
 * other platforms are still scanned.
 */
final class DetectionRunner {
    private DetectionRunner() {}

    /** Detectors in the Alpha 3 scan order (the first occurrence of a game id wins). */
    static List<PlatformDetector> defaultDetectors() {
        return List.of(new SteamDetector(), new EpicDetector(), new RobloxDetector(),
                new RiotDetector(), new LoadingBayDetector(), new XboxStoreDetector());
    }

    static Detector.Result run(List<PlatformDetector> detectors, PlatformDetector.Context context) {
        List<Game> games = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Set<String> healthy = new LinkedHashSet<>();
        Set<Path> unavailable = new LinkedHashSet<>();
        Set<String> uncertain = new LinkedHashSet<>();
        for (PlatformDetector d : detectors) {
            PlatformScan scan;
            try {
                scan = d.scan(context);
            } catch (Exception e) {
                warnings.add(d.warningLabel() + ": " + e.getMessage());
                continue;
            }
            games.addAll(scan.games());
            warnings.addAll(scan.warnings());
            unavailable.addAll(scan.unavailableRoots());
            uncertain.addAll(scan.uncertainGameIds());
            if (scan.healthy()) healthy.add(scan.platform());
        }
        Map<String, Game> unique = new LinkedHashMap<>();
        games.forEach(g -> unique.putIfAbsent(g.id(), g));
        return new Detector.Result(List.copyOf(unique.values()), List.copyOf(warnings),
                Set.copyOf(healthy), Set.copyOf(unavailable), Set.copyOf(uncertain));
    }
}
