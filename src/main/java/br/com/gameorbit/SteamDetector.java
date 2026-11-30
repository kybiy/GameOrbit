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

/** Steam: libraryfolders.vdf + appmanifest_*.acf on every library drive. */
public final class SteamDetector implements PlatformDetector {
    public static List<Path> steamRoots() {
        return steamRoots(List.of());
    }

    public static List<Path> steamRoots(List<Path> customSearchDirs) {
        List<Path> customDirs = normalizeDirs(customSearchDirs);
        Set<Path> roots = new LinkedHashSet<>();
        String reg = registryValue("HKCU\\Software\\Valve\\Steam", "SteamPath");
        add(roots, reg);
        add(roots, registryValue("HKLM\\SOFTWARE\\WOW6432Node\\Valve\\Steam", "InstallPath"));
        add(roots, env("ProgramFiles(x86)", "Steam"));
        add(roots, env("ProgramFiles", "Steam"));
        for (Path custom : customDirs) {
            Path maybeSteam = custom.resolve("Steam");
            if (Files.isRegularFile(custom.resolve("steamapps/libraryfolders.vdf")) || Files.isDirectory(custom.resolve("steamapps/common"))) {
                roots.add(custom);
            } else if (Files.isDirectory(maybeSteam.resolve("steamapps"))) {
                roots.add(maybeSteam);
            }
        }
        return List.copyOf(roots);
    }

    static List<Game> steam(Path root, Consumer<String> warn) throws IOException {
        return steam(root, warn, new LinkedHashSet<>(), new LinkedHashSet<>(), new AtomicBoolean(true));
    }

    static List<Game> steam(
            Path root,
            Consumer<String> warn,
            Set<Path> unavailableRoots,
            Set<String> uncertainIds,
            AtomicBoolean healthy
    ) throws IOException {
        Set<Path> libs = new LinkedHashSet<>();
        libs.add(root);
        Set<Path> configuredVdfLibs = new LinkedHashSet<>();
        for (Path vdf : List.of(root.resolve("steamapps/libraryfolders.vdf"), root.resolve("config/libraryfolders.vdf"))) {
            if (!Files.isRegularFile(vdf)) continue;
            try {
                Map<String, Object> data = ManifestParser.map(ManifestParser.vdf(readManifest(vdf)).get("libraryfolders"));
                for (var e : data.entrySet()) {
                    if (e.getKey().matches("\\d+")) {
                        Object v = e.getValue();
                        String rawPath = v instanceof String ? (String) v : ManifestParser.str(ManifestParser.map(v), "path");
                        add(libs, rawPath);
                        add(configuredVdfLibs, rawPath);
                    }
                }
            } catch (Exception e) {
                healthy.set(false);
                warn.accept("Steam bibliotecas: " + e.getMessage());
            }
        }
        List<Game> games = new ArrayList<>();
        for (Path lib : libs) {
            if (configuredVdfLibs.contains(lib) && (!isDriveRootAvailable(lib) || !Files.isDirectory(lib))) {
                unavailableRoots.add(lib);
                warn.accept("Steam library unavailable: " + lib);
                continue;
            }
            Path apps = lib.resolve("steamapps");
            if (!Files.isDirectory(apps)) {
                if (configuredVdfLibs.contains(lib)) {
                    unavailableRoots.add(lib);
                }
                continue;
            }
            try (DirectoryStream<Path> files = Files.newDirectoryStream(apps, "appmanifest_*.acf")) {
                for (Path f : files) {
                    String fn = f.getFileName().toString();
                    String fallbackId = fn.matches("appmanifest_\\d+\\.acf")
                            ? fn.substring("appmanifest_".length(), fn.length() - ".acf".length())
                            : "";
                    try {
                        Map<String, Object> m = ManifestParser.map(ManifestParser.vdf(readManifest(f)).get("AppState"));
                        String id = ManifestParser.str(m, "appid"), name = ManifestParser.str(m, "name"), dir = ManifestParser.str(m, "installdir");
                        if (!id.matches("\\d+") || name.isBlank() || dir.isBlank()
                                || id.equals("228980") || id.equals("431960")
                                || name.toLowerCase(Locale.ROOT).startsWith("steamworks common redistributables")) continue;
                        Path common = apps.resolve("common").toAbsolutePath().normalize(), folder = common.resolve(dir).normalize();
                        if (!folder.startsWith(common) || folder.equals(common)) continue;
                        String flags = ManifestParser.str(m, "StateFlags");
                        if (!flags.isBlank() && (Long.parseLong(flags) & 4) == 0) continue;
                        if (!Files.isDirectory(folder)) {
                            if (!isDriveRootAvailable(folder) || !Files.isDirectory(common)) {
                                unavailableRoots.add(folder);
                                uncertainIds.add("steam:" + id);
                            }
                            continue;
                        }
                        games.add(new Game("steam:" + id, name, "Steam", folder.toString(), "", "steam://rungameid/" + id, true, "", 0, false));
                    } catch (Exception e) {
                        if (!fallbackId.isBlank()) uncertainIds.add("steam:" + fallbackId);
                        else healthy.set(false);
                        warn.accept(f.getFileName() + ": " + e.getMessage());
                    }
                }
            } catch (IOException | SecurityException e) {
                unavailableRoots.add(lib);
                warn.accept("Steam (" + lib + "): " + e.getMessage());
            }
        }
        return games;
    }

    @Override public String platform() { return "Steam"; }

    /** Each Steam library root is read on its own: a failing root does not stop the others. */
    @Override public PlatformScan scan(Context context) {
        PlatformScan.Collector c = new PlatformScan.Collector();
        for (Path root : steamRoots(context.customDirs())) {
            try {
                c.games.addAll(steam(root, c.warn, c.unavailableRoots, c.uncertainIds, c.healthy));
            } catch (Exception e) {
                c.healthy.set(false);
                c.warn.accept("Steam: " + e.getMessage());
            }
        }
        return c.build(platform());
    }
}
