package br.com.gameshelf.service.diagnostics;

import br.com.gameshelf.service.i18n.LocalizationService;
import br.com.gameshelf.service.update.AppVersion;
import br.com.gameshelf.ui.Artwork;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Complete sanitized diagnostic snapshot exportable to TXT and JSON. */
public record DiagnosticReport(
        Instant generatedAt,
        GeneralInfo general,
        List<PlatformDiagnostics.PlatformReport> platforms,
        ProcessDiagnostics.Snapshot processes,
        StorageInfo storage,
        PerformanceInfo performance,
        List<AppLogger.LogEntry> recentLogs,
        List<LaunchInfo> launches,
        List<Artwork.LookupRecord> artworkLookups
) {
    public record LaunchInfo(
            Instant timestamp,
            String platform,
            String gameId,
            String gameName,
            String launchKind,
            String method,
            String executableFound,
            boolean success,
            int windowsErrorCode,
            String errorMessage,
            List<String> monitoredProcesses
    ) {}
    public record GeneralInfo(
            String appVersion,
            String javaVersion,
            String javafxVersion,
            String osName,
            String osVersion,
            String osArch,
            long uptimeMillis,
            int totalGames,
            int autoDetectedGames,
            int manualGames,
            int runningGames,
            String databaseStatus,
            String monitorStatus,
            String lastLibraryScanStatus
    ) {}

    public record StorageInfo(
            String databasePath,
            long databaseSizeBytes,
            String schemaVersion,
            int gamesCount,
            int sessionsCount,
            long imageCacheBytes,
            int imageCacheLimitMb,
            long diskFreeBytes,
            String integrityCheckResult
    ) {}

    public record PerformanceInfo(
            long jvmHeapUsedBytes,
            long jvmHeapMaxBytes,
            long jvmHeapCommittedBytes,
            long processRamBytes,
            long privateBytes,
            double processCpuLoad,
            int threadCount,
            long lastDetectionMs,
            long uptimeMillis
    ) {}

    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_INSTANT.withZone(ZoneOffset.UTC);

    public String toSanitizedText(LocalizationService i18n, Collection<String> extraSecrets) {
        StringBuilder sb = new StringBuilder();
        sb.append("=== GameOrbit Diagnostic Report ===").append('\n');
        sb.append("Generated (UTC): ").append(ISO.format(generatedAt)).append('\n');
        sb.append("Version        : ").append(AppVersion.CURRENT).append('\n');
        sb.append("Java           : ").append(general.javaVersion()).append('\n');
        sb.append("JavaFX         : ").append(general.javafxVersion()).append('\n');
        sb.append("OS             : ").append(general.osName()).append(' ').append(general.osVersion())
                .append(" (").append(general.osArch()).append(")\n");
        sb.append("Uptime         : ").append(i18n.formatDurationClock(general.uptimeMillis() / 1000L)).append('\n');
        sb.append("Games          : total=").append(general.totalGames())
                .append(", auto=").append(general.autoDetectedGames())
                .append(", manual=").append(general.manualGames())
                .append(", running=").append(general.runningGames()).append('\n');
        sb.append("Database       : ").append(general.databaseStatus()).append('\n');
        sb.append("Monitor        : ").append(general.monitorStatus()).append('\n');
        sb.append("Last scan      : ").append(DiagnosticSanitizer.sanitize(general.lastLibraryScanStatus(), extraSecrets)).append("\n\n");

        sb.append("=== Storage & Integrity ===").append('\n');
        sb.append("Database path  : ").append(DiagnosticSanitizer.sanitize(storage.databasePath(), extraSecrets)).append('\n');
        sb.append("Database size  : ").append(storage.databaseSizeBytes()).append(" bytes\n");
        sb.append("Schema version : ").append(storage.schemaVersion()).append('\n');
        sb.append("Sessions count : ").append(storage.sessionsCount()).append('\n');
        sb.append("Cache size/lim : ").append(storage.imageCacheBytes()).append(" bytes / ")
                .append(storage.imageCacheLimitMb()).append(" MB\n");
        sb.append("Disk free      : ").append(storage.diskFreeBytes()).append(" bytes\n");
        sb.append("Integrity      : ").append(DiagnosticSanitizer.sanitize(storage.integrityCheckResult(), extraSecrets)).append("\n\n");

        sb.append("=== Performance ===").append('\n');
        sb.append("JVM Heap       : ").append(performance.jvmHeapUsedBytes()).append(" / ")
                .append(performance.jvmHeapMaxBytes()).append(" bytes\n");
        sb.append("Heap committed : ").append(performance.jvmHeapCommittedBytes()).append(" bytes\n");
        sb.append("Private bytes  : ").append(performance.privateBytes() < 0 ? "Unavailable" : performance.privateBytes()).append('\n');
        sb.append("Working Set    : ").append(performance.processRamBytes() >= 0 ? performance.processRamBytes() + " bytes" : "Unavailable").append('\n');
        sb.append("Process CPU    : ").append(performance.processCpuLoad() >= 0 ? String.format(Locale.ROOT, "%.2f%%", performance.processCpuLoad() * 100.0) : "Unavailable").append('\n');
        sb.append("Threads        : ").append(performance.threadCount()).append('\n');
        sb.append("Detection time : ").append(performance.lastDetectionMs()).append(" ms\n\n");

        sb.append("=== Platforms ===").append('\n');
        for (PlatformDiagnostics.PlatformReport p : platforms) {
            sb.append("- ").append(p.canonicalName())
                    .append(" | health=").append(p.health())
                    .append(" | detector=").append(p.detectorKind())
                    .append(" | launcherFound=").append(p.launcherFound())
                    .append(" | games=").append(p.gamesCount())
                    .append(" | durationMs=").append(p.durationMs()).append('\n');
            for (String dir : p.searchedDirs()) {
                sb.append("    searched: ").append(DiagnosticSanitizer.sanitize(dir, extraSecrets)).append('\n');
            }
            if (p.riotDetails() != null) {
                var r = p.riotDetails();
                if (!r.clientPath().isBlank()) {
                    sb.append("    riotClient: ").append(DiagnosticSanitizer.sanitize(r.clientPath(), extraSecrets)).append('\n');
                }
                for (String pid : r.productIds()) {
                    sb.append("    riotProduct: ").append(pid).append('\n');
                }
            }
            if (p.loadingBayDetails() != null) {
                var lb = p.loadingBayDetails();
                if (!lb.launcherPath().isBlank()) {
                    sb.append("    loadingBayLauncher: ").append(DiagnosticSanitizer.sanitize(lb.launcherPath(), extraSecrets)).append('\n');
                }
                for (String gid : lb.gameIds()) {
                    sb.append("    loadingBayId: ").append(gid).append('\n');
                }
            }
            if (p.xboxDetails() != null) {
                var xb = p.xboxDetails();
                for (String pkg : xb.packagesFound()) {
                    sb.append("    xboxPackage: ").append(DiagnosticSanitizer.sanitize(pkg, extraSecrets)).append('\n');
                }
                for (String appId : xb.appIds()) {
                    sb.append("    xboxAppId: ").append(DiagnosticSanitizer.sanitize(appId, extraSecrets)).append('\n');
                }
            }
            for (String w : p.warnings()) {
                sb.append("    warning : ").append(DiagnosticSanitizer.sanitize(w, extraSecrets)).append('\n');
            }
            for (String err : p.errors()) {
                sb.append("    error   : ").append(DiagnosticSanitizer.sanitize(err, extraSecrets)).append('\n');
            }
        }
        sb.append('\n');

        sb.append("=== Process Monitoring ===").append('\n');
        sb.append("Active         : ").append(processes.monitorActive()).append(" (interval=").append(processes.intervalSeconds()).append("s)\n");
        sb.append("Last poll (UTC): ").append(processes.lastPollAt() == null ? "never" : ISO.format(processes.lastPollAt())).append('\n');
        sb.append("Last save (UTC): ").append(processes.lastSaveAt() == null ? "pending" : ISO.format(processes.lastSaveAt()))
                .append(" (status=").append(processes.lastSaveOk() == null ? "pending" : (processes.lastSaveOk() ? "ok" : "error: " + DiagnosticSanitizer.sanitize(processes.lastSaveError(), extraSecrets))).append(")\n");
        sb.append("Mean scan (ms) : ").append(processes.meanScanMillis()).append(", offline=").append(processes.offline()).append('\n');
        sb.append("Scanned procs  : ").append(processes.processesScanned())
                .append(", recoveredWin32=").append(processes.recoveredRestricted())
                .append(", accessErrors=").append(processes.accessErrors()).append('\n');
        sb.append("Active games   : ").append(processes.monitoredGames().stream().filter(ProcessDiagnostics.MonitoredGameInfo::activeSession).count()).append('\n');
        sb.append("Conflicts      : ").append(processes.conflicts().size()).append('\n');
        for (String c : processes.conflicts()) {
            sb.append("    conflict: ").append(DiagnosticSanitizer.sanitize(c, extraSecrets)).append('\n');
        }
        if (processes.inspections() != null && !processes.inspections().isEmpty()) {
            sb.append("Inspected procs: ").append(processes.inspections().size()).append('\n');
            for (var ins : processes.inspections()) {
                sb.append("    proc: ").append(DiagnosticSanitizer.sanitize(ins.processName(), extraSecrets))
                        .append(" (PID ").append(ins.pid()).append(")")
                        .append(" | status=").append(ins.status())
                        .append(" | source=").append(ins.resolutionSource());
                if (ins.associatedGameId() != null && !ins.associatedGameId().isBlank()) {
                    sb.append(" | gameId=").append(ins.associatedGameId());
                }
                if (ins.executablePath() != null && !ins.executablePath().isBlank()) {
                    sb.append(" | path=").append(DiagnosticSanitizer.sanitize(ins.executablePath(), extraSecrets));
                }
                if (ins.reason() != null && !ins.reason().isBlank()) {
                    sb.append(" | reason=").append(DiagnosticSanitizer.sanitize(ins.reason(), extraSecrets));
                }
                sb.append('\n');
            }
        }
        sb.append('\n');

        sb.append("=== Game Launches ===").append('\n');
        if (launches == null || launches.isEmpty()) {
            sb.append("None recorded in current session.\n");
        } else {
            for (LaunchInfo l : launches) {
                sb.append("- ").append(ISO.format(l.timestamp()))
                        .append(" | platform=").append(l.platform())
                        .append(" | id=").append(l.gameId())
                        .append(" | kind=").append(l.launchKind())
                        .append(" | method=").append(l.method())
                        .append(" | result=").append(l.success() ? "ok" : "error");
                if (l.windowsErrorCode() != 0) {
                    sb.append(" | winError=").append(l.windowsErrorCode());
                }
                sb.append('\n');
                if (l.executableFound() != null && !l.executableFound().isBlank()) {
                    sb.append("    executable: ").append(DiagnosticSanitizer.sanitize(l.executableFound(), extraSecrets)).append('\n');
                }
                if (l.errorMessage() != null && !l.errorMessage().isBlank()) {
                    sb.append("    error     : ").append(DiagnosticSanitizer.sanitize(l.errorMessage(), extraSecrets)).append('\n');
                }
                if (l.monitoredProcesses() != null && !l.monitoredProcesses().isEmpty()) {
                    for (String mp : l.monitoredProcesses()) {
                        sb.append("    process   : ").append(DiagnosticSanitizer.sanitize(mp, extraSecrets)).append('\n');
                    }
                }
            }
        }
        sb.append('\n');

        sb.append("=== Artwork Resolution ===").append('\n');
        List<Artwork.LookupRecord> safeArt = artworkLookups == null ? List.of() : artworkLookups;
        if (safeArt.isEmpty()) {
            sb.append("No artwork lookups recorded yet.\n\n");
        } else {
            for (Artwork.LookupRecord a : safeArt) {
                sb.append("- ").append(a.gameName())
                        .append(" [").append(a.kind()).append("]")
                        .append(" | id=").append(a.identifier())
                        .append(" | source=").append(DiagnosticSanitizer.sanitize(a.source(), extraSecrets))
                        .append(" | result=").append(a.result())
                        .append(" | cache=").append(a.cacheUsed())
                        .append(" | http=").append(a.httpStatus())
                        .append(" | reason=").append(DiagnosticSanitizer.sanitize(a.reason(), extraSecrets))
                        .append('\n');
            }
            sb.append('\n');
        }

        sb.append("=== Recent Logs ===").append('\n');
        for (AppLogger.LogEntry e : recentLogs) {
            sb.append(ISO.format(e.time())).append(" [").append(e.level()).append("] [").append(e.service()).append("] ")
                    .append(DiagnosticSanitizer.sanitize(e.message(), extraSecrets));
            if (!e.details().isBlank()) {
                sb.append(" | ").append(DiagnosticSanitizer.sanitize(e.details(), extraSecrets));
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    public String toSanitizedJson(Collection<String> extraSecrets) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"generatedAt\": ").append(q(ISO.format(generatedAt))).append(",\n");
        sb.append("  \"general\": {\n");
        sb.append("    \"appVersion\": ").append(q(general.appVersion())).append(",\n");
        sb.append("    \"javaVersion\": ").append(q(general.javaVersion())).append(",\n");
        sb.append("    \"javafxVersion\": ").append(q(general.javafxVersion())).append(",\n");
        sb.append("    \"osName\": ").append(q(general.osName())).append(",\n");
        sb.append("    \"osVersion\": ").append(q(general.osVersion())).append(",\n");
        sb.append("    \"osArch\": ").append(q(general.osArch())).append(",\n");
        sb.append("    \"uptimeMillis\": ").append(general.uptimeMillis()).append(",\n");
        sb.append("    \"totalGames\": ").append(general.totalGames()).append(",\n");
        sb.append("    \"autoDetectedGames\": ").append(general.autoDetectedGames()).append(",\n");
        sb.append("    \"manualGames\": ").append(general.manualGames()).append(",\n");
        sb.append("    \"runningGames\": ").append(general.runningGames()).append(",\n");
        sb.append("    \"databaseStatus\": ").append(q(general.databaseStatus())).append(",\n");
        sb.append("    \"monitorStatus\": ").append(q(general.monitorStatus())).append(",\n");
        sb.append("    \"lastLibraryScanStatus\": ").append(q(DiagnosticSanitizer.sanitize(general.lastLibraryScanStatus(), extraSecrets))).append("\n");
        sb.append("  },\n");

        sb.append("  \"storage\": {\n");
        sb.append("    \"databasePath\": ").append(q(DiagnosticSanitizer.sanitize(storage.databasePath(), extraSecrets))).append(",\n");
        sb.append("    \"databaseSizeBytes\": ").append(storage.databaseSizeBytes()).append(",\n");
        sb.append("    \"schemaVersion\": ").append(q(storage.schemaVersion())).append(",\n");
        sb.append("    \"gamesCount\": ").append(storage.gamesCount()).append(",\n");
        sb.append("    \"sessionsCount\": ").append(storage.sessionsCount()).append(",\n");
        sb.append("    \"imageCacheBytes\": ").append(storage.imageCacheBytes()).append(",\n");
        sb.append("    \"imageCacheLimitMb\": ").append(storage.imageCacheLimitMb()).append(",\n");
        sb.append("    \"diskFreeBytes\": ").append(storage.diskFreeBytes()).append(",\n");
        sb.append("    \"integrityCheckResult\": ").append(q(DiagnosticSanitizer.sanitize(storage.integrityCheckResult(), extraSecrets))).append("\n");
        sb.append("  },\n");

        sb.append("  \"performance\": {\n");
        sb.append("    \"jvmHeapUsedBytes\": ").append(performance.jvmHeapUsedBytes()).append(",\n");
        sb.append("    \"jvmHeapMaxBytes\": ").append(performance.jvmHeapMaxBytes()).append(",\n");
        sb.append("    \"jvmHeapCommittedBytes\": ").append(performance.jvmHeapCommittedBytes()).append(",\n");
        sb.append("    \"privateBytes\": ").append(performance.privateBytes()).append(",\n");
        sb.append("    \"processRamBytes\": ").append(performance.processRamBytes()).append(",\n");
        sb.append("    \"processCpuLoad\": ").append(String.format(Locale.ROOT, "%.4f", performance.processCpuLoad())).append(",\n");
        sb.append("    \"threadCount\": ").append(performance.threadCount()).append(",\n");
        sb.append("    \"lastDetectionMs\": ").append(performance.lastDetectionMs()).append("\n");
        sb.append("  },\n");

        sb.append("  \"platforms\": [\n");
        for (int i = 0; i < platforms.size(); i++) {
            var p = platforms.get(i);
            sb.append("    {\n");
            sb.append("      \"name\": ").append(q(p.canonicalName())).append(",\n");
            sb.append("      \"health\": ").append(q(p.health().name())).append(",\n");
            sb.append("      \"detectorKind\": ").append(q(p.detectorKind().name())).append(",\n");
            sb.append("      \"launcherFound\": ").append(p.launcherFound()).append(",\n");
            sb.append("      \"gamesDetected\": ").append(p.gamesDetected()).append(",\n");
            sb.append("      \"gamesCount\": ").append(p.gamesCount()).append(",\n");
            sb.append("      \"durationMs\": ").append(p.durationMs()).append(",\n");
            sb.append("      \"searchedDirs\": ").append(jsonArray(p.searchedDirs(), extraSecrets)).append(",\n");
            sb.append("      \"warnings\": ").append(jsonArray(p.warnings(), extraSecrets)).append(",\n");
            sb.append("      \"errors\": ").append(jsonArray(p.errors(), extraSecrets)).append("\n");
            sb.append("    }").append(i + 1 < platforms.size() ? "," : "").append('\n');
        }
        sb.append("  ],\n");

        sb.append("  \"processes\": {\n");
        sb.append("    \"monitorActive\": ").append(processes.monitorActive()).append(",\n");
        sb.append("    \"intervalSeconds\": ").append(processes.intervalSeconds()).append(",\n");
        sb.append("    \"lastPollAt\": ").append(q(processes.lastPollAt() == null ? "" : ISO.format(processes.lastPollAt()))).append(",\n");
        sb.append("    \"lastSaveAt\": ").append(q(processes.lastSaveAt() == null ? "" : ISO.format(processes.lastSaveAt()))).append(",\n");
        sb.append("    \"lastSaveStatus\": ").append(q(processes.lastSaveOk() == null ? "pending" : (processes.lastSaveOk() ? "ok" : "error"))).append(",\n");
        sb.append("    \"processesScanned\": ").append(processes.processesScanned()).append(",\n");
        sb.append("    \"recoveredRestricted\": ").append(processes.recoveredRestricted()).append(",\n");
        sb.append("    \"accessErrors\": ").append(processes.accessErrors()).append(",\n");
        sb.append("    \"activeSessionsCount\": ").append(processes.monitoredGames().stream().filter(ProcessDiagnostics.MonitoredGameInfo::activeSession).count()).append(",\n");
        sb.append("    \"conflicts\": ").append(jsonArray(processes.conflicts(), extraSecrets)).append("\n");
        sb.append("  },\n");

        sb.append("  \"launches\": [\n");
        List<LaunchInfo> safeLaunches = launches == null ? List.of() : launches;
        for (int i = 0; i < safeLaunches.size(); i++) {
            var l = safeLaunches.get(i);
            sb.append("    {\n");
            sb.append("      \"timestamp\": ").append(q(ISO.format(l.timestamp()))).append(",\n");
            sb.append("      \"platform\": ").append(q(l.platform())).append(",\n");
            sb.append("      \"gameId\": ").append(q(l.gameId())).append(",\n");
            sb.append("      \"launchKind\": ").append(q(l.launchKind())).append(",\n");
            sb.append("      \"method\": ").append(q(l.method())).append(",\n");
            sb.append("      \"executableFound\": ").append(q(DiagnosticSanitizer.sanitize(l.executableFound(), extraSecrets))).append(",\n");
            sb.append("      \"success\": ").append(l.success()).append(",\n");
            sb.append("      \"windowsErrorCode\": ").append(l.windowsErrorCode()).append(",\n");
            sb.append("      \"errorMessage\": ").append(q(DiagnosticSanitizer.sanitize(l.errorMessage(), extraSecrets))).append(",\n");
            sb.append("      \"monitoredProcesses\": ").append(jsonArray(l.monitoredProcesses() == null ? List.of() : l.monitoredProcesses(), extraSecrets)).append("\n");
            sb.append("    }").append(i + 1 < safeLaunches.size() ? "," : "").append('\n');
        }
        sb.append("  ],\n");

        sb.append("  \"artworkLookups\": [\n");
        List<Artwork.LookupRecord> safeArtJson = artworkLookups == null ? List.of() : artworkLookups;
        for (int i = 0; i < safeArtJson.size(); i++) {
            var a = safeArtJson.get(i);
            sb.append("    {")
                    .append("\"gameId\": ").append(q(a.gameId()))
                    .append(", \"gameName\": ").append(q(a.gameName()))
                    .append(", \"kind\": ").append(q(a.kind().name()))
                    .append(", \"identifier\": ").append(q(DiagnosticSanitizer.sanitize(a.identifier(), extraSecrets)))
                    .append(", \"source\": ").append(q(DiagnosticSanitizer.sanitize(a.source(), extraSecrets)))
                    .append(", \"result\": ").append(q(a.result()))
                    .append(", \"cacheUsed\": ").append(a.cacheUsed())
                    .append(", \"httpStatus\": ").append(a.httpStatus())
                    .append(", \"reason\": ").append(q(DiagnosticSanitizer.sanitize(a.reason(), extraSecrets)))
                    .append("}").append(i + 1 < safeArtJson.size() ? "," : "").append('\n');
        }
        sb.append("  ],\n");

        sb.append("  \"recentLogs\": [\n");
        for (int i = 0; i < recentLogs.size(); i++) {
            var e = recentLogs.get(i);
            sb.append("    {\"time\": ").append(q(ISO.format(e.time())))
                    .append(", \"level\": ").append(q(e.level().name()))
                    .append(", \"service\": ").append(q(e.service()))
                    .append(", \"message\": ").append(q(DiagnosticSanitizer.sanitize(e.message(), extraSecrets)))
                    .append("}").append(i + 1 < recentLogs.size() ? "," : "").append('\n');
        }
        sb.append("  ]\n");
        sb.append("}\n");
        return sb.toString();
    }

    private static String jsonArray(List<String> items, Collection<String> extraSecrets) {
        StringJoiner j = new StringJoiner(", ", "[", "]");
        for (String item : items) j.add(q(DiagnosticSanitizer.sanitize(item, extraSecrets)));
        return j.toString();
    }

    private static String q(String s) {
        if (s == null) return "\"\"";
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
                }
            }
        }
        return b.append('"').toString();
    }
}
