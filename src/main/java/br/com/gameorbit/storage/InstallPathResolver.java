package br.com.gameorbit.storage;

import br.com.gameorbit.Game;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/**
 * Turns a library entry into the folder to measure, or says why it cannot be measured.
 *
 * <p>Only folders the detectors (or the user, for manual games) recorded are used: nothing is
 * guessed. A manual game without a folder uses its executable's folder. A folder that would count far
 * more than one game (a drive root, the user profile, Program Files, a whole Steam {@code common}
 * folder...) is refused as {@link Status#TOO_BROAD} instead of being measured.
 *
 * <p>The folder itself is resolved to its real path, so a game folder that is a junction is measured
 * on the drive where its files really are; links <em>inside</em> it are never followed
 * ({@link DirectorySizer}).
 */
public final class InstallPathResolver {
    public enum Status { OK, NOT_INSTALLED, NO_PATH, NETWORK, TOO_BROAD, NOT_FOUND }

    public record Resolution(Status status, Path directory) {
        public boolean ok() {
            return status == Status.OK;
        }
    }

    private final Set<Path> broad;
    private final VolumeService volumes;

    public InstallPathResolver(VolumeService volumes, Collection<Path> broadFolders) {
        this.volumes = volumes;
        Set<Path> set = new HashSet<>();
        for (Path p : broadFolders) {
            if (p != null) set.add(key(p));
        }
        this.broad = Set.copyOf(set);
    }

    /** Folders of this Windows account and system that are never a single game. */
    public static InstallPathResolver system(VolumeService volumes) {
        List<Path> dirs = new ArrayList<>();
        String home = System.getProperty("user.home", "");
        for (String env : List.of("ProgramFiles", "ProgramFiles(x86)", "ProgramW6432", "ProgramData", "LOCALAPPDATA",
                "APPDATA", "SystemRoot", "windir", "USERPROFILE", "PUBLIC", "TEMP")) {
            add(dirs, System.getenv(env));
        }
        if (!home.isBlank()) {
            add(dirs, home);
            for (String sub : List.of("Desktop", "Documents", "Downloads", "AppData", "OneDrive", "Games")) add(dirs, home + "\\" + sub);
        }
        return new InstallPathResolver(volumes, dirs);
    }

    private static void add(List<Path> dirs, String raw) {
        if (raw == null || raw.isBlank()) return;
        try {
            dirs.add(Path.of(raw));
        } catch (InvalidPathException ignored) {
        }
    }

    public Resolution resolve(Game game) {
        if (game == null || !game.installed()) return new Resolution(Status.NOT_INSTALLED, null);
        Path dir = folder(game);
        if (dir == null) return new Resolution(Status.NO_PATH, null);
        if (volumes != null && volumes.remote(dir)) return new Resolution(Status.NETWORK, dir);
        if (tooBroad(dir)) return new Resolution(Status.TOO_BROAD, dir);
        if (!Files.isDirectory(dir)) return new Resolution(Status.NOT_FOUND, dir);
        Path real;
        try {
            real = dir.toRealPath();
        } catch (IOException | SecurityException e) {
            real = dir; // e.g. no right to resolve; the sizer reports access problems itself
        }
        if (volumes != null && volumes.remote(real)) return new Resolution(Status.NETWORK, real);
        if (!real.equals(dir) && tooBroad(real)) return new Resolution(Status.TOO_BROAD, real);
        return new Resolution(Status.OK, real);
    }

    static Path folder(Game game) {
        Path dir = parse(game.folder());
        if (dir == null && game.manual()) {
            Path exe = parse(game.executable());
            if (exe != null && exe.getFileName() != null && exe.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".exe")) {
                dir = exe.getParent();
            }
        }
        return dir;
    }

    private static Path parse(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            Path p = Path.of(raw.strip());
            return p.isAbsolute() ? p.normalize() : null;
        } catch (InvalidPathException e) {
            return null;
        }
    }

    boolean tooBroad(Path dir) {
        if (dir.getParent() == null || dir.getNameCount() == 0) return true; // drive root
        if (broad.contains(key(dir))) return true;
        String name = dir.getFileName().toString();
        Path parent = dir.getParent();
        String parentName = parent.getFileName() == null ? "" : parent.getFileName().toString();
        if (name.equalsIgnoreCase("common") && parentName.equalsIgnoreCase("steamapps")) return true;
        if (LIBRARY_FOLDERS.contains(name.toLowerCase(Locale.ROOT))) return true;
        return parent.getParent() == null && TOP_LEVEL_SYSTEM.contains(name.toLowerCase(Locale.ROOT));
    }

    /** Folder names that hold many games (store libraries), never one game. */
    private static final Set<String> LIBRARY_FOLDERS = Set.of("steamapps", "steamlibrary", "xboxgames", "windowsapps",
            "epic games", "riot games", "loading bay games");
    private static final Set<String> TOP_LEVEL_SYSTEM = Set.of("program files", "program files (x86)", "users",
            "windows", "programdata", "games");

    private static Path key(Path p) {
        return Path.of(p.toAbsolutePath().normalize().toString().toLowerCase(Locale.ROOT));
    }
}
