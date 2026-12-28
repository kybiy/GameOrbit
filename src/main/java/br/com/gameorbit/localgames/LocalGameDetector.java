package br.com.gameorbit.localgames;

import br.com.gameorbit.LocalGameSupport;
import br.com.gameorbit.localgames.LocalCandidate.Confidence;
import br.com.gameorbit.localgames.LocalCandidate.Signal;
import br.com.gameorbit.localgames.LocalCandidate.Source;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * Finds games installed outside the supported launchers from several independent signals; no single weak
 * signal is enough. Read only, bounded and cancellable: it lists a limited number of folders, reads the
 * header and version resources of the executables it considers, and never runs anything.
 *
 * <p>Evidence comes in two kinds. <b>Game-specific</b> signals say something about games: engine layout (3),
 * game middleware such as Steam or FMOD libraries (2), a Start Menu folder or install folder literally named
 * Games or Jogos (2 each). <b>Presence</b> signals (shortcut, uninstall entry, version information, name match,
 * large executable; 1 each, at most 3 together) are true of every installed program, so they only add
 * confidence and never make a candidate by themselves: <b>at least one game-specific signal is required</b>.
 * Utility words subtract 2 and a non-game vendor 3. {@link Confidence#HIGH} needs 6 with an engine layout or two
 * game-specific signals, MEDIUM 4, LOW 3; lower scores are not offered.
 *
 * <p>Never candidates: helpers (crash handlers, installers, updaters, anti-cheat, mod tools), launcher
 * executables, console programs, files that are not executables, anything under Windows, WindowsApps
 * (the Xbox detector owns Store games), Common Files, temporary folders or a Steam/Epic library folder,
 * and anything already in the library or rejected by the user.
 */
public final class LocalGameDetector {
    /**
     * @param excludedRoots folders whose programs are never games: Windows and the temporary folders (from the
     *                      environment, never hardcoded)
     */
    public record Config(int maxDirectories, int maxFilesPerDirectory, List<Path> excludedRoots) {
        public Config(int maxDirectories, int maxFilesPerDirectory) {
            this(maxDirectories, maxFilesPerDirectory, List.of());
        }

        /** Defaults for this computer. */
        public static Config system() {
            List<Path> roots = new ArrayList<>();
            for (String var : List.of("SystemRoot", "windir", "TEMP", "TMP")) {
                String v = System.getenv(var);
                if (v != null && !v.isBlank()) {
                    try {
                        roots.add(Path.of(v.strip()));
                    } catch (RuntimeException ignored) {
                        // not a path
                    }
                }
            }
            return new Config(3000, 400, List.copyOf(roots));
        }
    }

    public record Stats(int hints, int directories, int helpers, int known, int rejected, int excluded, long millis, boolean cancelled) {}

    public record Result(List<LocalCandidate> candidates, Stats stats) {}

    private static final Set<String> SKIP_DIRS = Set.of("_commonredist", "redist", "redistributables", "directx", "vcredist", "engine",
            "thirdparty", "3rdparty", "prerequisites", "support", "installer", "installers", "__installer", "_redist", "dotnet");
    private static final Set<String> EXE_SUBDIRS = Set.of("bin", "bin32", "bin64", "binaries", "win64", "win32", "x64", "x86", "game", "app", "release", "retail", "shipping");
    private static final Set<String> GAMES_FOLDER_NAMES = Set.of("games", "jogos", "game", "my games", "meus jogos");
    private static final Set<String> MIDDLEWARE = Set.of("steam_api.dll", "steam_api64.dll", "binkw32.dll", "binkw64.dll", "fmod.dll",
            "fmodex.dll", "fmod64.dll", "fmodstudio.dll", "fmodstudio64.dll", "openal32.dll", "xinput1_3.dll", "xinput1_4.dll",
            "xinput9_1_0.dll", "discord-rpc.dll", "galaxy64.dll", "eossdk-win64-shipping.dll");
    private static final List<String> UTILITY_WORDS = List.of("installer", "setup", "updater", "redistributable", "runtime", "driver",
            "toolkit", "sdk", "framework", "utility", "antivirus", "vpn", "uninstall", "service pack");
    private static final List<String> NON_GAME_VENDORS = List.of("microsoft", "nvidia", "intel", "advanced micro devices", "realtek",
            "google", "mozilla", "adobe", "oracle", "apple", "logitech", "corsair", "razer", "asus", "lenovo", "vmware");
    private static final List<String> EXCLUDED_PATH_PARTS = List.of("\\windowsapps\\", "\\common files\\",
            "\\$recycle.bin\\", "\\system volume information\\", "\\windows kits\\");
    private static final List<String> LAUNCHER_PARTS = List.of("\\steamapps\\common\\", "\\epic games\\");
    private static final long LARGE_EXE = 8L * 1024 * 1024;

    private final LocalGameSources sources;
    private final ExecutableMetadata.Reader metadata;
    private final Config config;

    public LocalGameDetector(LocalGameSources sources, ExecutableMetadata.Reader metadata, Config config) {
        this.sources = sources;
        this.metadata = metadata;
        this.config = config;
    }

    private static final class Hint {
        final Path exe;
        final Set<Source> sources = EnumSet.noneOf(Source.class);
        boolean shortcut, startMenuGames, uninstall, gamesFolder;
        Path root;
        String uninstallName = "", publisher = "";
        List<Path> alternatives = List.of();

        Hint(Path exe) {
            this.exe = exe;
        }
    }

    /** Shortcuts that open a program named like a launcher: how a game starts, never the game itself. */
    private final Map<String, LocalGameSources.ShortcutRef> launcherShortcuts = new LinkedHashMap<>();
    private int helpers, known, rejected, excluded, directories;

    public synchronized Result scan(GameIdentity.Index index, Predicate<String> isRejected, BooleanSupplier cancelled) {
        long start = System.nanoTime();
        helpers = known = rejected = excluded = directories = 0;
        launcherShortcuts.clear();
        Map<String, Hint> hints = new LinkedHashMap<>();
        collect(hints, cancelled);
        List<LocalCandidate> out = new ArrayList<>();
        Map<Path, ExecutableMetadata> cache = new HashMap<>();
        for (Hint h : hints.values()) {
            if (cancelled.getAsBoolean()) break;
            Optional<LocalCandidate> c = evaluate(h, index, isRejected, cache);
            c.ifPresent(out::add);
        }
        out.sort(Comparator.comparingInt((LocalCandidate c) -> c.confidence().ordinal()).thenComparing(LocalCandidate::score, Comparator.reverseOrder())
                .thenComparing(c -> c.displayName().toLowerCase(Locale.ROOT)));
        long ms = (System.nanoTime() - start) / 1_000_000;
        return new Result(List.copyOf(out), new Stats(hints.size(), directories, helpers, known, rejected, excluded, ms, cancelled.getAsBoolean()));
    }

    // ---- evidence ------------------------------------------------------------------------------

    private void collect(Map<String, Hint> hints, BooleanSupplier cancelled) {
        for (LocalGameSources.ShortcutRef s : sources.shortcuts()) {
            if (cancelled.getAsBoolean()) return;
            if (!usable(s.exe())) {
                if (isGameLauncher(s.exe())) launcherShortcuts.putIfAbsent(GameIdentity.key(s.exe()), s);
                continue;
            }
            Hint h = hint(hints, s.exe());
            h.shortcut = true;
            h.sources.add(s.startMenu() ? Source.START_MENU : Source.SHORTCUT);
            if (s.startMenu() && s.inGamesFolder()) h.startMenuGames = true;
        }
        for (LocalGameSources.UninstallEntry u : sources.uninstallEntries()) {
            if (cancelled.getAsBoolean()) return;
            Path exe = u.iconExe() != null && usable(u.iconExe()) ? u.iconExe() : null;
            List<Path> alternatives = List.of();
            if (exe == null && u.installLocation() != null && Files.isDirectory(u.installLocation())) {
                Selection sel = choose(u.installLocation(), u.displayName());
                if (sel != null) {
                    exe = sel.primary;
                    alternatives = sel.alternatives;
                }
            }
            if (exe == null) continue;
            Hint h = hint(hints, exe);
            h.uninstall = true;
            h.sources.add(Source.UNINSTALL_ENTRY);
            h.uninstallName = u.displayName() == null ? "" : u.displayName();
            h.publisher = u.publisher() == null ? "" : u.publisher();
            if (!alternatives.isEmpty()) h.alternatives = alternatives;
            if (u.installLocation() != null && exe.startsWith(u.installLocation())) h.root = u.installLocation();
        }
        for (Path root : sources.gameFolders()) {
            if (cancelled.getAsBoolean()) return;
            scanRoot(root, hints, cancelled);
        }
    }

    private void scanRoot(Path root, Map<String, Hint> hints, BooleanSupplier cancelled) {
        for (Path level1 : subdirectories(root)) {
            if (cancelled.getAsBoolean() || directories >= config.maxDirectories()) return;
            directories++;
            Selection sel = choose(level1, level1.getFileName().toString());
            if (sel != null && rootable(level1, sel.primary)) {
                addFolder(level1, sel, hints);
                continue;
            }
            // A publisher folder (several games, or an executable in a plain subfolder): each subfolder is an installation.
            for (Path level2 : subdirectories(level1)) {
                if (cancelled.getAsBoolean() || directories >= config.maxDirectories()) return;
                directories++;
                Selection inner = choose(level2, level2.getFileName().toString());
                if (inner != null) addFolder(level2, inner, hints);
            }
        }
    }

    /** True when this folder is the installation root of the executable: it sits in it or in a conventional binaries subfolder. */
    private static boolean rootable(Path dir, Path exe) {
        Path parent = exe.getParent();
        if (parent == null) return false;
        if (parent.equals(dir) || GameEngine.detect(exe).filter(e -> e == GameEngine.UNREAL).isPresent()) return true;
        String name = parent.getFileName() == null ? "" : parent.getFileName().toString().toLowerCase(Locale.ROOT);
        return EXE_SUBDIRS.contains(name);
    }

    private void addFolder(Path dir, Selection sel, Map<String, Hint> hints) {
        Hint h = hint(hints, sel.primary);
        h.gamesFolder = true;
        h.sources.add(Source.GAMES_FOLDER);
        if (h.root == null) h.root = dir;
        if (h.alternatives.isEmpty()) h.alternatives = sel.alternatives;
    }

    private static Hint hint(Map<String, Hint> hints, Path exe) {
        return hints.computeIfAbsent(GameIdentity.key(exe), k -> new Hint(exe));
    }

    private boolean usable(Path exe) {
        if (exe == null || !Files.isRegularFile(exe)) return false;
        String name = exe.getFileName().toString();
        if (!name.toLowerCase(Locale.ROOT).endsWith(".exe")) return false;
        if (LocalGameSupport.isLauncherExecutable(name)) return false;
        if (LocalGameSupport.isHelperExecutable(name)) {
            helpers++;
            return false;
        }
        return true;
    }

    /** "XLauncher.exe": a helper only because of that word (not an updater, crash handler... nor a store client). */
    private static boolean isGameLauncher(Path exe) {
        if (exe == null || !Files.isRegularFile(exe)) return false;
        String name = exe.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".exe") && name.contains("launcher") && !LocalGameSupport.isLauncherExecutable(name)
                && !LocalGameSupport.isHelperExecutable(name.replace("launcher", ""))
                && PeHeader.subsystem(exe) == PeHeader.Subsystem.GUI;
    }

    /** The one launcher shortcut that opens a program of this installation, if there is exactly one. */
    private Optional<LocalGameSources.ShortcutRef> launcherOf(Path dir) {
        String root = GameIdentity.key(dir);
        if (GameIdentity.broad(root)) return Optional.empty();
        List<LocalGameSources.ShortcutRef> found = launcherShortcuts.entrySet().stream()
                .filter(e -> GameIdentity.inside(root, e.getKey())).map(Map.Entry::getValue).toList();
        return found.size() == 1 ? Optional.of(found.getFirst()) : Optional.empty();
    }

    private record Selection(Path primary, List<Path> alternatives) {}

    /** Best executable of an installation folder (two levels deep), with the other executables as alternatives. */
    private Selection choose(Path dir, String nameHint) {
        List<Path> exes = new ArrayList<>();
        collectExes(dir, 0, exes);
        if (exes.isEmpty()) return null;
        String wanted = normalize(nameHint.isBlank() && dir.getFileName() != null ? dir.getFileName().toString() : nameHint);
        Path best = null;
        long bestRank = Long.MIN_VALUE;
        for (Path e : exes) {
            String base = e.getFileName().toString();
            base = base.substring(0, base.length() - 4);
            long rank = 0;
            if (!wanted.isEmpty() && normalize(base).equals(wanted)) rank += 1_000_000_000_000L;
            if (GameEngine.detect(e).isPresent()) rank += 100_000_000_000L;
            rank += size(e);
            if (rank > bestRank) {
                bestRank = rank;
                best = e;
            }
        }
        List<Path> alternatives = new ArrayList<>(exes);
        alternatives.remove(best);
        alternatives.sort(Comparator.comparingLong(LocalGameDetector::size).reversed());
        return new Selection(best, alternatives.size() > 8 ? alternatives.subList(0, 8) : alternatives);
    }

    private void collectExes(Path dir, int depth, List<Path> out) {
        int seen = 0;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            for (Path p : stream) {
                if (++seen > config.maxFilesPerDirectory()) break;
                String name = p.getFileName().toString();
                String lower = name.toLowerCase(Locale.ROOT);
                if (Files.isDirectory(p) && !Files.isSymbolicLink(p)) {
                    if (depth < 3 && !SKIP_DIRS.contains(lower)) collectExes(p, depth + 1, out);
                } else if (lower.endsWith(".exe") && Files.isRegularFile(p) && usable(p)) {
                    out.add(p);
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // unreadable folder: nothing from it
        }
    }

    private static List<Path> subdirectories(Path dir) {
        List<Path> out = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            for (Path p : stream) if (Files.isDirectory(p) && !Files.isSymbolicLink(p)) out.add(p);
        } catch (IOException | RuntimeException ignored) {
            // unreadable folder: skipped
        }
        out.sort(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)));
        return out;
    }

    private static long size(Path p) {
        try {
            return Files.size(p);
        } catch (IOException e) {
            return 0;
        }
    }

    // ---- judgement -----------------------------------------------------------------------------

    private Optional<LocalCandidate> evaluate(Hint h, GameIdentity.Index index, Predicate<String> isRejected, Map<Path, ExecutableMetadata> cache) {
        String key = GameIdentity.key(h.exe);
        String pathKey = key + "\\";
        for (Path excluded : config.excludedRoots()) {
            String ek = GameIdentity.key(excluded);
            if (!ek.isEmpty() && (key.equals(ek) || GameIdentity.inside(ek, key))) {
                this.excluded++;
                return Optional.empty();
            }
        }
        for (String part : EXCLUDED_PATH_PARTS) {
            if (pathKey.contains(part)) {
                excluded++;
                return Optional.empty();
            }
        }
        for (String part : LAUNCHER_PARTS) {
            if (pathKey.contains(part)) {
                excluded++; // a launcher's own library: its detector owns it
                return Optional.empty();
            }
        }
        PeHeader.Subsystem subsystem = PeHeader.subsystem(h.exe);
        if (subsystem == PeHeader.Subsystem.CONSOLE || subsystem == PeHeader.Subsystem.NOT_PE) {
            excluded++;
            return Optional.empty();
        }
        Path dir = h.root != null ? h.root : installRoot(h.exe);
        if (index.knownGame(h.exe, dir).isPresent()) {
            known++;
            return Optional.empty();
        }
        if (isRejected.test(key)) {
            rejected++;
            return Optional.empty();
        }
        ExecutableMetadata meta = cache.computeIfAbsent(h.exe, metadata::read);
        Optional<GameEngine> engine = GameEngine.detect(h.exe);
        List<Signal> reasons = new ArrayList<>();
        int gameScore = 0, gameSignals = 0, presence = 0;
        if (engine.isPresent()) {
            reasons.add(Signal.ENGINE_LAYOUT);
            gameScore += 3;
            gameSignals++;
        }
        Optional<LocalGameSources.ShortcutRef> launcher = h.shortcut ? Optional.empty() : launcherOf(dir);
        launcher.ifPresent(s -> h.sources.add(s.startMenu() ? Source.START_MENU : Source.SHORTCUT));
        if (h.shortcut || launcher.isPresent()) {
            reasons.add(Signal.SHORTCUT);
            presence++;
        }
        if (h.startMenuGames) {
            reasons.add(Signal.START_MENU_GAMES);
            gameScore += 2;
            gameSignals++;
        }
        if (h.uninstall) {
            reasons.add(Signal.UNINSTALL_ENTRY);
            presence++;
        }
        if (inGamesFolder(dir)) {
            reasons.add(Signal.GAMES_FOLDER);
            gameScore += 2;
            gameSignals++;
        }
        String dirName = dir == null || dir.getFileName() == null ? "" : dir.getFileName().toString();
        String base = h.exe.getFileName().toString();
        base = base.substring(0, base.length() - 4);
        String text = (meta.productName() + " " + meta.fileDescription() + " " + dirName).toLowerCase(Locale.ROOT);
        boolean utility = UTILITY_WORDS.stream().anyMatch(text::contains);
        if (!meta.productName().isBlank() && !utility) {
            reasons.add(Signal.VERSION_INFO);
            presence++;
        }
        // Only the product name from the executable's version information counts: an executable named like its own
        // folder is true of almost every program and says nothing about games.
        String wanted = normalize(meta.productName());
        String dirKey = normalize(dirName);
        if (!wanted.isEmpty() && !dirKey.isEmpty() && wanted.equals(dirKey) && !utility) {
            reasons.add(Signal.NAME_MATCH);
            presence++;
        }
        if (hasMiddleware(h.exe.getParent())) {
            reasons.add(Signal.MIDDLEWARE);
            gameScore += 2;
            gameSignals++;
        }
        if (size(h.exe) >= LARGE_EXE) {
            reasons.add(Signal.LARGE_EXECUTABLE);
            presence++;
        }
        int score = gameScore + Math.min(3, presence);
        if (utility) {
            reasons.add(Signal.UTILITY_WORDS);
            score -= 2;
        }
        String vendor = (meta.companyName() + " " + h.publisher).toLowerCase(Locale.ROOT);
        if (NON_GAME_VENDORS.stream().anyMatch(vendor::contains)) {
            reasons.add(Signal.NON_GAME_PUBLISHER);
            score -= 3;
        }
        // Presence signals alone (a shortcut, an uninstall entry, version information) describe every program: a game-specific signal is required.
        Confidence confidence = gameSignals == 0 ? null
                : score >= 6 && (engine.isPresent() || gameSignals >= 2) ? Confidence.HIGH
                : score >= 4 ? Confidence.MEDIUM : score >= 3 ? Confidence.LOW : null;
        if (confidence == null) {
            excluded++;
            return Optional.empty();
        }
        String publisher = !meta.companyName().isBlank() ? meta.companyName() : h.publisher;
        return Optional.of(new LocalCandidate(h.exe, dir, name(h, meta, dirName, base), confidence, score, reasons, h.sources, engine,
                publisher, h.alternatives, "", launcher.map(LocalGameSources.ShortcutRef::exe)));
    }

    /** Installation root when nothing better is known: the executable's folder, or the folder above an Unreal project. */
    static Path installRoot(Path exe) {
        Path dir = exe.getParent();
        if (dir == null) return exe;
        Path binaries = dir.getParent();
        if (binaries != null && binaries.getFileName() != null && binaries.getFileName().toString().equalsIgnoreCase("Binaries")
                && dir.getFileName() != null && dir.getFileName().toString().toLowerCase(Locale.ROOT).startsWith("win")) {
            Path project = binaries.getParent();
            if (project != null && project.getParent() != null) return project.getParent();
        }
        return dir;
    }

    private static String name(Hint h, ExecutableMetadata meta, String dirName, String base) {
        if (!h.uninstallName.isBlank()) return h.uninstallName.strip();
        if (!meta.productName().isBlank()) return meta.productName();
        String source = !dirName.isBlank() ? dirName : base;
        return source.replace('_', ' ').replace('-', ' ').strip();
    }

    private static boolean inGamesFolder(Path dir) {
        for (Path p = dir == null ? null : dir.getParent(); p != null; p = p.getParent()) {
            if (p.getFileName() != null && GAMES_FOLDER_NAMES.contains(p.getFileName().toString().toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    private static boolean hasMiddleware(Path dir) {
        if (dir == null) return false;
        Set<String> names = new HashSet<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            int n = 0;
            for (Path p : stream) {
                if (++n > 600) break;
                names.add(p.getFileName().toString().toLowerCase(Locale.ROOT));
            }
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
        for (String m : MIDDLEWARE) if (names.contains(m)) return true;
        return false;
    }

    /** Lower-case letters and digits only, for comparing names that differ in spacing or punctuation. */
    static String normalize(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{Nd}]", "");
    }
}
