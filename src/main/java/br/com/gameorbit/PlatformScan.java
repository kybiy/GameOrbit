package br.com.gameorbit;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Standard result of one {@link PlatformDetector}.
 *
 * @param healthy          false when the platform could not be read completely; the library then
 *                         keeps its games as they were instead of marking them uninstalled
 * @param unavailableRoots install roots on drives that are disconnected right now
 * @param uncertainGameIds games whose install state could not be confirmed this time
 */
record PlatformScan(String platform, List<Game> games, List<String> warnings, boolean healthy,
                    Set<Path> unavailableRoots, Set<String> uncertainGameIds) {

    PlatformScan {
        games = List.copyOf(games);
        warnings = List.copyOf(warnings);
        unavailableRoots = Set.copyOf(unavailableRoots);
        uncertainGameIds = Set.copyOf(uncertainGameIds);
    }

    /** Mutable helper used while a detector runs; {@link #build} freezes it. */
    static final class Collector {
        final List<Game> games = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();
        final Set<Path> unavailableRoots = new LinkedHashSet<>();
        final Set<String> uncertainIds = new LinkedHashSet<>();
        final AtomicBoolean healthy = new AtomicBoolean(true);
        final Consumer<String> warn = warnings::add;

        PlatformScan build(String platform) {
            return new PlatformScan(platform, games, warnings, healthy.get(), unavailableRoots, uncertainIds);
        }
    }
}
