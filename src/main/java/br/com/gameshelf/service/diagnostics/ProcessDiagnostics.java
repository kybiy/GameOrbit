package br.com.gameshelf.service.diagnostics;

import br.com.gameshelf.Game;
import br.com.gameshelf.Library;
import br.com.gameshelf.Playtime;

import java.time.Instant;
import java.util.*;

/** Read-only snapshot of background playtime tracking and potential executable conflicts. */
public final class ProcessDiagnostics {
    public record MonitoredGameInfo(
            String id,
            String name,
            String platform,
            String targetExecutable,
            List<Long> pids,
            List<String> matchedExecutables,
            boolean activeSession,
            Instant sessionStart,
            long activeSessionSeconds
    ) {}

    public record Snapshot(
            boolean monitorActive,
            int intervalSeconds,
            double meanScanMillis,
            boolean offline,
            int processesScanned,
            int accessErrors,
            int recoveredRestricted,
            Instant lastPollAt,
            Instant lastSaveAt,
            Boolean lastSaveOk,
            String lastSaveError,
            List<MonitoredGameInfo> monitoredGames,
            List<Playtime.ProcessInspection> inspections,
            List<String> conflicts
    ) {}

    private ProcessDiagnostics() {}

    record Catalog(long version, List<MonitoredGameInfo> games, List<String> conflicts) {}

    static Catalog catalog(Library library) {
        long version = library.catalogVersion();
        List<Game> games = library.snapshot();
        List<MonitoredGameInfo> monitored = new ArrayList<>();
        Map<String, List<Game>> exeOwners = new HashMap<>();

        for (Game g : games) {
            if (!g.installed()) continue;
            String target = !g.monitorOverride().isBlank() ? g.monitorOverride()
                    : !g.executable().isBlank() ? g.executable()
                    : g.folder();
            String norm = target.replace('\\', '/').toLowerCase(Locale.ROOT);
            if (!norm.isBlank()) {
                exeOwners.computeIfAbsent(norm, k -> new ArrayList<>()).add(g);
            }
            monitored.add(new MonitoredGameInfo(g.id(), g.name(), g.platform(), target,
                    List.of(), List.of(), false, null, 0L));
        }

        Set<String> conflicts = new LinkedHashSet<>();
        exeOwners.forEach((path, owners) -> {
            if (owners.size() > 1) {
                // Exclude known intentional LoL/TFT shared League of Legends.exe where TFT yields to LoL
                boolean lolTftShared = owners.size() == 2
                        && path.endsWith("/league of legends.exe")
                        && owners.stream().anyMatch(o -> o.id().equals("riot:league_of_legends"))
                        && owners.stream().anyMatch(o -> o.id().equals("riot:teamfighttactics") && o.monitorOverride().isBlank());
                if (!lolTftShared) {
                    conflicts.add(String.join(", ", owners.stream().map(Game::name).toList()) + " -> " + path);
                }
            }
        });
        return new Catalog(version, List.copyOf(monitored), List.copyOf(conflicts));
    }

    public static Snapshot capture(Library library, Playtime tracker, boolean monitorActive) {
        return capture(library, tracker, monitorActive, catalog(library));
    }

    static Snapshot capture(Library library, Playtime tracker, boolean monitorActive, Catalog catalog) {
        synchronized (tracker) {
            return snapshot(library, tracker, monitorActive, catalog);
        }
    }

    private static Snapshot snapshot(Library library, Playtime tracker, boolean monitorActive, Catalog catalog) {
        Map<String, Long> sessions = tracker.sessions();
        List<MonitoredGameInfo> monitored = catalog.games();
        if (!sessions.isEmpty()) {
            var pids = tracker.matchedPids();
            var matches = tracker.matchedProcesses();
            monitored = monitored.stream().map(g -> {
                if (!sessions.containsKey(g.id())) return g;
                var names = matches.getOrDefault(g.id(), List.of()).stream()
                        .map(Playtime.MatchedProcess::executable).distinct().toList();
                return new MonitoredGameInfo(g.id(), g.name(), g.platform(), g.targetExecutable(),
                        pids.getOrDefault(g.id(), List.of()), names, true, tracker.sessionStart(g.id()), sessions.get(g.id()));
            }).toList();
        }
        Set<String> conflicts = new LinkedHashSet<>(catalog.conflicts());
        conflicts.addAll(tracker.runtimeConflicts());

        return new Snapshot(
                monitorActive,
                2,
                tracker.meanScanMillis(),
                Boolean.parseBoolean(library.setting("offline", "false")),
                tracker.lastProcessesScanned(),
                tracker.lastAccessErrors(),
                tracker.lastRecoveredRestricted(),
                tracker.lastPollAt(),
                library.lastSavedAt(),
                library.lastSaveOk(),
                library.lastSaveError(),
                List.copyOf(monitored),
                tracker.lastInspections(),
                List.copyOf(conflicts)
        );
    }
}
