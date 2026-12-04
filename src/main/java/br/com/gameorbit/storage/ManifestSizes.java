package br.com.gameorbit.storage;

import br.com.gameorbit.Detector;
import br.com.gameorbit.Game;
import br.com.gameorbit.ManifestParser;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/**
 * Install sizes that the platforms themselves record, read from the same local manifests the
 * detectors use (read only):
 * <ul>
 *   <li>Steam: {@code SizeOnDisk} of {@code steamapps/appmanifest_<id>.acf} next to the game's folder;</li>
 *   <li>Epic Games: {@code InstallSize} of the {@code .item} manifest whose {@code AppName} and
 *       {@code InstallLocation} match the game.</li>
 * </ul>
 * Other platforms record no size: their folders are measured on disk.
 */
public final class ManifestSizes {
    /**
     * @param bytes    size recorded by the platform (logical bytes)
     * @param platform "steam" or "epic"
     * @param settled  false when the manifest says an update or download is pending
     * @param stamp    value that changes when the platform rewrites the size (for cache invalidation)
     */
    public record Size(long bytes, String platform, boolean settled, String stamp) {}

    private final Path epicManifests;
    private Map<String, Map<String, Object>> epicByApp;

    public ManifestSizes(Path epicManifests) {
        this.epicManifests = epicManifests;
    }

    public static ManifestSizes system() {
        String programData = System.getenv("ProgramData");
        Path epic = programData == null || programData.isBlank() ? null
                : Path.of(programData, "Epic", "EpicGamesLauncher", "Data", "Manifests");
        return new ManifestSizes(epic);
    }

    /** Forgets the Epic manifests read before (call once per refresh). */
    public synchronized void reset() {
        epicByApp = null;
    }

    public synchronized Optional<Size> size(Game game, Path installDir) {
        if (game == null || installDir == null) return Optional.empty();
        try {
            if (game.id().startsWith("steam:")) return steam(game.id().substring(6), installDir);
            if (game.id().startsWith("epic:")) return epic(game.id().substring(5), installDir);
        } catch (IOException | RuntimeException e) {
            return Optional.empty(); // unreadable manifest: the folder is measured instead
        }
        return Optional.empty();
    }

    Optional<Size> steam(String appId, Path installDir) throws IOException {
        if (!appId.matches("\\d+")) return Optional.empty();
        Path common = installDir.getParent();
        Path steamapps = common == null ? null : common.getParent();
        if (steamapps == null || !common.getFileName().toString().equalsIgnoreCase("common")) return Optional.empty();
        Path acf = steamapps.resolve("appmanifest_" + appId + ".acf");
        if (!Files.isRegularFile(acf)) return Optional.empty();
        Map<String, Object> m = ManifestParser.map(ManifestParser.vdf(Detector.readManifest(acf)).get("AppState"));
        String dir = ManifestParser.str(m, "installdir");
        if (dir.isBlank() || !installDir.getFileName().toString().equalsIgnoreCase(dir)) return Optional.empty();
        long bytes = parseLong(ManifestParser.str(m, "SizeOnDisk"));
        if (bytes <= 0) return Optional.empty();
        long flags = parseLong(ManifestParser.str(m, "StateFlags"));
        long toDownload = parseLong(ManifestParser.str(m, "BytesToDownload"));
        long downloaded = parseLong(ManifestParser.str(m, "BytesDownloaded"));
        boolean settled = flags == 4 && (toDownload <= 0 || downloaded >= toDownload);
        String stamp = "steam:" + bytes + ":" + ManifestParser.str(m, "LastUpdated") + ":" + flags;
        return Optional.of(new Size(bytes, "steam", settled, stamp));
    }

    Optional<Size> epic(String appName, Path installDir) throws IOException {
        if (epicManifests == null) return Optional.empty();
        if (epicByApp == null) epicByApp = readEpic();
        Map<String, Object> m = epicByApp.get(appName);
        if (m == null) return Optional.empty();
        String loc = ManifestParser.str(m, "InstallLocation");
        if (loc.isBlank()) return Optional.empty();
        Path manifestDir = Path.of(loc).toAbsolutePath().normalize();
        if (!sameFolder(manifestDir, installDir)) return Optional.empty();
        Object raw = m.get("InstallSize");
        if (!(raw instanceof Number n) || n.longValue() <= 0) return Optional.empty();
        boolean settled = !Boolean.TRUE.equals(m.get("bIsIncompleteInstall"));
        String stamp = "epic:" + n.longValue() + ":" + ManifestParser.str(m, "AppVersionString");
        return Optional.of(new Size(n.longValue(), "epic", settled, stamp));
    }

    private static boolean sameFolder(Path a, Path b) {
        if (a.toString().equalsIgnoreCase(b.toString())) return true;
        try {
            return Files.isSameFile(a, b);
        } catch (IOException | SecurityException e) {
            return false;
        }
    }

    private Map<String, Map<String, Object>> readEpic() {
        Map<String, Map<String, Object>> out = new HashMap<>();
        if (!Files.isDirectory(epicManifests)) return out;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(epicManifests, "*.item")) {
            for (Path f : files) {
                try {
                    Map<String, Object> m = ManifestParser.json(Detector.readManifest(f));
                    String app = ManifestParser.str(m, "AppName");
                    if (!app.isBlank()) out.putIfAbsent(app, m);
                } catch (IOException | RuntimeException ignored) {
                    // one unreadable manifest: that game is measured on disk instead
                }
            }
        } catch (IOException | RuntimeException ignored) {
        }
        return out;
    }

    private static long parseLong(String s) {
        try {
            return s == null || s.isBlank() ? 0 : Long.parseLong(s.strip());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
