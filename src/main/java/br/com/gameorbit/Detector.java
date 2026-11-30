package br.com.gameorbit;

import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.io.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Entry point of game detection and shared helpers for the per-platform detectors.
 *
 * <p>{@link #scan(List)} runs every {@link PlatformDetector} ({@link SteamDetector}, {@link EpicDetector},
 * {@link RobloxDetector}, {@link RiotDetector}, {@link LoadingBayDetector}, {@link XboxStoreDetector})
 * through {@link DetectionRunner}. This class keeps only what several platforms share: manifest
 * reading with a size limit, environment paths, custom folder normalization and the search for a
 * game executable inside an install folder.
 */
public final class Detector {
    private Detector() {}

    public static final Set<String> ALL_DETECTED_PLATFORMS = Set.of(
            "Steam", "Epic Games", "Roblox", "Riot Games", "Loading Bay", "Xbox"
    );

    private static final Set<String> IGNORED_HELPER_EXES = Set.of(
            "steam.exe", "steamwebhelper.exe", "steamservice.exe",
            "epicgameslauncher.exe", "epicwebhelper.exe",
            "riotclientservices.exe", "riotclientux.exe", "riotclientuxrender.exe", "riotclientcrashhandler.exe",
            "leagueclient.exe", "leagueclientux.exe", "leagueclientuxrender.exe",
            "leaguecrashhandler.exe", "leaguecrashhandler64.exe",
            "tftclient.exe", "crashpad_handler.exe", "vgc.exe", "vgtray.exe",
            "loadingbaylauncher.exe", "loadingbayinstaller.exe", "loadingbayservice.exe",
            "marvelrivals_launcher.exe", "offlinelauncher.exe",
            "unicrashreporter.exe", "crashreportclient.exe", "capturepro.exe",
            "client_diagnose.exe", "upload_profile.exe", "game_graphics_setter.exe",
            "qtwebengineprocess.exe", "webview_support_browser.exe", "render.exe",
            "vc_redist.x64.exe", "vc_redist.x86.exe", "dxsetup.exe", "vcredist_x64.exe"
    );

    public static String readManifest(Path file) throws IOException {
        try (var in = Files.newInputStream(file)) {
            int limit = 8 * 1024 * 1024;
            byte[] bytes = in.readNBytes(limit + 1);
            if (bytes.length > limit) throw new IOException("Manifest too large");
            return java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        }
    }

    public record Result(
            List<Game> games,
            List<String> warnings,
            Set<String> healthyPlatforms,
            Set<Path> unavailableRoots,
            Set<String> uncertainGameIds
    ) {
        public Result(List<Game> games, List<String> warnings) {
            this(
                    games,
                    warnings,
                    warnings == null || warnings.isEmpty() ? ALL_DETECTED_PLATFORMS : Set.of(),
                    Set.of(),
                    Set.of()
            );
        }
    }

    static boolean isDriveRootAvailable(Path path) {
        if (path == null) return false;
        try {
            Path root = path.toAbsolutePath().normalize().getRoot();
            return root == null || Files.isDirectory(root);
        } catch (Exception e) {
            return false;
        }
    }

    public static Result scan(List<Path> customSearchDirs) {
        return DetectionRunner.run(DetectionRunner.defaultDetectors(),
                new PlatformDetector.Context(normalizeDirs(customSearchDirs)));
    }
    public static String env(String key, String suffix) {
        String base = System.getenv(key);
        return base == null || base.isBlank()
                ? Path.of(System.getProperty("user.home"), ".gameorbit-nonexistent", key, suffix).toString()
                : Path.of(base, suffix).toString();
    }

    static void add(Set<Path> roots, String value) {
        if (value != null && !value.isBlank()) {
            try {
                roots.add(Path.of(value).toAbsolutePath().normalize());
            } catch (InvalidPathException e) {
                DetectionIssues.record("Local", "Invalid path", e);
            }
        }
    }

    static List<Path> normalizeDirs(List<Path> dirs) {
        if (dirs == null || dirs.isEmpty()) return List.of();
        Set<Path> out = new LinkedHashSet<>();
        for (Path d : dirs) {
            if (d != null) {
                try {
                    Path norm = d.toAbsolutePath().normalize();
                    if (Files.isDirectory(norm)) out.add(norm);
                } catch (Exception e) {
                    DetectionIssues.record("Local", "Custom search folder", e);
                }
            }
        }
        return List.copyOf(out);
    }

    static Path findRealGameExecutable(Path root, List<String> preferredNames, int maxDepth) {
        if (root == null || !Files.isDirectory(root)) return null;
        List<Path> found = new ArrayList<>();
        try {
            Files.walkFileTree(root, EnumSet.noneOf(FileVisitOption.class), maxDepth, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (!dir.equals(root)) {
                        String name = dir.getFileName().toString().toLowerCase(Locale.ROOT);
                        if (name.startsWith(".") || name.equals("temp") || name.equals("cache")
                                || name.equals("logs") || name.equals("log") || name.equals("loadingbay")
                                || name.equals("tools") || name.equals("pyside6") || name.equals("shiboken6")
                                || name.startsWith("webviewsupport")) {
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (!attrs.isRegularFile()) return FileVisitResult.CONTINUE;
                    String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                    if (name.endsWith(".exe") && !isExcludedExecutableName(name)) {
                        found.add(file.toAbsolutePath().normalize());
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
            });
        } catch (IOException e) {
            DetectionIssues.record("Local", "Executable search", e);
        }

        if (found.isEmpty()) return null;
        for (String pref : preferredNames) {
            for (Path p : found) {
                if (p.getFileName().toString().equalsIgnoreCase(pref)) return p;
            }
        }
        for (Path p : found) {
            if (p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith("-win64-shipping.exe")) {
                return p;
            }
        }
        found.sort(Comparator.comparingInt(Path::getNameCount));
        return found.getFirst();
    }

    static boolean isExcludedExecutableName(String fileName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (IGNORED_HELPER_EXES.contains(lower)) return true;
        return ExecutableRules.isHelper(lower) || lower.contains("diagnose") || lower.contains("arm64ec");
    }

}
