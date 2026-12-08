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

/** Riot Games: metadata, RiotClientInstalls.json and per-drive folders (LoL, TFT, VALORANT, 2XKO, LoR). */
public final class RiotDetector implements PlatformDetector {
    public record RiotProductSpec(String productId, String displayName, List<String> relativeExecutables) {}

    static final List<RiotProductSpec> RIOT_PRODUCTS = List.of(
            new RiotProductSpec("league_of_legends", "League of Legends", List.of(
                    "Game/League of Legends.exe",
                    "League of Legends.exe"
            )),
            new RiotProductSpec("teamfighttactics", "Teamfight Tactics", List.of(
                    "TFT/Binaries/Win64/TFTClient-Win64-Shipping.exe",
                    "Game/League of Legends.exe",
                    "League of Legends.exe"
            )),
            new RiotProductSpec("valorant", "VALORANT", List.of(
                    "live/ShooterGame/Binaries/Win64/VALORANT-Win64-Shipping.exe",
                    "ShooterGame/Binaries/Win64/VALORANT-Win64-Shipping.exe"
            )),
            new RiotProductSpec("lion", "2XKO", List.of(
                    "Lion/Binaries/Win64/Lion-Win64-Shipping.exe",
                    "Live/Lion/Binaries/Win64/Lion-Win64-Shipping.exe",
                    "Lion.exe",
                    "Live/Lion.exe"
            )),
            new RiotProductSpec("bacon", "Legends of Runeterra", List.of(
                    "live/Game/LoR.exe",
                    "Game/LoR.exe",
                    "LoR.exe"
            ))
    );

    static List<Game> riot() {
        return riot(Path.of(env("ProgramData", "Riot Games")), File.listRoots(), List.of(), null);
    }

    public static List<Game> riot(Path programDataRiot, File[] drives, List<Path> customDirs, Consumer<String> warn) {
        return riot(programDataRiot, drives, customDirs, warn, new LinkedHashSet<>(), new LinkedHashSet<>(), new AtomicBoolean(true));
    }

    public static List<Game> riot(
            Path programDataRiot,
            File[] drives,
            List<Path> customDirs,
            Consumer<String> warn,
            Set<Path> unavailableRoots,
            Set<String> uncertainIds,
            AtomicBoolean healthy
    ) {
        Map<String, Game> byId = new LinkedHashMap<>();

        // Layer 1: %ProgramData%\Riot Games\Metadata\<product>.<patchline>
        if (programDataRiot != null) {
            Path metadataDir = programDataRiot.resolve("Metadata");
            if (Files.isDirectory(metadataDir)) {
                try (DirectoryStream<Path> entries = Files.newDirectoryStream(metadataDir)) {
                    for (Path entry : entries) {
                        if (!Files.isDirectory(entry)) continue;
                        String folderName = entry.getFileName().toString();
                        if (folderName.equalsIgnoreCase("Riot Client")
                                || folderName.equalsIgnoreCase("RiotGamesApi")
                                || folderName.endsWith(".game_patch")) {
                            continue;
                        }
                        int dot = folderName.lastIndexOf('.');
                        if (dot <= 0) continue;
                        String product = folderName.substring(0, dot).toLowerCase(Locale.ROOT);
                        Path yaml = entry.resolve(folderName + ".product_settings.yaml");
                        boolean installedMarker = Files.isRegularFile(entry.resolve(folderName + ".ok"))
                                || Files.isRegularFile(entry.resolve(folderName + ".manifest"))
                                || Files.isRegularFile(entry.resolve(folderName + ".db"));
                        if (!Files.isRegularFile(yaml) || !installedMarker) continue;

                        try {
                            String content = readManifest(yaml);
                            String rawInstallPath = extractYamlScalar(content, "product_install_full_path");
                            String shortcutName = extractYamlScalar(content, "shortcut_name");
                            Path installDir = rawInstallPath.isBlank() ? null : Path.of(rawInstallPath).toAbsolutePath().normalize();
                            // TFT may live inside League's installation (older layout, product_dependency). A
                            // standalone TFT folder on a drive that is not mounted is unreachable, not League's.
                            boolean ownDriveMissing = installDir != null && !isDriveRootAvailable(installDir);
                            if ((installDir == null || !Files.isDirectory(installDir)) && !ownDriveMissing && product.equals("teamfighttactics")) {
                                String dep = extractYamlScalar(content, "product_dependency");
                                if (!dep.isBlank()) {
                                    Path depYaml = metadataDir.resolve(dep).resolve(dep + ".product_settings.yaml");
                                    if (Files.isRegularFile(depYaml)) {
                                        String depPath = extractYamlScalar(readManifest(depYaml), "product_install_full_path");
                                        if (!depPath.isBlank()) {
                                            installDir = Path.of(depPath).toAbsolutePath().normalize();
                                        }
                                    }
                                    if ((installDir == null || !Files.isDirectory(installDir)) && byId.containsKey("riot:league_of_legends")) {
                                        installDir = Path.of(byId.get("riot:league_of_legends").folder()).toAbsolutePath().normalize();
                                    }
                                }
                            }
                            if (installDir == null) continue;
                            if (!Files.isDirectory(installDir)) {
                                if (!isDriveRootAvailable(installDir)) {
                                    unavailableRoots.add(installDir);
                                    uncertainIds.add("riot:" + product);
                                }
                                continue;
                            }
                            Path exe = resolveRiotExecutable(product, installDir);
                            if (exe == null) continue;
                            String displayName = resolveRiotDisplayName(product, shortcutName, installDir);
                            byId.putIfAbsent("riot:" + product, new Game(
                                    "riot:" + product, displayName, "Riot Games",
                                    installDir.toString(), exe.toString(), "", true, "", 0, false
                            ));
                        } catch (Exception e) {
                            uncertainIds.add("riot:" + product);
                            if (warn != null) warn.accept("Riot (" + folderName + "): " + e.getMessage());
                        }
                    }
                } catch (IOException e) {
                    healthy.set(false);
                    if (warn != null) warn.accept("Riot Metadata: " + e.getMessage());
                }
            }

            // Layer 2: RiotClientInstalls.json -> associated_client
            Path installsJson = programDataRiot.resolve("RiotClientInstalls.json");
            if (Files.isRegularFile(installsJson)) {
                try {
                    Map<String, Object> root = ManifestParser.json(readManifest(installsJson));
                    Map<String, Object> associated = ManifestParser.map(root.get("associated_client"));
                    for (String rawDir : associated.keySet()) {
                        try {
                            Path installDir = Path.of(rawDir).toAbsolutePath().normalize();
                            if (!Files.isDirectory(installDir)) continue;
                            RiotProductSpec spec = matchRiotSpecFromPath(installDir);
                            if (spec == null || byId.containsKey("riot:" + spec.productId())) continue;
                            Path exe = resolveRiotExecutable(spec.productId(), installDir);
                            if (exe != null) {
                                byId.put("riot:" + spec.productId(), new Game(
                                        "riot:" + spec.productId(), spec.displayName(), "Riot Games",
                                        installDir.toString(), exe.toString(), "", true, "", 0, false
                                ));
                            }
                        } catch (Exception e) {
                            DetectionIssues.record("Riot Games", "RiotClientInstalls.json entry", e);
                        }
                    }
                } catch (Exception e) {
                    if (warn != null) warn.accept("RiotClientInstalls.json: " + e.getMessage());
                }
            }
        }

        // Layer 3: Known Riot directories across all drives & user custom directories
        List<Path> riotRoots = new ArrayList<>();
        if (drives != null) {
            for (File drive : drives) {
                riotRoots.add(drive.toPath().resolve("Riot Games"));
            }
        }
        for (Path custom : normalizeDirs(customDirs)) {
            riotRoots.add(custom);
            riotRoots.add(custom.resolve("Riot Games"));
        }
        for (Path base : riotRoots) {
            if (!Files.isDirectory(base)) continue;
            for (RiotProductSpec spec : RIOT_PRODUCTS) {
                if (spec.productId().equals("teamfighttactics")) continue; // Requires explicit Riot metadata evidence
                if (byId.containsKey("riot:" + spec.productId())) continue;
                for (String folderCandidate : riotFolderCandidates(spec.productId())) {
                    Path installDir = base.resolve(folderCandidate).toAbsolutePath().normalize();
                    if (!Files.isDirectory(installDir)) continue;
                    Path exe = resolveRiotExecutable(spec.productId(), installDir);
                    if (exe != null) {
                        byId.put("riot:" + spec.productId(), new Game(
                                "riot:" + spec.productId(), spec.displayName(), "Riot Games",
                                installDir.toString(), exe.toString(), "", true, "", 0, false
                        ));
                        break;
                    }
                }
            }
        }

        return List.copyOf(byId.values());
    }

    private static List<String> riotFolderCandidates(String productId) {
        return switch (productId) {
            case "league_of_legends" -> List.of("League of Legends");
            case "valorant" -> List.of("VALORANT/live", "VALORANT");
            case "lion" -> List.of("2XKO/Live", "2XKO");
            case "bacon" -> List.of("LoR/live", "Legends of Runeterra/live", "Legends of Runeterra", "LoR");
            default -> List.of(productId);
        };
    }

    private static RiotProductSpec matchRiotSpecFromPath(Path installDir) {
        String norm = installDir.toString().replace('\\', '/').toLowerCase(Locale.ROOT);
        if (norm.contains("league of legends")) return findRiotSpec("league_of_legends");
        if (norm.contains("valorant")) return findRiotSpec("valorant");
        if (norm.contains("2xko") || norm.contains("/lion")) return findRiotSpec("lion");
        if (norm.contains("runeterra") || norm.endsWith("/lor") || norm.contains("/lor/")) return findRiotSpec("bacon");
        return null;
    }

    private static RiotProductSpec findRiotSpec(String productId) {
        for (RiotProductSpec spec : RIOT_PRODUCTS) {
            if (spec.productId().equals(productId)) return spec;
        }
        return null;
    }

    private static String resolveRiotDisplayName(String product, String shortcutName, Path installDir) {
        RiotProductSpec spec = findRiotSpec(product);
        if (spec != null) return spec.displayName();
        if (shortcutName != null && !shortcutName.isBlank()) {
            String clean = shortcutName.strip();
            if (clean.toLowerCase(Locale.ROOT).endsWith(".lnk")) {
                clean = clean.substring(0, clean.length() - 4);
            }
            if (!clean.isBlank()) return clean;
        }
        Path dirName = installDir.getFileName();
        return dirName != null ? dirName.toString() : product;
    }

    static Path resolveRiotExecutable(String product, Path installDir) {
        RiotProductSpec spec = findRiotSpec(product);
        if (spec != null) {
            for (String rel : spec.relativeExecutables()) {
                Path candidate = installDir.resolve(rel).toAbsolutePath().normalize();
                if (candidate.startsWith(installDir) && Files.isRegularFile(candidate)) {
                    return candidate;
                }
            }
        }
        return findRealGameExecutable(installDir, List.of(), 4);
    }

    static String extractYamlScalar(String yaml, String key) {
        if (yaml == null || yaml.isBlank()) return "";
        String prefix = key + ":";
        for (String line : yaml.split("\\R")) {
            String trimmed = line.strip();
            if (trimmed.startsWith(prefix)) {
                String value = trimmed.substring(prefix.length()).strip();
                if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                    return value.substring(1, value.length() - 1);
                }
                return value;
            }
        }
        return "";
    }

    @Override public String platform() { return "Riot Games"; }
    @Override public String warningLabel() { return "Riot"; }

    @Override public PlatformScan scan(Context context) {
        PlatformScan.Collector c = new PlatformScan.Collector();
        c.games.addAll(riot(Path.of(env("ProgramData", "Riot Games")), File.listRoots(), context.customDirs(),
                c.warn, c.unavailableRoots, c.uncertainIds, c.healthy));
        return c.build(platform());
    }
}
