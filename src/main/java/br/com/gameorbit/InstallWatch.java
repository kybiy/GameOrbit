package br.com.gameorbit;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Notices, without scanning, when the library should be reconciled: a drive letter appeared or disappeared,
 * or a launcher's manifest folder changed (game installed or removed). Each {@link #poll} reads the mounted
 * drive letters ({@code GetLogicalDrives}, no disk access) and the modification time of a few folders
 * (Steam {@code steamapps}, {@code libraryfolders.vdf}, Epic manifests, Riot metadata), only on mounted
 * drives. A change must stay the same for {@link #SETTLE_MILLIS} (debounce: a USB drive mounting, Steam
 * writing manifests while downloading) and automatic scans are at least {@link #MIN_INTERVAL_MILLIS} apart.
 */
final class InstallWatch {
    static final long SETTLE_MILLIS = 4_000;
    static final long MIN_INTERVAL_MILLIS = 60_000;

    private final Supplier<List<String>> drives;
    private final Function<Path, String> stamp;
    private volatile List<Path> watched = List.of();
    private String baseline, pending;
    private long pendingSince, lastTrigger = Long.MIN_VALUE / 2;

    InstallWatch(Supplier<List<String>> drives, Function<Path, String> stamp) {
        this.drives = drives;
        this.stamp = stamp;
    }

    static InstallWatch system() {
        return new InstallWatch(InstallWatch::mountedDrives, InstallWatch::modified);
    }

    /** Folders and files whose modification time is compared; set after each scan (off the JavaFX thread). */
    void watch(Collection<Path> paths) {
        watched = List.copyOf(new LinkedHashSet<>(paths));
        synchronized (this) {
            baseline = null; // the scan that produced this list is the new reference
            pending = null;
        }
    }

    List<Path> watched() {
        return watched;
    }

    /**
     * @return true when a settled change should start a reconciliation now
     */
    synchronized boolean poll(long nowMillis) {
        String now = fingerprint();
        if (baseline == null) {
            baseline = now;
            return false;
        }
        if (now.equals(baseline)) {
            pending = null;
            return false;
        }
        if (!now.equals(pending)) {
            pending = now;
            pendingSince = nowMillis;
            return false;
        }
        if (nowMillis - pendingSince < SETTLE_MILLIS || nowMillis - lastTrigger < MIN_INTERVAL_MILLIS) return false;
        baseline = now;
        pending = null;
        lastTrigger = nowMillis;
        return true;
    }

    /** Drive letters only change on mount events; read separately so a drive event is not delayed by launcher folders. */
    String fingerprint() {
        List<String> mounted = drives.get();
        StringBuilder b = new StringBuilder(String.join(",", mounted)).append('|');
        Set<String> letters = new HashSet<>();
        for (String d : mounted) letters.add(d.toLowerCase(Locale.ROOT));
        for (Path p : watched) {
            Path root = p.getRoot();
            // A folder on a drive that is gone is represented by the drive list; never touch it.
            if (root != null && !letters.contains(root.toString().toLowerCase(Locale.ROOT))) continue;
            b.append(p).append('=').append(stamp.apply(p)).append(';');
        }
        return b.toString();
    }

    static List<String> mountedDrives() {
        File[] roots = File.listRoots();
        if (roots == null) return List.of();
        List<String> out = new ArrayList<>();
        for (File r : roots) out.add(r.getPath());
        Collections.sort(out);
        return out;
    }

    static String modified(Path p) {
        try {
            return Long.toString(Files.getLastModifiedTime(p).toMillis());
        } catch (IOException | SecurityException e) {
            return "-";
        }
    }

    /**
     * Folders worth watching for the games just scanned: each Steam library's {@code steamapps} and
     * {@code libraryfolders.vdf}, Epic's manifest folder and Riot's metadata folder.
     */
    static List<Path> launcherFolders(Collection<Game> games, List<Path> steamRoots) {
        Set<Path> out = new LinkedHashSet<>();
        for (Path root : steamRoots) {
            out.add(root.resolve("steamapps"));
            out.add(root.resolve("steamapps").resolve("libraryfolders.vdf"));
        }
        for (Game g : games) {
            if (!g.platform().equals("Steam") || g.folder().isBlank()) continue;
            try {
                Path common = Path.of(g.folder()).getParent();
                if (common != null && common.getFileName() != null && common.getFileName().toString().equalsIgnoreCase("common")
                        && common.getParent() != null) out.add(common.getParent());
            } catch (RuntimeException ignored) { /* invalid stored path */ }
        }
        out.add(Path.of(Detector.env("ProgramData", "Epic/EpicGamesLauncher/Data/Manifests")));
        out.add(Path.of(Detector.env("ProgramData", "Riot Games/Metadata")));
        return List.copyOf(out);
    }
}
