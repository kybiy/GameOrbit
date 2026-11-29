package br.com.gameshelf;

import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.Tlhelp32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinNT;
import com.sun.jna.ptr.IntByReference;

import java.time.Instant;
import java.util.*;
import java.util.stream.Stream;

/** A contagem é por jogo, não por processo: dois processos do mesmo jogo não dobram as horas. */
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
    private Map<String, Set<Identity>> identities = Map.of();
    private long lastWall = Long.MIN_VALUE;
    private volatile long scanNanos, scanCount;
    private long lastNano = -1;
    private volatile int lastProcessesScanned;
    private volatile int lastAccessErrors;
    private volatile int lastRecoveredRestricted;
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
        long started = nanos.getAsLong();
        indexGames();
        RawSnapshot raw;
        try {
            raw = snapshotSupplier.get();
        } catch (RuntimeException failed) {
            tick(List.of(), nanos.getAsLong());
            synchronized (this) {
                matchedPids = Map.of();
                matchedProcesses = Map.of();
                lastInspections = List.of();
                runtimeConflicts = List.of();
            }
            throw failed;
        }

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

        for (ObservedProcess proc : procs) {
            String pathOrName = !proc.executablePath().isBlank() ? proc.executablePath() : proc.executableName();
            String launcherPlatform = detectLauncherPlatform(pathOrName);
            if (launcherPlatform != null) {
                launcherPlatforms.add(launcherPlatform);
            }

            MatchOutcome outcome = evaluateProcess(candidates(proc), proc);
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
                        outcome.reason()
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
                        String cmdLine = info.commandLine()
                                .orElseGet(() -> info.arguments().map(a -> String.join(" ", a)).orElse(""));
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
            if (!namedTarget && (byFolder.isEmpty() || !lower.endsWith(".exe"))) continue;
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
                        String args = lower.equals("java.exe") || lower.equals("javaw.exe")
                                ? info.commandLine().orElseGet(() -> String.join(" ", info.arguments().orElse(new String[0]))) : "";
                        proc = new ObservedProcess(pid, info.startInstant(), path, extractFileName(path), args, "ProcessHandle", true);
                    }
                }
                if (proc == null) {
                    proc = queryWindowsLimitedOrToolhelp(pid, name);
                    if (namedTarget || handle == null) recovered++;
                }
                boolean relevant = !candidates(proc).isEmpty() || LAUNCHER_EXES.contains(lower);
                // On Windows isAlive() verifies the PID's creation time. Name-only results
                // without a verified start are never reused for a subsequent poll.
                if (handle != null && proc.startInstant().isPresent() && handle.isAlive())
                    processCache.put(pid, new CachedProcess(handle, proc, relevant));
                if (!relevant) continue;
            }
            procs.add(proc);
        }
        return new RawSnapshot(procs, 0, recovered, names.size());
    }

    private static Map<Long, String> snapshotWindowsProcessNames() {
        Map<Long, String> names = new HashMap<>();
        try {
            WinNT.HANDLE snap = Kernel32.INSTANCE.CreateToolhelp32Snapshot(Tlhelp32.TH32CS_SNAPPROCESS, new WinDef.DWORD(0));
            if (snap == null || WinBase.INVALID_HANDLE_VALUE.equals(snap)) {
                return names;
            }
            try {
                Tlhelp32.PROCESSENTRY32 entry = new Tlhelp32.PROCESSENTRY32();
                if (Kernel32.INSTANCE.Process32First(snap, entry)) {
                    do {
                        long pid = entry.th32ProcessID.longValue();
                        String exe = Native.toString(entry.szExeFile).strip();
                        if (pid > 4 && !exe.isEmpty()) {
                            names.put(pid, exe);
                        }
                    } while (Kernel32.INSTANCE.Process32Next(snap, entry));
                }
            } finally {
                Kernel32.INSTANCE.CloseHandle(snap);
            }
        } catch (LinkageError | RuntimeException ignored) {
        }
        return names;
    }

    private static ObservedProcess queryWindowsLimitedOrToolhelp(long pid, String toolhelpExeName) {
        try {
            WinNT.HANDLE h = Kernel32.INSTANCE.OpenProcess(WinNT.PROCESS_QUERY_LIMITED_INFORMATION, false, (int) pid);
            if (h != null && !WinBase.INVALID_HANDLE_VALUE.equals(h)) {
                try {
                    char[] buf = new char[1024];
                    IntByReference size = new IntByReference(buf.length);
                    String path = "";
                    if (Kernel32.INSTANCE.QueryFullProcessImageName(h, 0, buf, size) && size.getValue() > 0) {
                        path = new String(buf, 0, size.getValue());
                    }
                    Optional<Instant> start = Optional.empty();
                    WinBase.FILETIME creation = new WinBase.FILETIME();
                    WinBase.FILETIME exit = new WinBase.FILETIME();
                    WinBase.FILETIME kernel = new WinBase.FILETIME();
                    WinBase.FILETIME user = new WinBase.FILETIME();
                    if (Kernel32.INSTANCE.GetProcessTimes(h, creation, exit, kernel, user)) {
                        long ms = creation.toTime();
                        if (ms > 0) start = Optional.of(Instant.ofEpochMilli(ms));
                    }
                    if (!path.isBlank()) {
                        return new ObservedProcess(
                                pid,
                                start,
                                path,
                                extractFileName(path),
                                "",
                                "QueryFullProcessImageName",
                                true
                        );
                    }
                } finally {
                    Kernel32.INSTANCE.CloseHandle(h);
                }
            }
        } catch (LinkageError | RuntimeException ignored) {
        }

        if (toolhelpExeName != null && !toolhelpExeName.isBlank()) {
            return new ObservedProcess(
                    pid,
                    Optional.empty(),
                    "",
                    toolhelpExeName,
                    "",
                    "Toolhelp32NameOnly",
                    false
            );
        }
        return null;
    }

    private record MatchOutcome(
            Game matched,
            List<Game> conflictingGames,
            String reason,
            String pertinentIgnoreReason,
            Game associatedIgnoreGame
    ) {}

    private static MatchOutcome evaluateProcess(List<Game> installedGames, ObservedProcess proc) {
        String rawPath = proc.executablePath();
        String rawName = !proc.executableName().isBlank() ? proc.executableName() : extractFileName(rawPath);
        String lowerName = normalize(rawName);
        if (!lowerName.endsWith(".exe")) {
            return new MatchOutcome(null, List.of(), "", null, null);
        }

        // Case 1: Full path is available (via ProcessHandle or QueryFullProcessImageName)
        if (!rawPath.isBlank()) {
            List<Game> matches = new ArrayList<>(2);
            for (Game g : installedGames) {
                if (matches(g, rawPath, proc.commandLine())) {
                    matches.add(g);
                }
            }
            if (matches.size() == 1) {
                String via = "ProcessHandle".equals(proc.resolutionSource())
                        ? "Matched by executable path"
                        : "Matched by limited Win32 image path (" + proc.resolutionSource() + ")";
                return new MatchOutcome(matches.getFirst(), List.of(), via, null, null);
            }
            if (matches.size() > 1) {
                return new MatchOutcome(null, matches, "Ambiguous match across multiple installed games", null, null);
            }
            return explainIgnoredProcess(installedGames, rawPath, lowerName);
        }

        // Case 2: Full path denied by OS / anti-cheat; only executable filename from Toolhelp32 is available
        if (LAUNCHER_EXES.contains(lowerName)) {
            return new MatchOutcome(null, List.of(), "", launcherIgnoreReason(lowerName), null);
        }
        if (GENERIC_EXE_NAMES.contains(lowerName) || isHelperExecutablePattern(lowerName)) {
            return new MatchOutcome(null, List.of(), "", null, null);
        }

        List<Game> nameCandidates = matchByExecutableNameOnly(installedGames, lowerName);
        if (nameCandidates.size() == 1) {
            return new MatchOutcome(
                    nameCandidates.getFirst(),
                    List.of(),
                    "Matched by unique executable name (full path restricted by Windows/anti-cheat)",
                    null,
                    null
            );
        }
        if (nameCandidates.size() > 1) {
            return new MatchOutcome(
                    null,
                    nameCandidates,
                    "Ambiguous executable name with restricted path access",
                    null,
                    null
            );
        }
        return new MatchOutcome(null, List.of(), "", null, null);
    }

    private static List<Game> matchByExecutableNameOnly(List<Game> installedGames, String lowerExeName) {
        List<Game> candidates = new ArrayList<>(2);
        for (Game g : installedGames) {
            if (!g.installed()) continue;
            if (g.id().equals("xbox:minecraft_java") || g.id().equals("xbox:minecraft_launcher")) continue;
            if (g.id().equals("riot:teamfighttactics") && lowerExeName.equals("league of legends.exe")) continue;

            if (g.robloxPlayer() && lowerExeName.equals("robloxplayerbeta.exe")) {
                candidates.add(g);
                continue;
            }
            if (g.id().equals("xbox:minecraft_bedrock") && lowerExeName.equals("minecraft.windows.exe")) {
                candidates.add(g);
                continue;
            }
            String target = !g.monitorOverride().isBlank() ? g.monitorOverride() : g.executable();
            if (target.isBlank()) continue;
            String targetFile = extractFileName(normalize(target));
            if (targetFile.equals(lowerExeName)) {
                candidates.add(g);
            }
        }
        return candidates;
    }

    private static MatchOutcome explainIgnoredProcess(List<Game> installedGames, String rawPath, String lowerName) {
        if (LAUNCHER_EXES.contains(lowerName)) {
            return new MatchOutcome(null, List.of(), "", launcherIgnoreReason(lowerName), null);
        }
        String normPath = normalize(rawPath);
        for (Game g : installedGames) {
            String root = normalize(g.folder());
            if (!root.isBlank() && normPath.startsWith(root + "/")) {
                String reason = isHelperExecutablePattern(lowerName)
                        ? "Ignored auxiliary/crash/anti-cheat executable in game folder"
                        : !g.monitorOverride().isBlank()
                        ? "Ignored because custom monitored executable override is set"
                        : (g.manual() || g.platform().equals("Riot Games"))
                        ? "Ignored non-match executable in game folder (expects " + extractFileName(g.executable()) + ")"
                        : "Ignored executable";
                return new MatchOutcome(null, List.of(), "", reason, g);
            }
        }
        return new MatchOutcome(null, List.of(), "", null, null);
    }

    private static String launcherIgnoreReason(String lowerName) {
        return switch (lowerName) {
            case "leagueclient.exe", "leagueclientux.exe", "leagueclientuxrender.exe", "tftclient.exe" ->
                    "Ignored lobby/client process (waiting for real match executable)";
            case "riotclientservices.exe", "riotclientux.exe", "riotclientuxrender.exe" ->
                    "Ignored Riot Client launcher process";
            case "vgc.exe", "vgtray.exe" ->
                    "Ignored Riot Vanguard anti-cheat service/tray";
            case "steam.exe", "steamwebhelper.exe", "steamservice.exe", "steamerrorreporter.exe" ->
                    "Ignored Steam client/helper process";
            case "epicgameslauncher.exe", "epicwebhelper.exe", "epicgameslauncher-win32-shipping.exe" ->
                    "Ignored Epic Games Launcher process";
            case "loadingbaylauncher.exe", "loadingbayinstaller.exe", "loadingbayservice.exe", "marvelrivals_launcher.exe" ->
                    "Ignored Loading Bay launcher process";
            case "minecraft.exe", "minecraftlauncher.exe", "gamelaunchhelper.exe" ->
                    "Ignored Xbox / Minecraft Launcher process";
            default -> "Ignored launcher or auxiliary helper executable";
        };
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

    synchronized java.nio.file.Path restore(java.nio.file.Path source) throws java.io.IOException {
        var path = library.restore(source);
        tick(List.of(), nanos.getAsLong());
        matchedPids = Map.of();
        matchedProcesses = Map.of();
        lastInspections = List.of();
        runtimeConflicts = List.of();
        return path;
    }

    private static final Set<String> LAUNCHER_EXES = Set.of(
            "steam.exe", "steamwebhelper.exe", "steamservice.exe", "steamerrorreporter.exe",
            "epicgameslauncher.exe", "epicwebhelper.exe", "epicgameslauncher-win32-shipping.exe",
            "riotclientservices.exe", "riotclientux.exe", "riotclientuxrender.exe", "riotclientcrashhandler.exe",
            "leagueclient.exe", "leagueclientux.exe", "leagueclientuxrender.exe",
            "leaguecrashhandler.exe", "leaguecrashhandler64.exe",
            "tftclient.exe", "crashpad_handler.exe", "vgc.exe", "vgtray.exe",
            "eadesktop.exe", "upc.exe", "battle.net.exe", "galaxyclient.exe",
            "loadingbaylauncher.exe", "loadingbayinstaller.exe", "loadingbayservice.exe",
            "marvelrivals_launcher.exe", "unicrashreporter.exe", "capturepro.exe",
            "client_diagnose.exe", "upload_profile.exe", "game_graphics_setter.exe",
            "qtwebengineprocess.exe", "webview_support_browser.exe", "render.exe", "offlinelauncher.exe",
            "minecraft.exe", "minecraftlauncher.exe", "gamelaunchhelper.exe",
            "robloxplayerinstaller.exe", "robloxcrashhandler.exe"
    );

    private static final Set<String> GENERIC_EXE_NAMES = Set.of(
            "java.exe", "javaw.exe", "python.exe", "pythonw.exe",
            "cmd.exe", "powershell.exe", "pwsh.exe", "conhost.exe", "explorer.exe",
            "svchost.exe", "dllhost.exe", "rundll32.exe", "taskhostw.exe",
            "game.exe", "client.exe", "play.exe", "start.exe", "main.exe", "shipping.exe"
    );

    static String detectLauncherPlatform(String command) {
        if (command == null || command.isBlank()) return null;
        String name = extractFileName(normalize(command));
        return switch (name) {
            case "riotclientservices.exe", "riotclientux.exe", "leagueclient.exe", "leagueclientux.exe", "tftclient.exe" -> "Riot Games";
            case "loadingbaylauncher.exe", "loadingbayinstaller.exe", "marvelrivals_launcher.exe" -> "Loading Bay";
            case "minecraft.exe", "minecraftlauncher.exe" -> "Xbox";
            default -> null;
        };
    }

    private static String normalize(String s) {
        if (s == null) return "";
        String t = s.strip();
        if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
            t = t.substring(1, t.length() - 1).strip();
        }
        return t.replace('\\', '/').toLowerCase(Locale.ROOT);
    }

    private static String extractFileName(String path) {
        if (path == null || path.isBlank()) return "";
        String norm = path.replace('\\', '/');
        int idx = norm.lastIndexOf('/');
        return idx >= 0 ? norm.substring(idx + 1) : norm;
    }

    private static final java.util.regex.Pattern HELPER_PATTERN = java.util.regex.Pattern.compile(
            "crash|reporter|unins|setup|installer|redist|launcher|bootstrap|anticheat|anti-cheat|battleye|cefsubprocess|updater|prereq");

    private static boolean isHelperExecutablePattern(String lowerName) {
        return HELPER_PATTERN.matcher(lowerName).find();
    }

    static Game uniqueMatch(List<Game> games, String command) {
        return uniqueMatch(games, command, "");
    }

    static Game uniqueMatch(List<Game> games, String command, String commandLine) {
        Game found = null;
        for (Game game : games) {
            if (game.installed() && matches(game, command, commandLine)) {
                if (found != null) return null;
                found = game;
            }
        }
        return found;
    }

    public static boolean matches(Game g, String command) {
        return matches(g, command, "");
    }

    public static boolean matches(Game g, String command, String commandLine) {
        String p = normalize(command), root = normalize(g.folder()), exe = normalize(g.executable());
        String name = extractFileName(p);
        if (!name.endsWith(".exe")) return false;
        if (!g.monitorOverride().isBlank()) return p.equals(normalize(g.monitorOverride()));
        if (LAUNCHER_EXES.contains(name)) return false;
        if (g.robloxPlayer()) return !root.isBlank() && p.startsWith(root + "/") && name.equals("robloxplayerbeta.exe");
        if (g.id().equals("xbox:minecraft_java")) {
            return (name.equals("javaw.exe") || name.equals("java.exe")) && isMinecraftJavaCommandLine(commandLine);
        }
        if (g.id().equals("xbox:minecraft_bedrock")) {
            return name.equals("minecraft.windows.exe");
        }
        if (g.id().equals("xbox:minecraft_launcher")) {
            return false;
        }
        // When League of Legends.exe runs, it is shared with LoL; exclude TFT for League of Legends.exe
        // to avoid ambiguous uniqueMatch collisions and prevent double-counting. Standalone TFTClient-Win64-Shipping.exe still matches TFT.
        if (g.id().equals("riot:teamfighttactics")
                && (name.equals("league of legends.exe") || exe.endsWith("/league of legends.exe") || exe.equals("league of legends.exe"))) {
            return false;
        }
        if (g.manual() || g.platform().equals("Riot Games")) return !exe.isBlank() && p.equals(exe);
        if (isHelperExecutablePattern(name)) return false;
        if (!exe.isBlank() && p.equals(exe)) return true;
        // Steam, Epic, Loading Bay e Xbox: aproximação por pasta, com opção de substituir por EXE exato.
        return !root.isBlank() && p.startsWith(root + "/");
    }

    static boolean isMinecraftJavaCommandLine(String commandLine) {
        if (commandLine == null || commandLine.isBlank()) return false;
        String lower = commandLine.replace('\\', '/').toLowerCase(Locale.ROOT);
        if (lower.contains("br.com.gameshelf") || lower.contains("gameshelf-")
                || lower.contains("gameorbit-")
                || lower.contains("netbeans") || lower.contains("org.netbeans")) {
            return false;
        }
        if (lower.contains("net.minecraft.client.main.main")
                || lower.contains("net.minecraft.launchwrapper.launch")
                || lower.contains("net.fabricmc.loader")
                || lower.contains("org.quiltmc.loader")
                || lower.contains("cpw.mods.bootstraplauncher")
                || lower.contains("optifine.optifinetweaker")) {
            return true;
        }
        boolean hasGameDir = lower.contains("--gamedir") || lower.contains("/.minecraft");
        boolean hasVersionOrAssets = lower.contains("--version") || lower.contains("--assetsdir");
        return hasGameDir && hasVersionOrAssets && lower.contains("minecraft");
    }

    public static String format(long seconds) {
        return String.format("%dh %02dm %02ds", seconds / 3600, (seconds % 3600) / 60, seconds % 60);
    }
}
