package br.com.gameorbit;

import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.io.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static br.com.gameorbit.Detector.*;
import static br.com.gameorbit.WindowsRegistry.*;

/** Epic Games: .item manifests (LaunchExecutable) in ProgramData. */
public final class EpicDetector implements PlatformDetector {
    static List<Game> epic(Path manifests, Consumer<String> warn) throws IOException {
        return epic(manifests, warn, new LinkedHashSet<>(), new LinkedHashSet<>(), new AtomicBoolean(true));
    }

    static List<Game> epic(
            Path manifests,
            Consumer<String> warn,
            Set<Path> unavailableRoots,
            Set<String> uncertainIds,
            AtomicBoolean healthy
    ) throws IOException {
        List<Game> games = new ArrayList<>();
        if (!Files.isDirectory(manifests)) return games;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(manifests, "*.item")) {
            for (Path f : files) {
                try {
                    Map<String, Object> m = ManifestParser.json(readManifest(f));
                    String id = ManifestParser.str(m, "AppName"), name = ManifestParser.str(m, "DisplayName"), loc = ManifestParser.str(m, "InstallLocation"), exe = ManifestParser.str(m, "LaunchExecutable");
                    if (id.isBlank() || name.isBlank() || loc.isBlank() || Boolean.TRUE.equals(m.get("bIsIncompleteInstall")) || Boolean.TRUE.equals(m.get("bIsDLC"))) continue;
                    Path folder = Path.of(loc).toAbsolutePath().normalize();
                    if (!Files.isDirectory(folder)) {
                        if (!isDriveRootAvailable(folder)) {
                            unavailableRoots.add(folder);
                            uncertainIds.add("epic:" + id);
                        }
                        continue;
                    }
                    String main = ManifestParser.str(m, "MainGameAppName");
                    if (!main.isBlank() && !main.equals(id)) continue;
                    Path executable = folder.resolve(exe).normalize();
                    if (exe.isBlank() || !executable.startsWith(folder) || !Files.isRegularFile(executable)) continue;
                    String namespace = ManifestParser.str(m, "CatalogNamespace"), catalog = ManifestParser.str(m, "CatalogItemId");
                    String target = namespace.isBlank() || catalog.isBlank() ? id : namespace + ":" + catalog + ":" + id;
                    String uri = "com.epicgames.launcher://apps/" + java.net.URLEncoder.encode(target, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20") + "?action=launch&silent=true";
                    games.add(new Game("epic:" + id, name, "Epic Games", folder.toString(), executable.toString(), uri, true, "", 0, false));
                } catch (Exception e) {
                    healthy.set(false);
                    warn.accept(f.getFileName() + ": " + e.getMessage());
                }
            }
        }
        return games;
    }

    @Override public String platform() { return "Epic Games"; }
    @Override public String warningLabel() { return "Epic"; }

    @Override public PlatformScan scan(Context context) throws IOException {
        PlatformScan.Collector c = new PlatformScan.Collector();
        c.games.addAll(epic(Path.of(env("ProgramData", "Epic/EpicGamesLauncher/Data/Manifests")),
                c.warn, c.unavailableRoots, c.uncertainIds, c.healthy));
        return c.build(platform());
    }
}
