package br.com.gameorbit;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Computes {@link InstallState} for the games the library stores as installed. Only cheap checks run here:
 * one existence check per drive root, one per location below a library folder the last scan could not
 * read, and one shortcut read per manual game added from a .lnk. No folder is walked. Runs off the JavaFX
 * thread; the result is an immutable {@link Snapshot} that the UI reads.
 *
 * <p>Evidence rules: a detected game counts through its launcher's data (manifest, install folder, package
 * list). A manual game counts through its executable or, for a shortcut, the shortcut's file target. A
 * launcher link (URI, Store app id, or a launcher executable with arguments) is never evidence by itself:
 * it takes the state of the detected game it opens ({@link LauncherLink}), or stays {@link InstallState#UNKNOWN}.
 */
final class InstallAvailability {
    private InstallAvailability() {}

    /**
     * Games whose state is not simply "installed as stored".
     *
     * @param states only ids whose computed state differs from {@link InstallState#INSTALLED}
     */
    record Snapshot(Map<String, InstallState> states) {
        static final Snapshot EMPTY = new Snapshot(Map.of());

        Snapshot {
            states = Map.copyOf(states);
        }

        InstallState of(Game g) {
            if (g == null || !g.installed()) return InstallState.NOT_INSTALLED;
            return states.getOrDefault(g.id(), InstallState.INSTALLED);
        }
    }

    /**
     * What the last complete reading of the launchers said, kept between scans so a drive event can be
     * reconciled without scanning again.
     *
     * @param uncertainIds     games the launchers could not confirm (unreadable data, failed platform)
     * @param unavailableRoots library or install folders the last scan could not reach
     * @param healthyPlatforms platforms read completely by the last scan (a game they do not list is not installed)
     */
    record Evidence(Set<String> uncertainIds, Set<Path> unavailableRoots, Set<String> healthyPlatforms) {
        static final Evidence NONE = new Evidence(Set.of(), Set.of(), Set.of());

        Evidence {
            uncertainIds = Set.copyOf(uncertainIds);
            unavailableRoots = Set.copyOf(unavailableRoots);
            healthyPlatforms = Set.copyOf(healthyPlatforms);
        }

        Evidence(Set<String> uncertainIds, Set<Path> unavailableRoots) {
            this(uncertainIds, unavailableRoots, Set.of());
        }
    }

    static Snapshot compute(Collection<Game> games, Evidence evidence, Predicate<Path> driveAvailable,
                            WindowsShortcut.Resolver shortcuts) {
        return compute(games, evidence, driveAvailable, shortcuts, id -> "");
    }

    /**
     * @param driveAvailable true when the drive (or share) holding a path is mounted; called once per root
     * @param argumentsOf    launch arguments the user stored for a manual game (by id)
     */
    static Snapshot compute(Collection<Game> games, Evidence evidence, Predicate<Path> driveAvailable,
                            WindowsShortcut.Resolver shortcuts, Function<String, String> argumentsOf) {
        Map<Path, Boolean> roots = new HashMap<>();
        Predicate<Path> drive = p -> roots.computeIfAbsent(rootKey(p), r -> safeTest(driveAvailable, p));
        Map<String, Game> detected = new HashMap<>();
        Map<String, InstallState> all = new HashMap<>();
        // Detected games first: manual launcher links point at them.
        for (Game g : games) {
            if (g == null || g.manual()) continue;
            detected.put(g.id(), g);
            if (g.installed()) all.put(g.id(), detectedState(g, evidence, drive));
        }
        for (Game g : games) {
            if (g == null || !g.manual() || !g.installed()) continue;
            all.put(g.id(), manualState(g, evidence, drive, shortcuts, argumentsOf, detected, all));
        }
        Map<String, InstallState> out = new HashMap<>();
        all.forEach((id, s) -> { if (s != InstallState.INSTALLED) out.put(id, s); });
        return new Snapshot(out);
    }

    private static InstallState detectedState(Game g, Evidence evidence, Predicate<Path> drive) {
        Path location = location(g);
        if (location != null) {
            if (!drive.test(location)) return InstallState.UNAVAILABLE;
            for (Path root : evidence.unavailableRoots()) {
                if (root != null && under(location, root)) {
                    // The library folder could not be read: unreachable only if the install is confirmed absent.
                    return Files.notExists(location) ? InstallState.UNAVAILABLE : InstallState.UNKNOWN;
                }
            }
            if (removedSinceScan(location)) return InstallState.NOT_INSTALLED;
        }
        return evidence.uncertainIds().contains(g.id()) ? InstallState.UNKNOWN : InstallState.INSTALLED;
    }

    /**
     * The installation was removed after the last launcher scan: the folder that holds it (a Steam
     * {@code common} folder, {@code C:\Riot Games}...) is there and readable, and the game's own folder
     * is confirmed absent. Access errors and unreadable parents confirm nothing, so such a game stays.
     */
    static boolean removedSinceScan(Path location) {
        try {
            Path parent = location.getParent();
            return parent != null && Files.isDirectory(parent) && Files.isReadable(parent) && Files.notExists(location);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static InstallState manualState(Game g, Evidence evidence, Predicate<Path> drive, WindowsShortcut.Resolver shortcuts,
                                            Function<String, String> argumentsOf, Map<String, Game> detected,
                                            Map<String, InstallState> states) {
        String stored = Objects.toString(argumentsOf.apply(g.id()), "");
        if (g.executable().isBlank()) {
            // No file at all: only a launcher link can say something, and only through the game it opens.
            return linked(g.launchUri() + " " + stored, evidence, detected, states);
        }
        Path exe = path(g.executable());
        if (exe == null) return InstallState.INSTALLED; // not a checkable path: keep what was stored
        if (!drive.test(exe)) return InstallState.UNAVAILABLE;
        if (WindowsShortcut.isShortcut(g.executable())) {
            WindowsShortcut.Target t = shortcuts == null ? WindowsShortcut.Target.UNREADABLE : shortcuts.resolve(exe);
            return switch (t.kind()) {
                case UNREADABLE -> InstallState.UNKNOWN;
                case NO_PATH -> linked(t.location() + " " + t.arguments() + " " + stored, evidence, detected, states);
                case FILE -> fileState(t.path(), t.arguments() + " " + stored, evidence, drive, detected, states);
            };
        }
        return fileState(exe, g.launchUri() + " " + stored, evidence, drive, detected, states);
    }

    /** A file target: a launcher executable is only a link; any other file must exist. */
    private static InstallState fileState(Path target, String arguments, Evidence evidence, Predicate<Path> drive,
                                          Map<String, Game> detected, Map<String, InstallState> states) {
        if (!drive.test(target)) return InstallState.UNAVAILABLE;
        if (target.getFileName() != null && LauncherLink.isLauncherExecutable(target.getFileName().toString())) {
            if (Files.notExists(target)) return InstallState.NOT_INSTALLED; // launcher itself removed
            return linked(arguments, evidence, detected, states);
        }
        return Files.notExists(target) ? InstallState.NOT_INSTALLED : InstallState.INSTALLED;
    }

    /** State of the detected game a link opens; a link nobody can trace is never "installed". */
    private static InstallState linked(String link, Evidence evidence, Map<String, Game> detected, Map<String, InstallState> states) {
        Optional<String> id = LauncherLink.gameId(link, detected.values());
        if (id.isEmpty()) return InstallState.UNKNOWN;
        Game target = detected.get(id.get());
        if (target == null) {
            // The launcher was read completely and does not list it: not installed. Otherwise unknown.
            return evidence.healthyPlatforms().contains(LauncherLink.platformOf(id.get())) ? InstallState.NOT_INSTALLED : InstallState.UNKNOWN;
        }
        if (!target.installed()) return InstallState.NOT_INSTALLED;
        return states.getOrDefault(target.id(), InstallState.INSTALLED);
    }

    /** Install folder, else the executable; null for launcher-managed games without a file system path. */
    static Path location(Game g) {
        Path folder = path(g.folder());
        if (folder != null) return folder;
        return path(g.executable());
    }

    private static Path path(String raw) {
        if (raw == null || raw.isBlank() || raw.contains("://") || raw.strip().regionMatches(true, 0, "shell:", 0, 6)) return null;
        try {
            Path p = Path.of(raw.strip());
            return p.isAbsolute() ? p.normalize() : null;
        } catch (InvalidPathException e) {
            return null;
        }
    }

    static boolean under(Path path, Path root) {
        String p = path.toString().replace('/', '\\').toLowerCase(Locale.ROOT);
        String r = root.toAbsolutePath().normalize().toString().replace('/', '\\').toLowerCase(Locale.ROOT);
        if (r.endsWith("\\")) r = r.substring(0, r.length() - 1);
        return p.equals(r) || p.startsWith(r + "\\");
    }

    private static Path rootKey(Path p) {
        Path root = p.getRoot();
        return root == null ? p : Path.of(root.toString().toLowerCase(Locale.ROOT));
    }

    private static boolean safeTest(Predicate<Path> driveAvailable, Path p) {
        try {
            return driveAvailable.test(p);
        } catch (RuntimeException e) {
            return true; // could not tell: never hide a game because the check itself failed
        }
    }
}
