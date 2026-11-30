package br.com.gameorbit.service.diagnostics;

import br.com.gameorbit.Detector;
import br.com.gameorbit.RiotDetector;
import br.com.gameorbit.WindowsRegistry;
import br.com.gameorbit.XboxStoreDetector;
import br.com.gameorbit.Game;
import br.com.gameorbit.Library;
import br.com.gameorbit.ManifestParser;

import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.stream.Stream;

/**
 * Inspects all supported and planned game platforms without altering user files or processes.
 * Absence of installed games is never treated as an error.
 */
public final class PlatformDiagnostics {
    public enum Health { SUCCESS, WARNING, ERROR, INACTIVE }

    public enum DetectorKind { IMPLEMENTED, EXPERIMENTAL, NOT_IMPLEMENTED }

    public record IgnoredEntry(String name, String reason) {}

    public record SteamDetails(
            List<String> mainRoots,
            List<String> vdfFiles,
            List<String> libraryFolders,
            List<String> acfFiles,
            List<String> appIds,
            List<String> installDirs,
            List<String> invalidManifests,
            List<IgnoredEntry> ignoredGames
    ) {}

    public record EpicDetails(
            List<String> manifestDirs,
            List<String> itemFiles,
            List<String> gameNames,
            List<String> installDirs,
            List<String> executables,
            List<String> invalidManifests,
            List<IgnoredEntry> ignoredGames
    ) {}

    public record RiotDetails(
            String clientPath,
            List<String> metadataDirs,
            List<String> productIds,
            List<String> installDirs,
            List<String> executables,
            List<IgnoredEntry> ignoredGames
    ) {}

    public record LoadingBayDetails(
            String launcherPath,
            List<String> libraryDirs,
            List<String> gameIds,
            List<String> gameNames,
            List<String> executables,
            List<IgnoredEntry> ignoredGames
    ) {}

    public record XboxDetails(
            List<String> searchedDirs,
            List<String> packagesFound,
            List<String> appIds,
            List<String> executables,
            List<IgnoredEntry> ignoredApps
    ) {}

    public record PlatformReport(
            String canonicalName,
            Health health,
            DetectorKind detectorKind,
            boolean launcherFound,
            boolean gamesDetected,
            List<String> searchedDirs,
            List<String> installPathsFound,
            List<String> manifestFilesFound,
            int gamesCount,
            Instant checkedAt,
            long durationMs,
            List<String> warnings,
            List<String> errors,
            SteamDetails steamDetails,
            EpicDetails epicDetails,
            RiotDetails riotDetails,
            LoadingBayDetails loadingBayDetails,
            XboxDetails xboxDetails
    ) {}

    private PlatformDiagnostics() {}

    public static List<PlatformReport> inspectAll(Library library, List<String> canonicalPlatforms) {
        return inspectAll(library, canonicalPlatforms, List.of());
    }

    public static List<PlatformReport> inspectAll(Library library, List<String> canonicalPlatforms, List<Path> customSearchDirs) {
        Set<Path> steamRoots = new LinkedHashSet<>();
        addPath(steamRoots, WindowsRegistry.registryValue("HKCU\\Software\\Valve\\Steam", "SteamPath"));
        addPath(steamRoots, WindowsRegistry.registryValue("HKLM\\SOFTWARE\\WOW6432Node\\Valve\\Steam", "InstallPath"));
        addPath(steamRoots, Detector.env("ProgramFiles(x86)", "Steam"));
        addPath(steamRoots, Detector.env("ProgramFiles", "Steam"));
        if (customSearchDirs != null) {
            for (Path custom : customSearchDirs) {
                if (custom != null && Files.isDirectory(custom.resolve("steamapps"))) steamRoots.add(custom);
            }
        }

        Path epicManifests = Path.of(Detector.env("ProgramData", "Epic/EpicGamesLauncher/Data/Manifests"));
        Path robloxVersions = Path.of(Detector.env("LOCALAPPDATA", "Roblox/Versions"));
        Path riotProgramData = Path.of(Detector.env("ProgramData", "Riot Games"));
        File[] drives = File.listRoots();

        return inspectAll(library, canonicalPlatforms, List.copyOf(steamRoots), epicManifests, robloxVersions,
                riotProgramData, drives, customSearchDirs == null ? List.of() : customSearchDirs, true);
    }

    public static List<PlatformReport> inspectAll(
            Library library,
            List<String> canonicalPlatforms,
            List<Path> steamRoots,
            Path epicManifests,
            Path robloxVersions,
            File[] riotDrives
    ) {
        return inspectAll(library, canonicalPlatforms, steamRoots, epicManifests, robloxVersions,
                Path.of(Detector.env("ProgramData", "Riot Games")), riotDrives, List.of(), false);
    }

    public static List<PlatformReport> inspectAll(
            Library library,
            List<String> canonicalPlatforms,
            List<Path> steamRoots,
            Path epicManifests,
            Path robloxVersions,
            Path riotProgramData,
            File[] riotDrives,
            List<Path> customSearchDirs
    ) {
        return inspectAll(library, canonicalPlatforms, steamRoots, epicManifests, robloxVersions,
                riotProgramData, riotDrives, customSearchDirs, false);
    }

    private static List<PlatformReport> inspectAll(
            Library library,
            List<String> canonicalPlatforms,
            List<Path> steamRoots,
            Path epicManifests,
            Path robloxVersions,
            Path riotProgramData,
            File[] riotDrives,
            List<Path> customSearchDirs,
            boolean liveHostStore
    ) {
        List<PlatformReport> out = new ArrayList<>();
        for (String platform : canonicalPlatforms) {
            out.add(switch (platform) {
                case "Steam" -> inspectSteam(steamRoots);
                case "Epic Games" -> inspectEpic(epicManifests);
                case "Riot Games" -> inspectRiot(riotProgramData, riotDrives, customSearchDirs);
                case "Loading Bay" -> inspectLoadingBay(library, riotDrives, customSearchDirs);
                case "Xbox" -> inspectXbox(library, riotDrives, customSearchDirs, liveHostStore);
                case "Local" -> inspectLocal(library, robloxVersions);
                default -> unimplemented(platform);
            });
        }
        return List.copyOf(out);
    }

    /**
     * Adds the failures recorded during detection (already sanitized and de-duplicated) to the
     * warnings of the platform they belong to. Issues for platforms that are not shown fall back
     * to "Local". A platform that was healthy becomes WARNING; ERROR/INACTIVE are kept.
     */
    public static List<PlatformReport> withDetectionIssues(List<PlatformReport> reports,
                                                    List<br.com.gameorbit.DetectionIssues.Issue> issues) {
        if (issues.isEmpty()) return List.copyOf(reports);
        Set<String> shown = new HashSet<>();
        for (PlatformReport r : reports) shown.add(r.canonicalName());
        java.time.format.DateTimeFormatter hhmm = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
                .withZone(java.time.ZoneId.systemDefault());
        Map<String, List<String>> byPlatform = new HashMap<>();
        for (var i : issues) {
            String target = shown.contains(i.platform()) ? i.platform() : "Local";
            String prefix = target.equals(i.platform()) ? "" : "[" + i.platform() + "] ";
            byPlatform.computeIfAbsent(target, k -> new ArrayList<>())
                    .add(prefix + br.com.gameorbit.DetectionIssues.describe(i) + " @ " + hhmm.format(i.lastSeen()));
        }
        List<PlatformReport> out = new ArrayList<>(reports.size());
        for (PlatformReport r : reports) {
            List<String> extra = byPlatform.get(r.canonicalName());
            if (extra == null) {
                out.add(r);
                continue;
            }
            List<String> warnings = new ArrayList<>(r.warnings());
            warnings.addAll(extra);
            Health health = r.health() == Health.SUCCESS ? Health.WARNING : r.health();
            out.add(new PlatformReport(r.canonicalName(), health, r.detectorKind(), r.launcherFound(),
                    r.gamesDetected(), r.searchedDirs(), r.installPathsFound(), r.manifestFilesFound(),
                    r.gamesCount(), r.checkedAt(), r.durationMs(), List.copyOf(warnings), r.errors(),
                    r.steamDetails(), r.epicDetails(), r.riotDetails(), r.loadingBayDetails(), r.xboxDetails()));
        }
        return List.copyOf(out);
    }

    static PlatformReport inspectSteam(List<Path> candidateRoots) {
        long start = System.nanoTime();
        Instant now = Instant.now();

        List<String> searched = candidateRoots.stream().map(Path::toString).toList();
        List<Path> existingRoots = candidateRoots.stream().filter(Files::isDirectory).toList();

        List<String> vdfs = new ArrayList<>();
        Set<Path> libs = new LinkedHashSet<>(existingRoots);
        List<String> warnings = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        for (Path root : existingRoots) {
            for (Path vdf : List.of(root.resolve("steamapps/libraryfolders.vdf"), root.resolve("config/libraryfolders.vdf"))) {
                if (!Files.isRegularFile(vdf)) continue;
                vdfs.add(vdf.toString());
                try {
                    Map<String, Object> data = ManifestParser.map(ManifestParser.vdf(br.com.gameorbit.Detector.readManifest(vdf)).get("libraryfolders"));
                    for (var e : data.entrySet()) {
                        if (e.getKey().matches("\\d+")) {
                            Object v = e.getValue();
                            addPath(libs, v instanceof String s ? s : ManifestParser.str(ManifestParser.map(v), "path"));
                        }
                    }
                } catch (Exception e) {
                    warnings.add(vdf.getFileName() + ": " + e.getMessage());
                }
            }
        }

        List<String> acfFiles = new ArrayList<>();
        List<String> appIds = new ArrayList<>();
        List<String> installDirs = new ArrayList<>();
        List<String> invalidManifests = new ArrayList<>();
        List<IgnoredEntry> ignored = new ArrayList<>();
        int detected = 0;

        for (Path lib : libs) {
            Path apps = lib.resolve("steamapps");
            if (!Files.isDirectory(apps)) continue;
            try (DirectoryStream<Path> files = Files.newDirectoryStream(apps, "appmanifest_*.acf")) {
                for (Path f : files) {
                    acfFiles.add(f.toString());
                    try {
                        Map<String, Object> m = ManifestParser.map(ManifestParser.vdf(br.com.gameorbit.Detector.readManifest(f)).get("AppState"));
                        String id = ManifestParser.str(m, "appid");
                        String name = ManifestParser.str(m, "name");
                        String dir = ManifestParser.str(m, "installdir");
                        if (!id.matches("\\d+") || name.isBlank() || dir.isBlank()) {
                            invalidManifests.add(f.getFileName() + ": missing appid/name/installdir");
                            continue;
                        }
                        if (id.equals("228980") || name.toLowerCase(Locale.ROOT).startsWith("steamworks common redistributables")) {
                            ignored.add(new IgnoredEntry(name, "Shared runtime / redistributable"));
                            continue;
                        }
                        if (id.equals("431960")) {
                            ignored.add(new IgnoredEntry(name, "Non-game software / utility"));
                            continue;
                        }
                        Path common = apps.resolve("common").toAbsolutePath().normalize();
                        Path folder = common.resolve(dir).normalize();
                        if (!folder.startsWith(common) || folder.equals(common) || !Files.isDirectory(folder)) {
                            ignored.add(new IgnoredEntry(name, "Install directory missing"));
                            continue;
                        }
                        String flags = ManifestParser.str(m, "StateFlags");
                        if (!flags.isBlank() && (Long.parseLong(flags) & 4) == 0) {
                            ignored.add(new IgnoredEntry(name, "StateFlags=" + flags + " (incomplete)"));
                            continue;
                        }
                        appIds.add(id);
                        installDirs.add(folder.toString());
                        detected++;
                    } catch (Exception e) {
                        invalidManifests.add(f.getFileName() + ": " + e.getMessage());
                    }
                }
            } catch (IOException e) {
                errors.add("Steam (" + apps + "): " + e.getMessage());
            }
        }

        boolean launcherFound = !existingRoots.isEmpty();
        Health health;
        if (!errors.isEmpty()) health = Health.ERROR;
        else if (!launcherFound) health = Health.INACTIVE;
        else if (!invalidManifests.isEmpty() || !warnings.isEmpty()) health = Health.WARNING;
        else health = Health.SUCCESS;

        List<String> allWarnings = new ArrayList<>(warnings);
        invalidManifests.forEach(m -> allWarnings.add("Invalid manifest: " + m));

        SteamDetails details = new SteamDetails(
                existingRoots.stream().map(Path::toString).toList(),
                vdfs,
                libs.stream().map(Path::toString).toList(),
                acfFiles,
                appIds,
                installDirs,
                invalidManifests,
                ignored
        );

        long durationMs = (System.nanoTime() - start) / 1_000_000L;
        return new PlatformReport(
                "Steam", health, DetectorKind.IMPLEMENTED, launcherFound, detected > 0,
                searched, libs.stream().map(Path::toString).toList(), acfFiles,
                detected, now, durationMs, List.copyOf(allWarnings), List.copyOf(errors),
                details, null, null, null, null
        );
    }

    static PlatformReport inspectEpic(Path manifestsDir) {
        long start = System.nanoTime();
        Instant now = Instant.now();

        List<String> searched = List.of(manifestsDir.toString());
        boolean launcherFound = Files.isDirectory(manifestsDir);
        List<String> itemFiles = new ArrayList<>();
        List<String> gameNames = new ArrayList<>();
        List<String> installDirs = new ArrayList<>();
        List<String> executables = new ArrayList<>();
        List<String> invalidManifests = new ArrayList<>();
        List<IgnoredEntry> ignored = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        int detected = 0;

        if (launcherFound) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(manifestsDir, "*.item")) {
                for (Path f : files) {
                    itemFiles.add(f.toString());
                    try {
                        Map<String, Object> m = ManifestParser.json(br.com.gameorbit.Detector.readManifest(f));
                        String id = ManifestParser.str(m, "AppName");
                        String name = ManifestParser.str(m, "DisplayName");
                        String loc = ManifestParser.str(m, "InstallLocation");
                        String exe = ManifestParser.str(m, "LaunchExecutable");
                        if (id.isBlank() || name.isBlank() || loc.isBlank()) {
                            invalidManifests.add(f.getFileName() + ": missing AppName/DisplayName/InstallLocation");
                            continue;
                        }
                        if (Boolean.TRUE.equals(m.get("bIsIncompleteInstall"))) {
                            ignored.add(new IgnoredEntry(name, "Incomplete installation"));
                            continue;
                        }
                        if (Boolean.TRUE.equals(m.get("bIsDLC"))) {
                            ignored.add(new IgnoredEntry(name, "DLC entry"));
                            continue;
                        }
                        String main = ManifestParser.str(m, "MainGameAppName");
                        if (!main.isBlank() && !main.equals(id)) {
                            ignored.add(new IgnoredEntry(name, "Secondary entry for " + main));
                            continue;
                        }
                        Path folder = Path.of(loc).toAbsolutePath().normalize();
                        if (!Files.isDirectory(folder)) {
                            ignored.add(new IgnoredEntry(name, "Install directory missing"));
                            continue;
                        }
                        Path executable = folder.resolve(exe).normalize();
                        if (exe.isBlank() || !executable.startsWith(folder) || !Files.isRegularFile(executable)) {
                            ignored.add(new IgnoredEntry(name, "Executable missing"));
                            continue;
                        }
                        gameNames.add(name);
                        installDirs.add(folder.toString());
                        executables.add(executable.toString());
                        detected++;
                    } catch (Exception e) {
                        invalidManifests.add(f.getFileName() + ": " + e.getMessage());
                    }
                }
            } catch (IOException e) {
                errors.add("Epic (" + manifestsDir + "): " + e.getMessage());
            }
        }

        Health health;
        if (!errors.isEmpty()) health = Health.ERROR;
        else if (!launcherFound) health = Health.INACTIVE;
        else if (!invalidManifests.isEmpty()) health = Health.WARNING;
        else health = Health.SUCCESS;

        List<String> warnings = invalidManifests.stream().map(m -> "Invalid manifest: " + m).toList();
        EpicDetails details = new EpicDetails(
                launcherFound ? List.of(manifestsDir.toString()) : List.of(),
                itemFiles, gameNames, installDirs, executables, invalidManifests, ignored
        );

        long durationMs = (System.nanoTime() - start) / 1_000_000L;
        return new PlatformReport(
                "Epic Games", health, DetectorKind.IMPLEMENTED, launcherFound, detected > 0,
                searched, installDirs, itemFiles,
                detected, now, durationMs, warnings, List.copyOf(errors),
                null, details, null, null, null
        );
    }

    static PlatformReport inspectRiot(Path riotProgramData, File[] drives, List<Path> customSearchDirs) {
        long start = System.nanoTime();
        Instant now = Instant.now();
        List<String> searched = new ArrayList<>();
        List<String> manifests = new ArrayList<>();
        List<String> installPaths = new ArrayList<>();
        List<String> productIds = new ArrayList<>();
        List<String> executables = new ArrayList<>();
        List<IgnoredEntry> ignored = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        String clientPath = "";
        if (riotProgramData != null) {
            searched.add(riotProgramData.toString());
            Path installsJson = riotProgramData.resolve("RiotClientInstalls.json");
            if (Files.isRegularFile(installsJson)) {
                manifests.add(installsJson.toString());
                try {
                    Map<String, Object> root = ManifestParser.json(Detector.readManifest(installsJson));
                    String rc = ManifestParser.str(root, "rc_live");
                    if (rc.isBlank()) rc = ManifestParser.str(root, "rc_default");
                    if (!rc.isBlank() && Files.isRegularFile(Path.of(rc))) {
                        clientPath = Path.of(rc).toAbsolutePath().normalize().toString();
                    }
                } catch (Exception e) {
                    warnings.add("RiotClientInstalls.json: " + e.getMessage());
                }
            }
            Path metaDir = riotProgramData.resolve("Metadata");
            if (Files.isDirectory(metaDir)) {
                searched.add(metaDir.toString());
                try (DirectoryStream<Path> entries = Files.newDirectoryStream(metaDir)) {
                    for (Path entry : entries) {
                        if (!Files.isDirectory(entry)) continue;
                        String folderName = entry.getFileName().toString();
                        if (folderName.equalsIgnoreCase("Riot Client")
                                || folderName.equalsIgnoreCase("RiotGamesApi")
                                || folderName.endsWith(".game_patch")) {
                            continue;
                        }
                        Path yaml = entry.resolve(folderName + ".product_settings.yaml");
                        if (Files.isRegularFile(yaml)) manifests.add(yaml.toString());
                        boolean okMarker = Files.isRegularFile(entry.resolve(folderName + ".ok"))
                                || Files.isRegularFile(entry.resolve(folderName + ".manifest"))
                                || Files.isRegularFile(entry.resolve(folderName + ".db"));
                        if (!Files.isRegularFile(yaml) || !okMarker) {
                            ignored.add(new IgnoredEntry(folderName, "Preview or incomplete metadata"));
                        }
                    }
                } catch (IOException e) {
                    errors.add("Riot Metadata: " + e.getMessage());
                }
            }
        }

        if (drives != null) {
            for (File drive : drives) {
                Path base = drive.toPath().resolve("Riot Games");
                searched.add(base.toString());
                if (clientPath.isBlank()) {
                    Path client = base.resolve("Riot Client/RiotClientServices.exe");
                    if (Files.isRegularFile(client)) clientPath = client.toAbsolutePath().normalize().toString();
                }
            }
        }
        if (customSearchDirs != null) {
            for (Path custom : customSearchDirs) {
                if (custom != null) searched.add(custom.toString());
            }
        }

        List<Game> detected = RiotDetector.riot(riotProgramData, drives, customSearchDirs, warnings::add);
        for (Game g : detected) {
            productIds.add(g.id());
            if (!g.folder().isBlank()) installPaths.add(g.folder());
            if (!g.executable().isBlank()) executables.add(g.executable());
        }

        boolean clientFound = !clientPath.isBlank() || !detected.isEmpty();
        Health health = !errors.isEmpty() ? Health.ERROR : !clientFound ? Health.INACTIVE : !warnings.isEmpty() ? Health.WARNING : Health.SUCCESS;
        RiotDetails riotDetails = new RiotDetails(
                clientPath,
                riotProgramData == null ? List.of() : List.of(riotProgramData.resolve("Metadata").toString()),
                List.copyOf(productIds),
                List.copyOf(installPaths),
                List.copyOf(executables),
                List.copyOf(ignored)
        );
        long durationMs = (System.nanoTime() - start) / 1_000_000L;
        return new PlatformReport(
                "Riot Games", health, DetectorKind.IMPLEMENTED, clientFound, !detected.isEmpty(),
                List.copyOf(searched), List.copyOf(installPaths), List.copyOf(manifests),
                detected.size(), now, durationMs, List.copyOf(warnings), List.copyOf(errors),
                null, null, riotDetails, null, null
        );
    }

    static PlatformReport inspectLoadingBay(Library library, File[] drives, List<Path> customSearchDirs) {
        long start = System.nanoTime();
        Instant now = Instant.now();
        List<String> searched = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<String> gameIds = new ArrayList<>();
        List<String> gameNames = new ArrayList<>();
        List<String> installPaths = new ArrayList<>();
        List<String> executables = new ArrayList<>();
        List<IgnoredEntry> ignored = new ArrayList<>();

        String launcherPath = "";
        for (String cand : List.of(
                Detector.env("ProgramFiles", "LoadingBay/LoadingBayLauncher.exe"),
                Detector.env("ProgramFiles(x86)", "LoadingBay/LoadingBayLauncher.exe")
        )) {
            Path p = Path.of(cand);
            if (Files.isRegularFile(p)) {
                launcherPath = p.toAbsolutePath().normalize().toString();
                break;
            }
        }
        String defaultPath = WindowsRegistry.registryValue("HKCU\\Software\\LoadingBay\\LoadingBayInstaller\\setting", "defaultGamePath");
        if (!defaultPath.isBlank()) searched.add(defaultPath);
        if (drives != null) {
            for (File d : drives) searched.add(d.toPath().resolve("Loading Bay Games").toString());
        }
        if (customSearchDirs != null) {
            for (Path custom : customSearchDirs) {
                if (custom != null) searched.add(custom.toString());
            }
        }

        List<Game> games = new ArrayList<>();
        if (library != null) {
            for (Game g : library.snapshot()) {
                if ("Loading Bay".equals(g.platform()) && g.installed()) {
                    games.add(g);
                }
            }
        }
        for (Game g : games) {
            gameIds.add(g.id());
            gameNames.add(g.name());
            if (!g.folder().isBlank()) installPaths.add(g.folder());
            if (!g.executable().isBlank()) executables.add(g.executable());
        }
        for (String dirStr : searched) {
            try {
                Path dir = Path.of(dirStr);
                if (!Files.isDirectory(dir)) continue;
                try (DirectoryStream<Path> children = Files.newDirectoryStream(dir)) {
                    for (Path child : children) {
                        if (!Files.isDirectory(child)) continue;
                        String norm = child.toAbsolutePath().normalize().toString();
                        boolean matched = installPaths.stream().anyMatch(p -> p.equalsIgnoreCase(norm));
                        if (!matched && (dirStr.toLowerCase(Locale.ROOT).contains("loading bay") || Files.isDirectory(child.resolve("loadingbay")))) {
                            ignored.add(new IgnoredEntry(child.getFileName().toString(), "No valid game executable found"));
                        }
                    }
                }
            } catch (Exception ignoredEx) {}
        }

        boolean launcherFound = !launcherPath.isBlank() || !games.isEmpty();
        Health health = !launcherFound ? Health.INACTIVE : !warnings.isEmpty() ? Health.WARNING : Health.SUCCESS;
        LoadingBayDetails details = new LoadingBayDetails(
                launcherPath, List.copyOf(searched), List.copyOf(gameIds),
                List.copyOf(gameNames), List.copyOf(executables), List.copyOf(ignored)
        );
        long durationMs = (System.nanoTime() - start) / 1_000_000L;
        return new PlatformReport(
                "Loading Bay", health, DetectorKind.IMPLEMENTED, launcherFound, !games.isEmpty(),
                List.copyOf(searched), List.copyOf(installPaths), List.of(),
                games.size(), now, durationMs, List.copyOf(warnings), List.of(),
                null, null, null, details, null
        );
    }

    static PlatformReport inspectXbox(Library library, File[] drives, List<Path> customSearchDirs, boolean liveHostStore) {
        long start = System.nanoTime();
        Instant now = Instant.now();
        XboxStoreDetector.XboxScanResult scan = liveHostStore
                ? XboxStoreDetector.xboxAndStore(customSearchDirs == null ? List.of() : customSearchDirs)
                : XboxStoreDetector.xboxAndStore(drives, customSearchDirs == null ? List.of() : customSearchDirs,
                        null, List.of(), List.of(), List.of());

        List<String> installPaths = new ArrayList<>();
        List<String> appIds = new ArrayList<>();
        List<String> executables = new ArrayList<>();
        for (Game g : scan.games()) {
            if (!g.folder().isBlank()) installPaths.add(g.folder());
            if (!g.launchUri().isBlank()) appIds.add(g.launchUri());
            if (!g.executable().isBlank()) executables.add(g.executable());
        }
        int totalCount = scan.games().size();
        if (library != null) {
            for (Game g : library.snapshot()) {
                if ("Xbox".equals(g.platform()) && g.manual() && g.installed()) {
                    totalCount++;
                    if (!g.folder().isBlank()) installPaths.add(g.folder());
                    if (!g.executable().isBlank()) executables.add(g.executable());
                }
            }
        }
        List<IgnoredEntry> ignored = scan.ignoredApps().stream()
                .limit(20)
                .map(i -> new IgnoredEntry(i.name(), i.reason()))
                .toList();
        boolean launcherFound = !scan.detectedPackages().isEmpty() || totalCount > 0;
        Health health = !launcherFound ? Health.INACTIVE : !scan.warnings().isEmpty() ? Health.WARNING : Health.SUCCESS;
        XboxDetails details = new XboxDetails(
                scan.searchedDirs(),
                scan.detectedPackages(),
                List.copyOf(appIds),
                List.copyOf(executables),
                ignored
        );
        long durationMs = (System.nanoTime() - start) / 1_000_000L;
        return new PlatformReport(
                "Xbox", health, DetectorKind.IMPLEMENTED, launcherFound, totalCount > 0,
                scan.searchedDirs(), List.copyOf(installPaths), List.of(),
                totalCount, now, durationMs, scan.warnings(), List.of(),
                null, null, null, null, details
        );
    }

    static PlatformReport inspectLocal(Library library, Path robloxVersions) {
        long start = System.nanoTime();
        Instant now = Instant.now();

        List<String> searched = List.of(robloxVersions.toString());
        List<String> installPaths = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        boolean robloxFound = false;
        int robloxCount = 0;
        if (Files.isDirectory(robloxVersions)) {
            try (Stream<Path> paths = Files.list(robloxVersions)) {
                Optional<Path> latest = paths
                        .map(p -> p.resolve("RobloxPlayerBeta.exe"))
                        .filter(Files::isRegularFile)
                        .findFirst();
                if (latest.isPresent()) {
                    robloxFound = true;
                    robloxCount = 1;
                    installPaths.add(latest.get().getParent().toString());
                }
            } catch (IOException e) {
                errors.add("Roblox: " + e.getMessage());
            }
        }

        int manualCount = 0;
        if (library != null) {
            for (Game g : library.snapshot()) {
                if (g.manual()) {
                    manualCount++;
                    if (!g.folder().isBlank()) installPaths.add(g.folder());
                }
            }
        }

        if (robloxFound) {
            warnings.add("Roblox sub-detector active inside Local games (1 installation found).");
        }
        int total = manualCount + robloxCount;
        Health health = !errors.isEmpty() ? Health.ERROR : (total > 0 ? Health.SUCCESS : Health.INACTIVE);

        long durationMs = (System.nanoTime() - start) / 1_000_000L;
        return new PlatformReport(
                "Local", health, DetectorKind.IMPLEMENTED, robloxFound || manualCount > 0, total > 0,
                searched, installPaths, List.of(),
                total, now, durationMs, warnings, errors, null, null, null, null, null
        );
    }

    private static PlatformReport unimplemented(String platform) {
        return new PlatformReport(
                platform, Health.INACTIVE, DetectorKind.NOT_IMPLEMENTED, false, false,
                List.of(), List.of(), List.of(),
                0, Instant.now(), 0L, List.of(), List.of(), null, null, null, null, null
        );
    }

    private static void addPath(Set<Path> roots, String value) {
        if (value != null && !value.isBlank()) {
            try {
                roots.add(Path.of(value).toAbsolutePath().normalize());
            } catch (InvalidPathException ignored) {
            }
        }
    }
}
