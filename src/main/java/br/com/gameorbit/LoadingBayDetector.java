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

/** Loading Bay: registry entries and "Loading Bay Games" folders. */
public final class LoadingBayDetector implements PlatformDetector {
    public record LoadingBayRegistryEntry(
            String gameId,
            String displayName,
            Path installPath,
            String startupPath,
            String runningProcessNames
    ) {}

    static List<Game> loadingBay(List<Path> customDirs, Consumer<String> warn) {
        return loadingBay(customDirs, warn, new LinkedHashSet<>(), new LinkedHashSet<>(), new AtomicBoolean(true));
    }

    static List<Game> loadingBay(
            List<Path> customDirs,
            Consumer<String> warn,
            Set<Path> unavailableRoots,
            Set<String> uncertainIds,
            AtomicBoolean healthy
    ) {
        List<LoadingBayRegistryEntry> regEntries = new ArrayList<>();
        for (String subkey : registrySubkeys("HKCU\\Software\\LoadingBay\\LoadingBayInstaller\\game")) {
            String gameId = subkey.substring(subkey.lastIndexOf('\\') + 1).strip();
            if (!gameId.matches("\\d+")) continue;
            Map<String, String> vals = registryValues(subkey);
            String rawPath = vals.getOrDefault("InstallPath", "");
            if (rawPath.isBlank()) rawPath = vals.getOrDefault("LastInstallPath", "");
            if (rawPath.isBlank()) continue;
            try {
                Path installPath = Path.of(rawPath).toAbsolutePath().normalize();
                if (!Files.isDirectory(installPath) && !isDriveRootAvailable(installPath)) {
                    unavailableRoots.add(installPath);
                    uncertainIds.add("loadingbay:" + gameId);
                    continue;
                }
                String displayName = readLoadingBayDisplayName(gameId, installPath);
                regEntries.add(new LoadingBayRegistryEntry(
                        gameId,
                        displayName,
                        installPath,
                        vals.getOrDefault("StartupPath", ""),
                        vals.getOrDefault("RunningProcessName", "")
                ));
            } catch (InvalidPathException e) {
                uncertainIds.add("loadingbay:" + gameId);
                if (warn != null) warn.accept("Loading Bay (" + gameId + "): " + e.getMessage());
            }
        }

        Set<Path> libraryDirs = new LinkedHashSet<>();
        String defaultPath = registryValue("HKCU\\Software\\LoadingBay\\LoadingBayInstaller\\setting", "defaultGamePath");
        add(libraryDirs, defaultPath);
        File[] roots = File.listRoots();
        if (roots != null) {
            for (File root : roots) {
                libraryDirs.add(root.toPath().resolve("Loading Bay Games"));
            }
        }
        for (Path custom : normalizeDirs(customDirs)) {
            libraryDirs.add(custom);
            libraryDirs.add(custom.resolve("Loading Bay Games"));
        }
        return loadingBay(regEntries, List.copyOf(libraryDirs), w -> {
            if (w != null && w.startsWith("Loading Bay (")) healthy.set(false);
            if (warn != null) warn.accept(w);
        });
    }

    private static String readLoadingBayDisplayName(String gameId, Path installPath) {
        for (String root : List.of(
                "HKLM\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\Loading Bay " + gameId,
                "HKLM\\SOFTWARE\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\Loading Bay " + gameId,
                "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\Loading Bay " + gameId
        )) {
            String name = registryValue(root, "DisplayName");
            if (!name.isBlank()) return name;
        }
        Path dirName = installPath.getFileName();
        return dirName != null ? dirName.toString() : "Loading Bay " + gameId;
    }

    public static List<Game> loadingBay(List<LoadingBayRegistryEntry> regEntries, List<Path> libraryDirs, Consumer<String> warn) {
        Map<String, Game> byId = new LinkedHashMap<>();
        Set<Path> seenFolders = new HashSet<>();

        if (regEntries != null) {
            for (LoadingBayRegistryEntry entry : regEntries) {
                if (entry == null || entry.gameId() == null || !entry.gameId().matches("\\d+") || entry.installPath() == null) {
                    continue;
                }
                Path folder = entry.installPath().toAbsolutePath().normalize();
                if (!Files.isDirectory(folder)) continue;
                Path exe = resolveLoadingBayExecutable(entry.gameId(), folder, entry.runningProcessNames());
                if (exe == null) {
                    if (warn != null) warn.accept("Loading Bay (" + entry.gameId() + "): game executable not found");
                    continue;
                }
                String name = entry.displayName() == null || entry.displayName().isBlank()
                        ? folder.getFileName().toString()
                        : entry.displayName();
                String uri = "loadingbay://mygame/?gameId=" + entry.gameId();
                byId.put("loadingbay:" + entry.gameId(), new Game(
                        "loadingbay:" + entry.gameId(), name, "Loading Bay",
                        folder.toString(), exe.toString(), uri, true, "", 0, false
                ));
                seenFolders.add(folder);
            }
        }

        if (libraryDirs != null) {
            for (Path libDir : libraryDirs) {
                if (libDir == null || !Files.isDirectory(libDir)) continue;
                try (DirectoryStream<Path> children = Files.newDirectoryStream(libDir)) {
                    for (Path child : children) {
                        if (!Files.isDirectory(child)) continue;
                        Path folder = child.toAbsolutePath().normalize();
                        if (seenFolders.contains(folder)) continue;
                        String folderName = folder.getFileName().toString();
                        if (folderName.startsWith(".") || folderName.equalsIgnoreCase("temp") || folderName.equalsIgnoreCase("cache")) {
                            continue;
                        }
                        boolean hasLoadingBayMarker = Files.isDirectory(folder.resolve("loadingbay"))
                                || Files.isRegularFile(folder.resolve("config/launcher_config.xml"))
                                || isKnownLoadingBayFolder(folderName);
                        if (!hasLoadingBayMarker) continue;
                        Path exe = resolveLoadingBayExecutable("", folder, "");
                        if (exe == null) continue;
                        String slug = folderName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
                        if (slug.isBlank()) continue;
                        String id = folderName.equalsIgnoreCase("Marvel Rivals") && !byId.containsKey("loadingbay:31")
                                ? "loadingbay:31"
                                : "loadingbay:dir_" + slug;
                        String uri = id.matches("loadingbay:[0-9]+")
                                ? "loadingbay://mygame/?gameId=" + id.substring("loadingbay:".length())
                                : "";
                        byId.putIfAbsent(id, new Game(
                                id, folderName, "Loading Bay",
                                folder.toString(), exe.toString(), uri, true, "", 0, false
                        ));
                        seenFolders.add(folder);
                    }
                } catch (IOException e) {
                    if (warn != null) warn.accept("Loading Bay (" + libDir + "): " + e.getMessage());
                }
            }
        }

        return List.copyOf(byId.values());
    }

    private static boolean isKnownLoadingBayFolder(String folderName) {
        String lower = folderName.toLowerCase(Locale.ROOT);
        return lower.equals("marvel rivals") || lower.equals("once human") || lower.equals("identity v");
    }

    static Path resolveLoadingBayExecutable(String gameId, Path installDir, String runningProcessNames) {
        List<String> knownCandidates = switch (gameId) {
            case "31" -> List.of(
                    "MarvelGame/Marvel/Binaries/Win64/Marvel-Win64-Shipping.exe",
                    "MarvelGame/Marvel.exe"
            );
            default -> {
                String folderName = installDir.getFileName() == null ? "" : installDir.getFileName().toString().toLowerCase(Locale.ROOT);
                if (folderName.contains("marvel")) {
                    yield List.of("MarvelGame/Marvel/Binaries/Win64/Marvel-Win64-Shipping.exe", "MarvelGame/Marvel.exe");
                }
                if (folderName.contains("once human")) {
                    yield List.of("ONCE_HUMAN.exe", "OnceHuman/Binaries/Win64/OnceHuman-Win64-Shipping.exe");
                }
                if (folderName.contains("identity")) {
                    yield List.of("dwrg.exe");
                }
                yield List.of();
            }
        };
        for (String rel : knownCandidates) {
            Path candidate = installDir.resolve(rel).toAbsolutePath().normalize();
            if (candidate.startsWith(installDir) && Files.isRegularFile(candidate)) {
                return candidate;
            }
        }

        List<String> preferredNames = new ArrayList<>();
        if (runningProcessNames != null && !runningProcessNames.isBlank()) {
            for (String token : runningProcessNames.split(",")) {
                String clean = token.strip();
                if (clean.toLowerCase(Locale.ROOT).endsWith(".exe") && !isExcludedExecutableName(clean)) {
                    preferredNames.add(clean.toLowerCase(Locale.ROOT));
                }
            }
        }
        return findRealGameExecutable(installDir, preferredNames, 5);
    }

    @Override public String platform() { return "Loading Bay"; }

    @Override public PlatformScan scan(Context context) {
        PlatformScan.Collector c = new PlatformScan.Collector();
        c.games.addAll(loadingBay(context.customDirs(), c.warn, c.unavailableRoots, c.uncertainIds, c.healthy));
        return c.build(platform());
    }
}
