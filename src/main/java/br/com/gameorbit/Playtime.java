package br.com.gameorbit;

import com.sun.jna.Platform;

import java.time.Instant;
import java.util.*;
import java.util.stream.Stream;

import static br.com.gameorbit.JavaProcessRules.*;
import static br.com.gameorbit.ProcessMatcher.*;
import static br.com.gameorbit.WindowsProcessApi.*;

/**
 * Playtime monitor: enumerates processes about every 2 s, asks {@link ProcessMatcher} which game each
 * one belongs to and turns the result into sessions.
 *
 * <p>Responsibilities kept here: the game index and the per-PID process cache used during
 * enumeration (they depend on each other), session accounting (gap rule, failed scans, PID +
 * creation-time identity) and the diagnostic snapshot of the last scan. Native Windows calls live in
 * {@link WindowsProcessApi}, Java/Minecraft rules in {@link JavaProcessRules}.
 *
 * <p>Time is counted per game, not per process: two processes of the same game never double the hours.
 */
public final class Playtime {
    public record MatchedProcess(long pid, String executable) {}

    public record ObservedProcess(
            long pid,
            Optional<Instant> startInstant,
            String executablePath,
            String executableName,
            String commandLine,
            String resolutionSource,
            boolean pathAccessible
    ) {}

    public record ProcessInspection(
            long pid,
            String processName,
            String executablePath,
            String resolutionSource,
            String status,
            String associatedGameId,
            String associatedGameName,
            String reason
    ) {}

    private record RawSnapshot(List<ObservedProcess> processes, int accessErrors, int recoveredRestricted, int scanned) {
        RawSnapshot(List<ObservedProcess> processes, int errors, int recovered) {
            this(processes, errors, recovered, processes.size() + errors);
        }
    }

    private record CachedProcess(ProcessHandle handle, ObservedProcess process, boolean relevant) {}
    private final Map<Long, CachedProcess> processCache = new HashMap<>();
    private final Map<String, List<Game>> byName = new HashMap<>(), byFolder = new HashMap<>();
    /** Installed manual games: the only ones a host program (compatibility layer, runner) can be matched to. */
    private List<Game> hostable = List.of();
    private long indexedVersion = -1;

    private void indexGames() {
        long version = library.catalogVersion();
        if (version == indexedVersion) return;
        processCache.clear();
        byName.clear();
        byFolder.clear();
        for (Game game : library.snapshot()) {
            if (!game.installed()) continue;
            if (!game.folder().isBlank())
                byFolder.computeIfAbsent(normalize(game.folder()), k -> new ArrayList<>()).add(game);
            Set<String> names = new HashSet<>();
            names.add(extractFileName(normalize(game.monitorOverride().isBlank() ? game.executable() : game.monitorOverride())));
            if (game.robloxPlayer()) names.add("robloxplayerbeta.exe");
            switch (game.id()) {
                case "xbox:minecraft_bedrock" -> names.add("minecraft.windows.exe");
                case "xbox:minecraft_java" -> names.addAll(List.of("java.exe", "javaw.exe"));
            }
            for (String name : names) if (!name.isEmpty())
                byName.computeIfAbsent(name, k -> new ArrayList<>()).add(game);
        }
        hostable = library.snapshot().stream().filter(g -> g.installed() && g.manual()).toList();
        indexedVersion = version;
    }

    private List<Game> candidates(ObservedProcess proc) {
        String path = normalize(proc.executablePath());
        String name = normalize(proc.executableName());
        List<Game> exact = byName.getOrDefault(name.isEmpty() ? extractFileName(path) : name, List.of());
        Set<Game> combined = null;
        for (int slash = path.lastIndexOf('/'); slash >= 0; slash = path.lastIndexOf('/', slash - 1)) {
            var owners = byFolder.get(path.substring(0, slash));
            if (owners != null) {
                if (combined == null) combined = new LinkedHashSet<>(exact);
                combined.addAll(owners);
            }
        }
        List<Game> hosted = HostedGameRules.games(proc.commandLine(), hostable);
        if (!hosted.isEmpty()) {
            if (combined == null) combined = new LinkedHashSet<>(exact);
            combined.addAll(hosted);
        }
        return combined == null ? exact : List.copyOf(combined);
    }

    private final Library library;
    private final java.time.Clock clock;
    private final java.util.function.LongSupplier nanos;
    private final java.util.function.Supplier<RawSnapshot> snapshotSupplier;
    private final Map<String, Long> remainder = new HashMap<>();
    private Map<String, Long> sessions = new HashMap<>();
    private final Map<String, Session> observed = new HashMap<>();
    private Map<String, List<Long>> matchedPids = Map.of();
    private Map<String, List<MatchedProcess>> matchedProcesses = Map.of();
    private List<ProcessInspection> lastInspections = List.of();
    private List<String> runtimeConflicts = List.of();

    private record Identity(long pid, Optional<Instant> start) {}

    /** Outcome of the latest enumeration: a failed scan never means "no games running". */
    public enum ScanStatus { NOT_RUN, COMPLETED, FAILED }
    private volatile ScanStatus lastScanStatus = ScanStatus.NOT_RUN;
    private volatile int consecutiveScanFailures;
    public ScanStatus lastScanStatus() { return lastScanStatus; }
    public int consecutiveScanFailures() { return consecutiveScanFailures; }

    /** Process matched in the previous successful scan, for continuity when its path is briefly unreadable. */
    /** True when a name-only process is the one GameOrbit launched as administrator (and uses up that claim). */
    private boolean verifyElevated(Game game, ObservedProcess proc, List<ObservedProcess> all) {
        ElevatedClaim c = elevatedClaims.get(game.id());
        if (c == null) return false;
        if (clock.millis() > c.untilMillis()) {
            elevatedClaims.remove(game.id());
            return false;
        }
        String name = normalize(proc.executableName());
        if (!name.equals(c.exeName()) || c.baseline().contains(proc.pid())) return false;
        long sameName = all.stream().filter(p -> p.executablePath().isBlank() && normalize(p.executableName()).equals(name)
                && !c.baseline().contains(p.pid())).count();
        if (sameName != 1) return false; // ambiguous: more than one new process with that name
        elevatedClaims.remove(game.id());
        return true;
    }

    private record PriorMatch(String gameId, String exeName, Optional<Instant> start) {
        boolean sameProcess(ObservedProcess p) {
            if (!exeName.equals(normalize(p.executableName()))) return false;
            // Both creation times known: must be equal (PID reuse protection). One unknown: name+PID only.
            return start.isEmpty() || p.startInstant().isEmpty()
                    || start.get().toEpochMilli() == p.startInstant().get().toEpochMilli();
        }
    }
    private Map<Long, PriorMatch> priorMatches = Map.of();
    private Map<String, Set<Identity>> identities = Map.of();
    private long lastWall = Long.MIN_VALUE;
    private volatile long scanNanos, scanCount;
    private long lastNano = -1;
    private volatile int lastProcessesScanned;
    private volatile int lastAccessErrors;
    private volatile int lastRecoveredRestricted;
    private volatile int lastUnverified;

    /** Processes whose name matched a game but whose identity could not be verified in the last scan (time not counted). */
    public int lastUnverified() {
        return lastUnverified;
    }

    /**
     * A game GameOrbit has just started as administrator. Windows may hide such a process's path from a normal
     * program, so a name-only process is credited to a game only when it is this one: the game is the claimed one,
     * the PID was not running when it was launched, the claim is recent, and exactly one such process appears.
     * The claim is used up by the first match; afterwards only the very same process (PID, name and start)
     * continues the session, so a reused PID is never credited.
     */
    private record ElevatedClaim(String gameId, String exeName, long untilMillis, Set<Long> baseline) {}

    public static final java.time.Duration ELEVATED_CLAIM_WINDOW = java.time.Duration.ofSeconds(120);
    private final Map<String, ElevatedClaim> elevatedClaims = new HashMap<>();
    private Map<String, Set<Long>> lastPidsByName = Map.of();

    public synchronized void expectElevatedLaunch(Game game) {
        if (game == null || game.executable() == null || game.executable().isBlank()) return;
        String name = normalize(extractFileName(game.executable()));
        elevatedClaims.put(game.id(), new ElevatedClaim(game.id(), name,
                clock.millis() + ELEVATED_CLAIM_WINDOW.toMillis(), Set.copyOf(lastPidsByName.getOrDefault(name, Set.of()))));
    }
    private volatile Instant lastPollAt;
    private volatile Set<String> activeLauncherPlatforms = Set.of();
    private final RobloxActivity robloxActivity = RobloxActivity.system();
    /** RobloxPlayerBeta.exe also hosts the home menu/tray; only a confirmed experience counts. */
    private java.util.function.Predicate<ObservedProcess> robloxGate = p -> robloxActivity.inExperience(p.startInstant());

    void robloxGate(java.util.function.Predicate<ObservedProcess> gate) { this.robloxGate = gate; }

    public Playtime(Library library) {
        this.library = library;
        this.clock = java.time.Clock.systemUTC();
        this.nanos = System::nanoTime;
        this.snapshotSupplier = this::collectSystemProcesses;
    }

    Playtime(Library library, java.time.Clock clock, java.util.function.LongSupplier nanos,
             java.util.function.Supplier<Stream<ProcessHandle>> processes) {
        this.library = library;
        this.clock = clock;
        this.nanos = nanos;
        this.snapshotSupplier = () -> collectFromHandles(processes);
    }

    Playtime(Library library, java.time.Clock clock, java.util.function.LongSupplier nanos,
             java.util.function.Supplier<List<ObservedProcess>> observedProcesses, boolean customSnapshot) {
        this.library = library;
        this.clock = clock;
        this.nanos = nanos;
        this.snapshotSupplier = () -> {
            List<ObservedProcess> list = observedProcesses.get();
            int restricted = (int) list.stream().filter(p -> !"ProcessHandle".equals(p.resolutionSource())).count();
            return new RawSnapshot(list, 0, restricted);
        };
    }

    public double meanScanMillis() {
        return scanCount == 0 ? 0 : (scanNanos / 1e6) / scanCount;
    }

    public synchronized Map<String, Long> sessions() {
        return Map.copyOf(sessions);
    }

    public synchronized Instant sessionStart(String id) {
        Session session = observed.get(id);
        return session == null ? null : Instant.ofEpochSecond(session.start());
    }

    public synchronized Map<String, List<Long>> matchedPids() {
        return matchedPids;
    }

    /** Test/audit view of what the process cache retains for command lines (evidence only). */
    synchronized List<String> cachedCommandLines() {
        return processCache.values().stream().map(c -> c.process().commandLine()).toList();
    }

    public synchronized Map<String, List<MatchedProcess>> matchedProcesses() {
        return matchedProcesses;
    }

    public synchronized List<ProcessInspection> lastInspections() {
        return lastInspections;
    }

    public synchronized List<String> runtimeConflicts() {
        return runtimeConflicts;
    }

    public int lastProcessesScanned() {
        return lastProcessesScanned;
    }

    public int lastAccessErrors() {
        return lastAccessErrors;
    }

    public int lastRecoveredRestricted() {
        return lastRecoveredRestricted;
    }

    public Instant lastPollAt() {
        return lastPollAt;
    }

    public Set<String> activeLauncherPlatforms() {
        return activeLauncherPlatforms;
    }

    public synchronized void poll() {
        if (restoring) return;
        long started = nanos.getAsLong();
        indexGames();
        RawSnapshot raw;
        try {
            raw = snapshotSupplier.get();
        } catch (RuntimeException failed) {
            // A failed enumeration is not "no games running": sessions stay open and nothing is
            // credited. The next successful scan decides, using the >10 s gap rule and the
            // PID + creation-time identity, whether the same processes are still running.
            lastScanStatus = ScanStatus.FAILED;
            consecutiveScanFailures++;
            throw failed;
        }
        lastScanStatus = ScanStatus.COMPLETED;
        consecutiveScanFailures = 0;

        List<ObservedProcess> procs = raw.processes();
        lastProcessesScanned = raw.scanned();
        lastAccessErrors = raw.accessErrors();
        lastRecoveredRestricted = raw.recoveredRestricted();
        lastPollAt = clock.instant();

        Map<String, Set<Identity>> currentIdentities = new HashMap<>();
        Map<String, List<Long>> pids = new HashMap<>();
        Map<String, List<MatchedProcess>> procsByGame = new HashMap<>();
        Set<String> launcherPlatforms = new HashSet<>();
        List<ProcessInspection> inspections = new ArrayList<>();
        Set<String> seenIgnoredNames = new HashSet<>();
        List<String> conflictsDetected = new ArrayList<>();
        int unverified = 0;

        for (ObservedProcess proc : procs) {
            String pathOrName = !proc.executablePath().isBlank() ? proc.executablePath() : proc.executableName();
            String launcherPlatform = detectLauncherPlatform(pathOrName);
            if (launcherPlatform != null) {
                launcherPlatforms.add(launcherPlatform);
            }

            MatchOutcome outcome = evaluateProcess(candidates(proc), proc);
            boolean continued = false;
            if (outcome.matched() == null && proc.executablePath().isBlank()) {
                // Uncertain sample (path temporarily unreadable): keep the previous association only
                // for the very same process — same PID, executable name and creation time.
                PriorMatch prior = priorMatches.get(proc.pid());
                Game priorGame = prior == null ? null : library.get(prior.gameId());
                if (priorGame != null && prior.sameProcess(proc)) {
                    outcome = new MatchOutcome(priorGame, List.of(),
                            "Continued: same process as the previous scan (path temporarily unavailable)", null, null);
                    continued = true;
                }
            }
            if (!continued && outcome.matched() != null && proc.executablePath().isBlank()) {
                PriorMatch pm = priorMatches.get(proc.pid());
                if (pm != null && pm.gameId().equals(outcome.matched().id()) && pm.sameProcess(proc)) continued = true; // the very same process as the last scan
            }
            // Strict identity applies to manual games (the only ones that can be started as administrator by GameOrbit). Games managed
            // by a launcher (Steam, Epic, Riot...) keep the Beta 4 behaviour: a unique name match is credited even when Windows
            // hides the path (for example behind anti-cheat protection), so ordinary playtime is never lost.
            if (outcome.matched() != null && outcome.matched().manual() && proc.executablePath().isBlank() && !continued
                    && !verifyElevated(outcome.matched(), proc, procs)) {
                unverified++;
                if (inspections.size() < 40) inspections.add(new ProcessInspection(proc.pid(), proc.executableName(), proc.executablePath(),
                        proc.resolutionSource(), "UNVERIFIED", outcome.matched().id(), outcome.matched().name(),
                        "Executable name matches, but Windows hides this process's path and GameOrbit did not start it as administrator: playtime is not counted"));
                continue;
            }
            if (outcome.matched() != null && outcome.matched().robloxPlayer() && !robloxGate.test(proc)) {
                inspections.add(new ProcessInspection(proc.pid(), proc.executableName(), proc.executablePath(),
                        proc.resolutionSource(), "IGNORED", outcome.matched().id(), outcome.matched().name(),
                        robloxActivity.lastState() == RobloxActivity.State.LOG_UNAVAILABLE
                                ? "Roblox open; client log unavailable, so no experience is confirmed (time not counted)"
                                : "Roblox open in home menu/tray without an active experience (time not counted)"));
                continue;
            }
            if (outcome.matched() != null) {
                Game g = outcome.matched();
                String displayExe = !proc.executablePath().isBlank() ? proc.executablePath() : proc.executableName();
                pids.computeIfAbsent(g.id(), k -> new ArrayList<>()).add(proc.pid());
                procsByGame.computeIfAbsent(g.id(), k -> new ArrayList<>()).add(new MatchedProcess(proc.pid(), displayExe));
                currentIdentities.computeIfAbsent(g.id(), k -> new HashSet<>()).add(new Identity(proc.pid(), proc.startInstant()));
                inspections.add(new ProcessInspection(
                        proc.pid(),
                        proc.executableName(),
                        proc.executablePath(),
                        proc.resolutionSource(),
                        "MATCHED",
                        g.id(),
                        g.name(),
                        g.id().equals("xbox:minecraft_java")
                                ? "Minecraft Java client (" + minecraftLoader(proc.commandLine()) + ")"
                                : outcome.reason()
                ));
            } else if (!outcome.conflictingGames().isEmpty()) {
                String names = String.join(", ", outcome.conflictingGames().stream().map(Game::name).toList());
                String displayExe = !proc.executablePath().isBlank() ? proc.executablePath() : proc.executableName();
                conflictsDetected.add(names + " -> " + displayExe + " (PID " + proc.pid() + ")");
                inspections.add(new ProcessInspection(
                        proc.pid(),
                        proc.executableName(),
                        proc.executablePath(),
                        proc.resolutionSource(),
                        "CONFLICT",
                        "",
                        names,
                        outcome.reason()
                ));
            } else if (outcome.pertinentIgnoreReason() != null) {
                String dedupKey = proc.executableName().toLowerCase(Locale.ROOT) + "|" + outcome.pertinentIgnoreReason();
                if (seenIgnoredNames.add(dedupKey) && inspections.size() < 40) {
                    inspections.add(new ProcessInspection(
                            proc.pid(),
                            proc.executableName(),
                            proc.executablePath(),
                            proc.resolutionSource(),
                            "IGNORED",
                            outcome.associatedIgnoreGame() == null ? "" : outcome.associatedIgnoreGame().id(),
                            outcome.associatedIgnoreGame() == null ? "" : outcome.associatedIgnoreGame().name(),
                            outcome.pertinentIgnoreReason()
                    ));
                }
            }
        }

        activeLauncherPlatforms = Set.copyOf(launcherPlatforms);
        Map<String, List<Long>> frozenPids = new HashMap<>();
        pids.forEach((k, v) -> frozenPids.put(k, List.copyOf(v)));
        Map<String, List<MatchedProcess>> frozenProcs = new HashMap<>();
        procsByGame.forEach((k, v) -> frozenProcs.put(k, List.copyOf(v)));
        synchronized (this) {
            matchedPids = Map.copyOf(frozenPids);
            matchedProcesses = Map.copyOf(frozenProcs);
            lastInspections = List.copyOf(inspections);
            runtimeConflicts = List.copyOf(conflictsDetected);
        }

        currentIdentities.forEach((id, nowSet) -> {
            Set<Identity> prior = identities.get(id);
            if (prior != null && !sharesAnyProcess(prior, nowSet)) {
                observed.remove(id);
                remainder.remove(id);
            }
        });
        identities = currentIdentities;
        lastUnverified = unverified;
        Map<String, Set<Long>> byName = new HashMap<>();
        for (ObservedProcess p : procs) byName.computeIfAbsent(normalize(p.executableName()), k -> new HashSet<>()).add(p.pid());
        lastPidsByName = byName;
        Map<Long, PriorMatch> nextPrior = new HashMap<>();
        for (ObservedProcess proc : procs) {
            for (var entry : pids.entrySet()) {
                if (entry.getValue().contains(proc.pid())) {
                    nextPrior.put(proc.pid(), new PriorMatch(entry.getKey(), normalize(proc.executableName()), proc.startInstant()));
                }
            }
        }
        priorMatches = nextPrior;
        long finished = nanos.getAsLong();
        advance(pids.keySet(), finished);
        scanNanos += Math.max(0, finished - started);
        scanCount++;
    }

    private static boolean sharesAnyProcess(Set<Identity> prior, Set<Identity> current) {
        for (Identity a : prior) {
            for (Identity b : current) {
                if (sameProcess(a, b)) return true;
            }
        }
        return false;
    }

    private static boolean sameProcess(Identity a, Identity b) {
        if (a.pid() != b.pid()) return false;
        if (a.start().isPresent() && b.start().isPresent()) {
            return a.start().get().toEpochMilli() == b.start().get().toEpochMilli();
        }
        return true;
    }

    private static RawSnapshot collectFromHandles(java.util.function.Supplier<Stream<ProcessHandle>> supplier) {
        List<ObservedProcess> procs = new ArrayList<>();
        int errors = 0;
        try (Stream<ProcessHandle> stream = supplier.get()) {
            for (ProcessHandle p : stream.toList()) {
                try {
                    var info = p.info();
                    var command = info.command();
                    if (command.isPresent() && !command.get().isBlank()) {
                        String path = command.get();
                        // Only Java arguments are ever used, and only as reduced evidence.
                        String cmdLine = isJavaExecutable(normalize(extractFileName(path)))
                                ? javaEvidence(info.commandLine().orElseGet(() -> info.arguments().map(a -> String.join(" ", a)).orElse("")))
                                : "";
                        procs.add(new ObservedProcess(
                                p.pid(),
                                info.startInstant(),
                                path,
                                extractFileName(path),
                                cmdLine,
                                "ProcessHandle",
                                true
                        ));
                    } else {
                        errors++;
                    }
                } catch (SecurityException ignored) {
                    errors++;
                }
            }
        }
        return new RawSnapshot(procs, errors, 0);
    }

    private RawSnapshot collectSystemProcesses() {
        if (!Platform.isWindows()) return collectFromHandles(ProcessHandle::allProcesses);
        Map<Long, String> names = snapshotWindowsProcessNames();
        if (names.isEmpty()) return collectFromHandles(ProcessHandle::allProcesses);
        processCache.keySet().retainAll(names.keySet());
        List<ObservedProcess> procs = new ArrayList<>();
        int recovered = 0;
        for (var entry : names.entrySet()) {
            long pid = entry.getKey();
            String name = entry.getValue();
            String lower = normalize(name);
            boolean namedTarget = byName.containsKey(lower);
            if (!namedTarget && LAUNCHER_EXES.contains(lower)) {
                procs.add(new ObservedProcess(pid, Optional.empty(), "", name, "", "Toolhelp32", false));
                continue;
            }
            // An unfamiliar executable can still belong to a monitored install folder.
            if (!namedTarget && ((byFolder.isEmpty() && hostable.isEmpty()) || !lower.endsWith(".exe"))) continue;
            CachedProcess cached = processCache.get(pid);
            ObservedProcess proc;
            if (cached != null && name.equalsIgnoreCase(cached.process().executableName()) && cached.handle().isAlive()) {
                if (!cached.relevant()) continue;
                proc = cached.process();
            } else {
                processCache.remove(pid);
                ProcessHandle handle = ProcessHandle.of(pid).orElse(null);
                proc = null;
                if (handle != null && namedTarget) {
                    var info = handle.info();
                    String path = info.command().orElse("");
                    if (!path.isBlank()) {
                        String args = isJavaExecutable(lower) ? javaCommandLine(pid, info) : "";
                        proc = new ObservedProcess(pid, info.startInstant(), path, extractFileName(path), args, "ProcessHandle", true);
                    }
                }
                if (proc == null) {
                    proc = queryWindowsLimitedOrToolhelp(pid, name);
                    if (proc != null && isJavaExecutable(lower) && proc.commandLine().isBlank()) {
                        proc = new ObservedProcess(proc.pid(), proc.startInstant(), proc.executablePath(), proc.executableName(),
                                javaEvidence(ProcessCommandLine.query(pid)), proc.resolutionSource(), proc.pathAccessible());
                    }
                    if (namedTarget || handle == null) recovered++;
                }
                proc = withHostedEvidence(proc);
                boolean relevant = !candidates(proc).isEmpty() || LAUNCHER_EXES.contains(lower);
                // On Windows isAlive() verifies the PID's creation time. Name-only results
                // without a verified start are never reused for a subsequent poll. A Java
                // process whose arguments could not be read yet is retried on the next poll.
                boolean retryArgs = isJavaExecutable(lower) && proc.commandLine().isBlank();
                if (!retryArgs && handle != null && proc.startInstant().isPresent() && handle.isAlive())
                    processCache.put(pid, new CachedProcess(handle, proc, relevant));
                if (!relevant) continue;
            }
            procs.add(proc);
        }
        return new RawSnapshot(procs, 0, recovered, names.size());
    }


    /**
     * Looks once at the arguments of a program that is not a library game itself, to see whether it is running one
     * ({@link HostedGameRules}). Only the matched executable path is kept; without manual games nothing is read.
     */
    private ObservedProcess withHostedEvidence(ObservedProcess proc) {
        if (proc == null || hostable.isEmpty() || !proc.commandLine().isBlank() || proc.executablePath().isBlank()
                || !HostedGameRules.mayHost(proc.executablePath())
                || evaluateProcess(candidates(proc), proc).matched() != null) return proc;
        String evidence = HostedGameRules.evidence(ProcessCommandLine.query(proc.pid()), proc.executablePath(), hostable);
        return evidence.isEmpty() ? proc : new ObservedProcess(proc.pid(), proc.startInstant(), proc.executablePath(),
                proc.executableName(), evidence, proc.resolutionSource(), proc.pathAccessible());
    }

    /** ProcessHandle.Info has no arguments for other processes on Windows; fall back to the Win32 query. */
    private static String javaCommandLine(long pid, ProcessHandle.Info info) {
        String fromHandle = info.commandLine().orElseGet(() -> String.join(" ", info.arguments().orElse(new String[0])));
        if (!fromHandle.isBlank() && !fromHandle.equals(info.command().orElse(""))) return javaEvidence(fromHandle);
        return javaEvidence(ProcessCommandLine.query(pid));
    }


    synchronized void tick(List<String> commands, long now) {
        Set<String> current = new HashSet<>();
        Map<String, List<MatchedProcess>> procsByGame = new HashMap<>();
        var games = library.snapshot();
        for (String command : commands) {
            Game game = uniqueMatch(games, command);
            if (game != null) {
                current.add(game.id());
                procsByGame.computeIfAbsent(game.id(), k -> new ArrayList<>()).add(new MatchedProcess(-1L, command));
            }
        }
        Map<String, List<MatchedProcess>> frozenProcs = new HashMap<>();
        procsByGame.forEach((k, v) -> frozenProcs.put(k, List.copyOf(v)));
        matchedProcesses = Map.copyOf(frozenProcs);
        advance(current, now);
    }

    private synchronized void advance(Set<String> current, long now) {
        long delta = lastNano == -1 ? 0 : now - lastNano;
        lastNano = now;
        // Longas lacunas (suspensão, travamento) não são creditadas.
        long wall = clock.instant().getEpochSecond();
        boolean wallGap = lastWall != Long.MIN_VALUE && (wall - lastWall > 10 || wall < lastWall);
        lastWall = wall;
        if (wallGap || delta < 0 || delta > 10_000_000_000L) {
            observed.clear();
            remainder.clear();
            delta = 0;
        }
        Map<String, Long> next = new HashMap<>();
        for (String id : current) {
            Session active = observed.get(id);
            long seconds = 0;
            if (active == null) {
                active = new Session(UUID.randomUUID().toString(), id, wall, wall, 0);
            } else {
                long total = remainder.getOrDefault(id, 0L) + delta;
                seconds = total / 1_000_000_000L;
                remainder.put(id, total % 1_000_000_000L);
                active = new Session(active.id(), id, active.start(), active.end() + seconds, active.seconds() + seconds);
            }
            library.checkpoint(active, seconds);
            observed.put(id, active);
            next.put(id, active.seconds());
        }
        observed.keySet().retainAll(current);
        remainder.keySet().retainAll(current);
        sessions = next;
    }

    /** Set while a backup is being restored: polls are skipped so nothing is checkpointed mid-swap. */
    private volatile boolean restoring;

    /**
     * Restores a backup without holding this monitor during I/O, so the UI can keep reading
     * sessions. Monitoring pauses; running sessions are handed to the library, continue with the
     * same id when their game exists in the backup, and resume on the next poll.
     */
    java.nio.file.Path restore(java.nio.file.Path source) throws java.io.IOException {
        java.nio.file.Path path;
        restoring = true;
        try {
            List<Session> active;
            synchronized (this) { active = List.copyOf(observed.values()); } // waits for an in-flight poll
            path = library.restore(source, active);
            synchronized (this) {
                indexedVersion = -1;
                processCache.clear();
                matchedPids = Map.of();
                matchedProcesses = Map.of();
                lastInspections = List.of();
                runtimeConflicts = List.of();
            }
        } finally {
            restoring = false;
        }
        // Retention only after the restore finished (and only if it succeeded): keeps the newest
        // automatic copies, including the one just made. A failure here never fails the restore.
        try { library.pruneBackups(); } catch (java.io.IOException kept) { /* shown in Settings */ }
        return path;
    }


    public static String format(long seconds) {
        return String.format("%dh %02dm %02ds", seconds / 3600, (seconds % 3600) / 60, seconds % 60);
    }
}
