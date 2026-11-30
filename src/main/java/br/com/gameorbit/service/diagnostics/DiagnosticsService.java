package br.com.gameorbit.service.diagnostics;

import br.com.gameorbit.DetectionIssues;
import br.com.gameorbit.Game;
import br.com.gameorbit.Launcher;
import br.com.gameorbit.Library;
import br.com.gameorbit.Playtime;
import br.com.gameorbit.service.update.AppVersion;
import br.com.gameorbit.ui.Artwork;
import com.sun.jna.Native;
import com.sun.jna.Structure;
import com.sun.jna.platform.win32.BaseTSD;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinNT;
import com.sun.jna.win32.StdCallLibrary;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;

/** Coordinates system, platform, process, storage, and performance diagnostics. */
public final class DiagnosticsService {
    private static final int MAX_LAUNCH_HISTORY = 20;

    private final Library library;
    private final Playtime tracker;
    private final Artwork artwork;
    private final AppLogger logger;
    private final List<String> canonicalPlatforms;

    private volatile List<PlatformDiagnostics.PlatformReport> cachedPlatforms = List.of();
    private volatile String lastIntegrityResult = "";
    private volatile long lastDetectionDurationMs;
    private volatile java.util.function.Supplier<List<Path>> customSearchDirsSupplier = List::of;
    private final Deque<Launcher.LaunchAttempt> recentLaunches = new ArrayDeque<>();
    /** Warnings/errors logged by the previous platform check; only new ones are logged again. */
    private volatile Set<String> loggedPlatformMessages = Set.of();

    public DiagnosticsService(Library library, Playtime tracker, Artwork artwork,
                              AppLogger logger, List<String> canonicalPlatforms) {
        this.library = library;
        this.tracker = tracker;
        this.artwork = artwork;
        this.logger = logger;
        this.canonicalPlatforms = List.copyOf(canonicalPlatforms);
    }

    public synchronized void recordLaunch(Launcher.LaunchAttempt attempt) {
        if (attempt == null) return;
        recentLaunches.addFirst(attempt);
        while (recentLaunches.size() > MAX_LAUNCH_HISTORY) {
            recentLaunches.removeLast();
        }
    }

    public synchronized List<Launcher.LaunchAttempt> recentLaunches() {
        return List.copyOf(recentLaunches);
    }

    public void setCustomSearchDirs(java.util.function.Supplier<List<Path>> supplier) {
        this.customSearchDirsSupplier = supplier == null ? List::of : supplier;
    }

    public List<PlatformDiagnostics.PlatformReport> runPlatformCheck() {
        logger.info("Detector", "Running platform diagnostics check");
        long t0 = System.nanoTime();
        List<PlatformDiagnostics.PlatformReport> reports = PlatformDiagnostics.inspectAll(
                library, canonicalPlatforms, customSearchDirsSupplier.get());
        lastDetectionDurationMs = (System.nanoTime() - t0) / 1_000_000L;
        Set<String> current = new HashSet<>();
        for (var r : reports) {
            for (String w : r.warnings()) {
                String key = r.canonicalName() + "|W|" + w;
                current.add(key);
                // Same warning as the previous check: already in the log, don't repeat it.
                if (!loggedPlatformMessages.contains(key)) logger.warn(r.canonicalName(), w);
            }
            for (String err : r.errors()) {
                String key = r.canonicalName() + "|E|" + err;
                current.add(key);
                if (!loggedPlatformMessages.contains(key)) logger.error(r.canonicalName(), "Detection error", err);
            }
        }
        loggedPlatformMessages = current;
        // Failures swallowed during detection: logged once each, then shown per platform.
        logNewDetectionIssues(logger);
        reports = PlatformDiagnostics.withDetectionIssues(reports, DetectionIssues.snapshot());
        cachedPlatforms = reports;
        logger.info("Detector", "Platform diagnostics completed in " + lastDetectionDurationMs + " ms");
        return reports;
    }

    /** Logs each detection failure once (the first time it is seen); repeats only bump its counter. */
    public static void logNewDetectionIssues(AppLogger logger) {
        if (logger == null) return;
        for (DetectionIssues.Issue i : DetectionIssues.drainNew()) {
            logger.warn(i.platform(), "Detection issue: " + i.operation(), i.reason());
        }
    }

    public String runIntegrityCheck() {
        logger.info("Database", "Running non-destructive SQLite quick_check");
        String result = library.checkDatabaseIntegrity();
        lastIntegrityResult = result;
        if ("ok".equalsIgnoreCase(result)) {
            logger.info("Database", "SQLite integrity check passed: ok");
        } else {
            logger.warn("Database", "SQLite integrity check returned: " + result);
        }
        return result;
    }

    public DiagnosticReport runFullDiagnostics(boolean monitorActive, String lastScanStatus) {
        runPlatformCheck();
        runIntegrityCheck();
        return snapshot(monitorActive, lastScanStatus);
    }

    public DiagnosticReport snapshot(boolean monitorActive, String lastScanStatus) {
        List<Game> games = library.snapshot();
        int totalGames = games.size();
        int manualGames = (int) games.stream().filter(Game::manual).count();
        int autoGames = totalGames - manualGames;
        int runningGames = tracker.sessions().size();

        DiagnosticReport.GeneralInfo general = new DiagnosticReport.GeneralInfo(
                AppVersion.CURRENT,
                System.getProperty("java.version", "?"),
                System.getProperty("javafx.runtime.version", System.getProperty("javafx.version", "21")),
                System.getProperty("os.name", "?"),
                System.getProperty("os.version", "?"),
                System.getProperty("os.arch", "?"),
                ManagementFactory.getRuntimeMXBean().getUptime(),
                totalGames,
                autoGames,
                manualGames,
                runningGames,
                "ok".equalsIgnoreCase(lastIntegrityResult) ? "operational" : lastIntegrityResult,
                monitorActive ? "active" : "unavailable",
                lastScanStatus == null ? "" : lastScanStatus
        );

        ProcessDiagnostics.Snapshot procs = liveProcesses(monitorActive);

        Path dbFile = library.databaseFile();
        long dbSize = safeSize(dbFile);
        long diskFree = safeDiskFree(dbFile);
        DiagnosticReport.StorageInfo storage = new DiagnosticReport.StorageInfo(
                dbFile.toString(),
                dbSize,
                library.schemaVersion(),
                totalGames,
                library.sessionsCount(),
                artwork.cacheSizeBytes(),
                artwork.limitMb(),
                diskFree,
                lastIntegrityResult
        );

        DiagnosticReport.PerformanceInfo perf = measurePerformance();
        List<DiagnosticReport.LaunchInfo> launches = buildLaunchInfos();

        return new DiagnosticReport(
                Instant.now(),
                general,
                cachedPlatforms,
                procs,
                storage,
                perf,
                logger.entries(),
                launches,
                artwork.diagnosticRecords()
        );
    }

    private ProcessDiagnostics.Catalog processCatalog;
    public synchronized ProcessDiagnostics.Snapshot liveProcesses(boolean monitorActive) {
        if (processCatalog == null || processCatalog.version() != library.catalogVersion())
            processCatalog = ProcessDiagnostics.catalog(library);
        return ProcessDiagnostics.capture(library, tracker, monitorActive, processCatalog);
    }

    private List<DiagnosticReport.LaunchInfo> buildLaunchInfos() {
        List<Launcher.LaunchAttempt> attempts = recentLaunches();
        if (attempts.isEmpty()) return List.of();
        Map<String, List<Playtime.MatchedProcess>> matched = tracker.matchedProcesses();
        List<DiagnosticReport.LaunchInfo> out = new ArrayList<>(attempts.size());
        for (Launcher.LaunchAttempt a : attempts) {
            List<String> procNames = matched.getOrDefault(a.gameId(), List.of()).stream()
                    .map(p -> p.pid() > 0 ? p.executable() + " (PID " + p.pid() + ")" : p.executable())
                    .distinct()
                    .toList();
            out.add(new DiagnosticReport.LaunchInfo(
                    a.timestamp(),
                    a.platform(),
                    a.gameId(),
                    a.gameName(),
                    a.kind() == null ? "" : a.kind().name(),
                    a.method(),
                    a.resolvedExecutable(),
                    a.success(),
                    a.windowsErrorCode(),
                    a.errorMessage(),
                    procNames
            ));
        }
        return List.copyOf(out);
    }

    public DiagnosticReport.PerformanceInfo measurePerformance() {
        Runtime rt = Runtime.getRuntime();
        long heapUsed = rt.totalMemory() - rt.freeMemory();
        long heapMax = rt.maxMemory();
        ProcessMemoryCounters memory = readWindowsMemory();
        double cpuLoad = readProcessCpuLoad();
        int threads = ManagementFactory.getThreadMXBean().getThreadCount();
        long uptime = ManagementFactory.getRuntimeMXBean().getUptime();
        return new DiagnosticReport.PerformanceInfo(heapUsed, heapMax, rt.totalMemory(), memory == null ? -1 : memory.WorkingSetSize.longValue(),
                memory == null ? -1 : memory.PrivateUsage.longValue(), cpuLoad, threads, lastDetectionDurationMs, uptime);
    }

    private interface WinPsapi extends StdCallLibrary {
        WinPsapi INSTANCE = Native.load("psapi", WinPsapi.class);
        boolean GetProcessMemoryInfo(WinNT.HANDLE process, ProcessMemoryCounters counters, int cb);
    }

    @Structure.FieldOrder({"cb", "PageFaultCount", "PeakWorkingSetSize", "WorkingSetSize",
            "QuotaPeakPagedPoolUsage", "QuotaPagedPoolUsage", "QuotaPeakNonPagedPoolUsage",
            "QuotaNonPagedPoolUsage", "PagefileUsage", "PeakPagefileUsage", "PrivateUsage"})
    public static class ProcessMemoryCounters extends Structure {
        public int cb;
        public int PageFaultCount;
        public BaseTSD.SIZE_T PeakWorkingSetSize;
        public BaseTSD.SIZE_T WorkingSetSize;
        public BaseTSD.SIZE_T QuotaPeakPagedPoolUsage;
        public BaseTSD.SIZE_T QuotaPagedPoolUsage;
        public BaseTSD.SIZE_T QuotaPeakNonPagedPoolUsage;
        public BaseTSD.SIZE_T QuotaNonPagedPoolUsage;
        public BaseTSD.SIZE_T PagefileUsage;
        public BaseTSD.SIZE_T PeakPagefileUsage;
        public BaseTSD.SIZE_T PrivateUsage;
    }

    private static ProcessMemoryCounters readWindowsMemory() {
        if (!com.sun.jna.Platform.isWindows()) return null;
        try {
            var counters = new ProcessMemoryCounters();
            counters.cb = counters.size();
            if (WinPsapi.INSTANCE.GetProcessMemoryInfo(Kernel32.INSTANCE.GetCurrentProcess(), counters, counters.cb))
                return counters;
        } catch (RuntimeException | LinkageError ignored) {}
        return null;
    }

    /** Returned by {@link #measurePerformance()} while the first CPU interval is still being sampled. */
    public static final double CPU_CALCULATING = -2.0;
    private static final long CPU_MIN_INTERVAL_NS = 500_000_000L;
    private static final long CPU_STALE_NS = 15_000_000_000L;
    private long cpuSampleNs = -1, cpuSampleWallNs;
    private double cpuLastLoad = CPU_CALCULATING;

    /**
     * Process CPU over the interval since the previous sample (Task Manager scale). After a
     * pause (screen hidden, tray) the old baseline is discarded instead of averaging the gap,
     * so the first value after entering the screen is either recent or "calculating".
     */
    private synchronized double readProcessCpuLoad() {
        try {
            if (!(ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean bean)) return -1.0;
            long cpu = bean.getProcessCpuTime();
            if (cpu < 0) return -1.0;
            long wall = System.nanoTime();
            long elapsed = wall - cpuSampleWallNs;
            if (cpuSampleNs < 0 || elapsed > CPU_STALE_NS) {
                cpuSampleNs = cpu;
                cpuSampleWallNs = wall;
                cpuLastLoad = CPU_CALCULATING;
                return CPU_CALCULATING;
            }
            if (elapsed < CPU_MIN_INTERVAL_NS) return cpuLastLoad;
            int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
            cpuLastLoad = Math.min(1.0, Math.max(0.0, (cpu - cpuSampleNs) / (double) elapsed / cores));
            cpuSampleNs = cpu;
            cpuSampleWallNs = wall;
            return cpuLastLoad;
        } catch (Throwable ignored) {
            return -1.0;
        }
    }

    private static long safeSize(Path file) {
        try {
            return Files.isRegularFile(file) ? Files.size(file) : 0L;
        } catch (Exception e) {
            return -1L;
        }
    }

    private static long safeDiskFree(Path file) {
        try {
            Path dir = file.toAbsolutePath().getParent();
            return dir != null ? Files.getFileStore(dir).getUsableSpace() : -1L;
        } catch (Exception e) {
            return -1L;
        }
    }
}
