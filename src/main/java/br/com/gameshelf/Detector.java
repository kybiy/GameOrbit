package br.com.gameshelf;

import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.io.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Stream;

/** Cada detector pode ser expandido sem alterar a interface ou o contador. */
public final class Detector {
    private Detector() {}

    public static final Set<String> ALL_DETECTED_PLATFORMS = Set.of(
            "Steam", "Epic Games", "Roblox", "Riot Games", "Loading Bay", "Xbox"
    );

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

    public record LoadingBayRegistryEntry(
            String gameId,
            String displayName,
            Path installPath,
            String startupPath,
            String runningProcessNames
    ) {}

    public record StoreApp(String name, String packageFamilyName, String aumid, String installLocation) {}

    public record XboxScanResult(
            List<Game> games,
            List<String> searchedDirs,
            List<String> detectedPackages,
            List<IgnoredEntry> ignoredApps,
            List<String> warnings
    ) {}

    public record IgnoredEntry(String name, String reason) {}

    private static volatile List<StoreApp> cachedStoreApps;
    private static volatile long cachedStoreAppsAtMs;
    private static final long STORE_CACHE_TTL_MS = 60_000L;

    private static final Set<String> NON_GAME_PACKAGE_PREFIXES = Set.of(
            "microsoft.gamingapp", "microsoft.gamingservices", "microsoft.xboxgamingoverlay",
            "microsoft.xboxgamecallableui", "microsoft.xboxidentityprovider",
            "microsoft.xboxspeechtotextoverlay", "microsoft.xbox.tcui",
            "microsoft.windowsstore", "microsoft.windowscalculator", "microsoft.windows.photos",
            "microsoft.storepurchaseapp", "microsoft.desktopappinstaller", "microsoft.windowsterminal",
            "microsoft.screensketch", "microsoft.paint", "microsoft.windowsnotepad",
            "microsoft.windowscamera", "microsoft.windowsalarms", "microsoft.windowsmaps",
            "microsoft.windowssoundrecorder", "microsoft.windowsfeedbackhub",
            "microsoft.gethelp", "microsoft.getstarted", "microsoft.todos", "microsoft.people",
            "microsoft.yourphone", "microsoft.zunevideo", "microsoft.zunemusic",
            "microsoft.microsoftedge", "microsoft.copilot", "microsoft.bing",
            "microsoft.outlook", "microsoft.teams", "microsoft.powerautomate",
            "microsoft.onedrive", "microsoft.vclibs", "microsoft.ui.", "microsoft.net.",
            "microsoft.directx", "microsoft.services.", "microsoft.heif", "microsoft.vp9",
            "microsoft.webmedia", "microsoft.webp", "microsoft.rawimage", "microsoft.av1",
            "microsoft.mpeg2", "clipchamp.", "appup.", "nvidiacorp.", "realteksemiconductor",
            "advancedmicrodevices", "asus"
    );

    private static final Map<String, String> KNOWN_STORE_GAMES = Map.ofEntries(
            Map.entry("microsoft.microsoftsolitairecollection", "Solitaire & Casual Games"),
            Map.entry("microsoft.minecraftdungeons", "Minecraft Dungeons"),
            Map.entry("microsoft.minecraftlegends", "Minecraft Legends"),
            Map.entry("microsoft.seaofthieves", "Sea of Thieves"),
            Map.entry("microsoft.delta", "Halo Infinite"),
            Map.entry("microsoft.624f8b84b80", "Forza Horizon 5")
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

    public static Result scan() {
        return scan(List.of());
    }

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

    public static Result scan(List<Path> customSearchDirs) {
        List<Path> customDirs = normalizeDirs(customSearchDirs);
        List<Game> out = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        Set<String> healthyPlatforms = new LinkedHashSet<>();
        Set<Path> unavailableRoots = new LinkedHashSet<>();
        Set<String> uncertainIds = new LinkedHashSet<>();
        Consumer<String> warn = errors::add;

        AtomicBoolean steamHealthy = new AtomicBoolean(true);
        for (Path root : steamRoots(customDirs)) {
            try {
                out.addAll(steam(root, warn, unavailableRoots, uncertainIds, steamHealthy));
            } catch (Exception e) {
                steamHealthy.set(false);
                warn.accept("Steam: " + e.getMessage());
            }
        }
        if (steamHealthy.get()) healthyPlatforms.add("Steam");

        AtomicBoolean epicHealthy = new AtomicBoolean(true);
        try {
            out.addAll(epic(Path.of(env("ProgramData", "Epic/EpicGamesLauncher/Data/Manifests")),
                    warn, unavailableRoots, uncertainIds, epicHealthy));
        } catch (Exception e) {
            epicHealthy.set(false);
            warn.accept("Epic: " + e.getMessage());
        }
        if (epicHealthy.get()) healthyPlatforms.add("Epic Games");

        try {
            out.addAll(roblox(Path.of(env("LOCALAPPDATA", "Roblox/Versions"))));
            healthyPlatforms.add("Roblox");
        } catch (Exception e) {
            warn.accept("Roblox: " + e.getMessage());
        }

        AtomicBoolean riotHealthy = new AtomicBoolean(true);
        try {
            out.addAll(riot(Path.of(env("ProgramData", "Riot Games")), File.listRoots(), customDirs,
                    warn, unavailableRoots, uncertainIds, riotHealthy));
        } catch (Exception e) {
            riotHealthy.set(false);
            warn.accept("Riot: " + e.getMessage());
        }
        if (riotHealthy.get()) healthyPlatforms.add("Riot Games");

        AtomicBoolean lbHealthy = new AtomicBoolean(true);
        try {
            out.addAll(loadingBay(customDirs, warn, unavailableRoots, uncertainIds, lbHealthy));
        } catch (Exception e) {
            lbHealthy.set(false);
            warn.accept("Loading Bay: " + e.getMessage());
        }
        if (lbHealthy.get()) healthyPlatforms.add("Loading Bay");

        try {
            XboxScanResult xbox = xboxAndStore(customDirs);
            out.addAll(xbox.games());
            xbox.warnings().forEach(warn);
            if (xbox.warnings().isEmpty()) {
                healthyPlatforms.add("Xbox");
            }
        } catch (Exception e) {
            warn.accept("Xbox: " + e.getMessage());
        }

        Map<String, Game> unique = new LinkedHashMap<>();
        out.forEach(g -> unique.putIfAbsent(g.id(), g));
        return new Result(
                List.copyOf(unique.values()),
                List.copyOf(errors),
                Set.copyOf(healthyPlatforms),
                Set.copyOf(unavailableRoots),
                Set.copyOf(uncertainIds)
        );
    }

    public static String env(String key, String suffix) {
        String base = System.getenv(key);
        return base == null || base.isBlank()
                ? Path.of(System.getProperty("user.home"), ".gameshelf-nonexistent", key, suffix).toString()
                : Path.of(base, suffix).toString();
    }

    public static String registryValue(String key, String name) {
        if (!System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("windows")) return "";
        try {
            Process p = new ProcessBuilder("reg", "query", key, "/v", name).redirectErrorStream(true).start();
            if (!p.waitFor(3, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return "";
            }
            String output = new String(p.getInputStream().readAllBytes(), java.nio.charset.Charset.defaultCharset());
            for (String line : output.split("\\R")) {
                String[] parts = line.trim().split("\\s{2,}", 3);
                if (parts.length == 3 && parts[0].equalsIgnoreCase(name)) return cleanRegistryText(parts[2]);
            }
        } catch (Exception ignored) {}
        return "";
    }

    public static Map<String, String> registryValues(String key) {
        if (!System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("windows")) return Map.of();
        Map<String, String> out = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        try {
            Process p = new ProcessBuilder("reg", "query", key).redirectErrorStream(true).start();
            if (!p.waitFor(3, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return Map.of();
            }
            String output = new String(p.getInputStream().readAllBytes(), java.nio.charset.Charset.defaultCharset());
            for (String line : output.split("\\R")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.toLowerCase(Locale.ROOT).startsWith("hkey_")) continue;
                String[] parts = trimmed.split("\\s{2,}", 3);
                if (parts.length == 3 && !parts[0].isBlank()) {
                    out.put(parts[0].trim(), cleanRegistryText(parts[2]));
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static List<String> registrySubkeys(String key) {
        if (!System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("windows")) return List.of();
        List<String> out = new ArrayList<>();
        String prefix = key.toLowerCase(Locale.ROOT) + "\\";
        try {
            Process p = new ProcessBuilder("reg", "query", key).redirectErrorStream(true).start();
            if (!p.waitFor(3, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return List.of();
            }
            String output = new String(p.getInputStream().readAllBytes(), java.nio.charset.Charset.defaultCharset());
            for (String line : output.split("\\R")) {
                String trimmed = line.trim();
                if (trimmed.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                    out.add(trimmed);
                }
            }
        } catch (Exception ignored) {}
        return List.copyOf(out);
    }

    static String cleanRegistryText(String raw) {
        if (raw == null) return "";
        int cut = raw.length();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\0' || (c < 0x20 && c != '\t')) {
                cut = i;
                break;
            }
        }
        return raw.substring(0, cut).strip();
    }

    private static void add(Set<Path> roots, String value) {
        if (value != null && !value.isBlank()) {
            try {
                roots.add(Path.of(value).toAbsolutePath().normalize());
            } catch (InvalidPathException ignored) {}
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
                } catch (Exception ignored) {}
            }
        }
        return List.copyOf(out);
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

    static List<Game> roblox(Path versions) throws IOException {
        if (!Files.isDirectory(versions)) return List.of();
        try (Stream<Path> paths = Files.list(versions)) {
            Optional<Path> latest = paths.map(p -> p.resolve("RobloxPlayerBeta.exe")).filter(Files::isRegularFile).max(Comparator.comparingLong(Detector::modified));
            return latest.map(p -> List.of(new Game("roblox:player", "Roblox", "Local", versions.toAbsolutePath().normalize().toString(), p.toAbsolutePath().normalize().toString(), "https://www.roblox.com/games", true, "", 0, false))).orElse(List.of());
        }
    }

    private static long modified(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (IOException e) {
            return 0;
        }
    }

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
                            if ((installDir == null || !Files.isDirectory(installDir)) && product.equals("teamfighttactics")) {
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
                        } catch (Exception ignored) {}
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
        } catch (IOException ignored) {}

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
        return lower.matches(".*(crash|reporter|unins|uninstall|setup|installer|redist|launcher|bootstrap|anticheat|anti-cheat|easyanticheat|battleye|cefsubprocess|updater|prereq|diagnose|arm64ec).*");
    }

    public static XboxScanResult xboxAndStore(List<Path> customDirs) {
        List<String> warnings = new ArrayList<>();
        List<StoreApp> storeApps = queryStoreApps(warnings);
        Path appDataMinecraft = Path.of(env("APPDATA", ".minecraft"));
        List<Path> standaloneLaunchers = List.of(
                Path.of(env("ProgramFiles(x86)", "Minecraft Launcher/MinecraftLauncher.exe")),
                Path.of(env("ProgramFiles", "Minecraft Launcher/MinecraftLauncher.exe"))
        );
        return xboxAndStore(File.listRoots(), customDirs, appDataMinecraft, standaloneLaunchers, storeApps, warnings);
    }

    public static XboxScanResult xboxAndStore(
            File[] drives,
            List<Path> customDirs,
            Path appDataMinecraft,
            List<Path> standaloneLaunchers,
            List<StoreApp> storeApps,
            List<String> externalWarnings
    ) {
        Map<String, Game> byId = new LinkedHashMap<>();
        List<String> searchedDirs = new ArrayList<>();
        List<String> detectedPackages = new ArrayList<>();
        List<IgnoredEntry> ignoredApps = new ArrayList<>();
        List<String> warnings = new ArrayList<>(externalWarnings == null ? List.of() : externalWarnings);

        List<StoreApp> apps = storeApps == null ? List.of() : storeApps;
        Map<String, StoreApp> byPackageName = new HashMap<>();
        for (StoreApp app : apps) {
            if (app != null && app.name() != null && !app.name().isBlank()) {
                byPackageName.putIfAbsent(app.name().toLowerCase(Locale.ROOT), app);
            }
        }

        String minecraftLauncherAumid = "";
        Path minecraftLauncherFolder = null;
        StoreApp launcherPkg = byPackageName.get("microsoft.4297127d64ec6");
        if (launcherPkg != null) {
            minecraftLauncherAumid = launcherPkg.aumid();
            if (!launcherPkg.installLocation().isBlank()) {
                minecraftLauncherFolder = Path.of(launcherPkg.installLocation());
            }
            detectedPackages.add(launcherPkg.packageFamilyName());
        }

        // Layer 1: <Drive>:\XboxGames and custom directories
        Set<Path> xboxRoots = new LinkedHashSet<>();
        if (drives != null) {
            for (File drive : drives) xboxRoots.add(drive.toPath().resolve("XboxGames"));
        }
        for (Path custom : normalizeDirs(customDirs)) {
            xboxRoots.add(custom);
            xboxRoots.add(custom.resolve("XboxGames"));
        }

        for (Path root : xboxRoots) {
            searchedDirs.add(root.toString());
            if (!Files.isDirectory(root)) continue;
            try (DirectoryStream<Path> dirs = Files.newDirectoryStream(root)) {
                for (Path gameRoot : dirs) {
                    if (!Files.isDirectory(gameRoot)) continue;
                    String dirName = gameRoot.getFileName().toString();
                    if (dirName.equalsIgnoreCase("GameSave")) continue;
                    Path contentDir = Files.isDirectory(gameRoot.resolve("Content")) ? gameRoot.resolve("Content") : gameRoot;
                    Path cfg = contentDir.resolve("MicrosoftGame.Config");
                    if (!Files.isRegularFile(cfg)) continue;
                    try {
                        String xml = readManifest(cfg);
                        String identityName = extractXmlAttribute(xml, "Identity", "Name");
                        String displayName = extractXmlAttribute(xml, "ShellVisuals", "DefaultDisplayName");
                        if (displayName.isBlank()) displayName = dirName;
                        String exeName = extractXmlAttribute(xml, "Executable", "Name");
                        if (identityName.equalsIgnoreCase("Microsoft.4297127D64EC6")) {
                            if (minecraftLauncherFolder == null) minecraftLauncherFolder = contentDir;
                            if (minecraftLauncherAumid.isBlank()) {
                                minecraftLauncherAumid = "Microsoft.4297127D64EC6_8wekyb3d8bbwe!Minecraft";
                            }
                            continue;
                        }
                        StoreApp matchedApp = identityName.isBlank() ? null : byPackageName.get(identityName.toLowerCase(Locale.ROOT));
                        String aumid = matchedApp != null ? matchedApp.aumid() : "";
                        Path exePath = !exeName.isBlank() && Files.isRegularFile(contentDir.resolve(exeName))
                                ? contentDir.resolve(exeName).toAbsolutePath().normalize()
                                : findRealGameExecutable(contentDir, List.of(), 4);
                        if (exePath == null && aumid.isBlank()) {
                            ignoredApps.add(new IgnoredEntry(displayName, "Missing executable and AUMID"));
                            continue;
                        }
                        String id = "xbox:" + slug(identityName.isBlank() ? displayName : identityName);
                        String launchUri = aumid.isBlank() ? "" : "shell:AppsFolder\\" + aumid;
                        if (matchedApp != null) detectedPackages.add(matchedApp.packageFamilyName());
                        byId.putIfAbsent(id, new Game(
                                id, displayName, "Xbox",
                                contentDir.toAbsolutePath().normalize().toString(),
                                exePath == null ? "" : exePath.toString(),
                                launchUri, true, "", 0, false
                        ));
                    } catch (Exception e) {
                        warnings.add("XboxGames (" + dirName + "): " + e.getMessage());
                    }
                }
            } catch (IOException | SecurityException e) {
                warnings.add("XboxGames (" + root + "): " + e.getMessage());
            }
        }

        // Layer 2: Minecraft editions and standalone Launcher
        Path standaloneLauncherExe = null;
        if (standaloneLaunchers != null) {
            for (Path cand : standaloneLaunchers) {
                if (cand != null && Files.isRegularFile(cand)) {
                    standaloneLauncherExe = cand.toAbsolutePath().normalize();
                    break;
                }
            }
        }
        boolean launcherPresent = !minecraftLauncherAumid.isBlank()
                || (minecraftLauncherFolder != null && Files.isDirectory(minecraftLauncherFolder))
                || standaloneLauncherExe != null;
        String launcherUri = minecraftLauncherAumid.isBlank() ? "" : "shell:AppsFolder\\" + minecraftLauncherAumid;
        String launcherExeStr = standaloneLauncherExe != null ? standaloneLauncherExe.toString() : "";

        boolean javaInstalled = hasMinecraftJavaEdition(appDataMinecraft);
        if (javaInstalled && appDataMinecraft != null) {
            searchedDirs.add(appDataMinecraft.toString());
            byId.put("xbox:minecraft_java", new Game(
                    "xbox:minecraft_java",
                    "Minecraft: Java Edition",
                    "Xbox",
                    appDataMinecraft.toAbsolutePath().normalize().toString(),
                    launcherExeStr,
                    launcherUri,
                    true, "", 0, false
            ));
        }

        StoreApp bedrockApp = byPackageName.getOrDefault("microsoft.minecraftuwp", byPackageName.get("microsoft.minecraftwindowsbeta"));
        if (bedrockApp != null && !bedrockApp.aumid().isBlank()) {
            detectedPackages.add(bedrockApp.packageFamilyName());
            String folder = bedrockApp.installLocation().isBlank() ? "" : bedrockApp.installLocation();
            String exe = folder.isBlank() ? "Minecraft.Windows.exe"
                    : Path.of(folder).resolve("Minecraft.Windows.exe").toString();
            byId.put("xbox:minecraft_bedrock", new Game(
                    "xbox:minecraft_bedrock",
                    "Minecraft: Bedrock Edition",
                    "Xbox",
                    folder,
                    exe,
                    "shell:AppsFolder\\" + bedrockApp.aumid(),
                    true, "", 0, false
            ));
        }

        if (launcherPresent && !javaInstalled && bedrockApp == null) {
            String folder = minecraftLauncherFolder != null
                    ? minecraftLauncherFolder.toAbsolutePath().normalize().toString()
                    : (standaloneLauncherExe != null ? standaloneLauncherExe.getParent().toString() : "");
            byId.put("xbox:minecraft_launcher", new Game(
                    "xbox:minecraft_launcher",
                    "Minecraft Launcher",
                    "Xbox",
                    folder,
                    launcherExeStr,
                    launcherUri,
                    true, "", 0, false
            ));
        }

        // Layer 3: Other Microsoft Store / Xbox App games (excluding non-games)
        for (StoreApp app : apps) {
            if (app == null || app.name() == null || app.name().isBlank()) continue;
            String lowerName = app.name().toLowerCase(Locale.ROOT);
            if (lowerName.equals("microsoft.4297127d64ec6")
                    || lowerName.equals("microsoft.minecraftuwp")
                    || lowerName.equals("microsoft.minecraftwindowsbeta")) {
                continue;
            }
            if (isNonGameStorePackage(lowerName)) {
                ignoredApps.add(new IgnoredEntry(app.name(), "System or non-game Store package"));
                continue;
            }
            if (app.aumid() == null || app.aumid().isBlank()) continue;

            String knownTitle = KNOWN_STORE_GAMES.get(lowerName);
            String installLoc = app.installLocation() == null ? "" : app.installLocation();
            boolean hasGdkConfig = false;
            String cfgExe = "";
            if (!installLoc.isBlank()) {
                try {
                    Path cfg = Path.of(installLoc).resolve("MicrosoftGame.Config");
                    if (Files.isRegularFile(cfg)) {
                        hasGdkConfig = true;
                        String xml = readManifest(cfg);
                        if (knownTitle == null) {
                            String xmlTitle = extractXmlAttribute(xml, "ShellVisuals", "DefaultDisplayName");
                            if (!xmlTitle.isBlank()) knownTitle = xmlTitle;
                        }
                        cfgExe = extractXmlAttribute(xml, "Executable", "Name");
                    }
                } catch (Exception ignoredEx) {}
            }
            if (knownTitle == null && !hasGdkConfig) {
                ignoredApps.add(new IgnoredEntry(app.name(), "Unclassified Store app"));
                continue;
            }
            String id = "xbox:" + slug(lowerName);
            if (byId.containsKey(id)) continue;
            String exe = (!installLoc.isBlank() && !cfgExe.isBlank())
                    ? Path.of(installLoc).resolve(cfgExe).toString()
                    : "";
            detectedPackages.add(app.packageFamilyName());
            byId.put(id, new Game(
                    id,
                    knownTitle,
                    "Xbox",
                    installLoc,
                    exe,
                    "shell:AppsFolder\\" + app.aumid(),
                    true, "", 0, false
            ));
        }

        return new XboxScanResult(
                List.copyOf(byId.values()),
                List.copyOf(searchedDirs),
                List.copyOf(detectedPackages),
                List.copyOf(ignoredApps),
                List.copyOf(warnings)
        );
    }

    static boolean hasMinecraftJavaEdition(Path appDataMinecraft) {
        if (appDataMinecraft == null || !Files.isDirectory(appDataMinecraft)) return false;
        Path versions = appDataMinecraft.resolve("versions");
        if (!Files.isDirectory(versions)) return false;
        try (DirectoryStream<Path> dirs = Files.newDirectoryStream(versions)) {
            for (Path verDir : dirs) {
                if (!Files.isDirectory(verDir)) continue;
                try (DirectoryStream<Path> files = Files.newDirectoryStream(verDir)) {
                    for (Path f : files) {
                        String n = f.getFileName().toString().toLowerCase(Locale.ROOT);
                        if (Files.isRegularFile(f) && (n.endsWith(".json") || n.endsWith(".jar"))) {
                            return true;
                        }
                    }
                } catch (IOException | SecurityException ignored) {}
            }
        } catch (IOException | SecurityException ignored) {}
        return false;
    }

    static boolean isNonGameStorePackage(String lowerPackageName) {
        for (String prefix : NON_GAME_PACKAGE_PREFIXES) {
            if (lowerPackageName.startsWith(prefix)) return true;
        }
        return false;
    }

    static String extractXmlAttribute(String xml, String tagName, String attrName) {
        if (xml == null || xml.isBlank()) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "<" + java.util.regex.Pattern.quote(tagName) + "\\b[^>]*\\b"
                        + java.util.regex.Pattern.quote(attrName) + "\\s*=\\s*\"([^\"]*)\"",
                java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL
        ).matcher(xml);
        return m.find() ? m.group(1).strip() : "";
    }

    private static String slug(String input) {
        String s = input.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._]+", "_").replaceAll("^_|_$", "");
        return s.isBlank() ? "app" : s;
    }

    static List<StoreApp> queryStoreApps(List<String> warnings) {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("windows")) return List.of();
        long now = System.currentTimeMillis();
        List<StoreApp> cached = cachedStoreApps;
        if (cached != null && (now - cachedStoreAppsAtMs) < STORE_CACHE_TTL_MS) {
            return cached;
        }
        String script = "[Console]::OutputEncoding=[System.Text.Encoding]::UTF8;"
                + "$apps=@{};"
                + "Get-StartApps|ForEach-Object{if($_.AppID -like '*!*'){$p=$_.AppID.Split('!')[0];if(-not $apps.ContainsKey($p)){$apps[$p]=$_.AppID}}};"
                + "Get-AppxPackage|Where-Object{-not $_.IsFramework -and -not $_.IsResourcePackage}|ForEach-Object{"
                + "$p=$_.PackageFamilyName;$a=if($apps.ContainsKey($p)){$apps[$p]}else{''};"
                + "Write-Output ($_.Name+'|'+$p+'|'+$a+'|'+$_.InstallLocation)"
                + "}";
        List<StoreApp> out = new ArrayList<>();
        try {
            Process p = new ProcessBuilder(
                    "powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-Command", script
            ).redirectErrorStream(true).start();
            p.getOutputStream().close();
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            Thread reader = Thread.ofPlatform().daemon().start(() -> {
                try {
                    p.getInputStream().transferTo(buffer);
                } catch (IOException ignored) {}
            });
            if (!p.waitFor(8, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                reader.join(500);
                cachedStoreApps = List.of();
                cachedStoreAppsAtMs = System.currentTimeMillis();
                if (warnings != null) warnings.add("Microsoft Store query timed out");
                return cached != null ? cached : List.of();
            }
            reader.join(1000);
            String output = buffer.toString(java.nio.charset.StandardCharsets.UTF_8);
            for (String line : output.split("\\R")) {
                String[] parts = line.split("\\|", 4);
                if (parts.length == 4 && !parts[0].isBlank()) {
                    out.add(new StoreApp(parts[0].strip(), parts[1].strip(), parts[2].strip(), parts[3].strip()));
                }
            }
            cachedStoreApps = List.copyOf(out);
            cachedStoreAppsAtMs = System.currentTimeMillis();
        } catch (Exception e) {
            if (warnings != null) warnings.add("Microsoft Store query: " + e.getMessage());
        }
        return out;
    }
}
