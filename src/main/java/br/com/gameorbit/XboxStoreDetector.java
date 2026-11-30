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

/** Xbox / Microsoft Store: XboxGames (MicrosoftGame.Config), Store packages by AUMID, Minecraft Java/Bedrock. */
public final class XboxStoreDetector implements PlatformDetector {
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

    public static XboxScanResult xboxAndStore(List<Path> customDirs) {
        List<String> warnings = new ArrayList<>();
        List<StoreApp> storeApps = queryStoreApps(warnings);
        Path appDataMinecraft = Path.of(env("APPDATA", ".minecraft"));
        List<Path> standaloneLaunchers = List.of(
                Path.of(env("ProgramFiles(x86)", "Minecraft Launcher/MinecraftLauncher.exe")),
                Path.of(env("ProgramFiles", "Minecraft Launcher/MinecraftLauncher.exe"))
        );
        return xboxAndStore(File.listRoots(), customDirs, appDataMinecraft, minecraftJavaRoots(customDirs),
                standaloneLaunchers, storeApps, warnings);
    }

    /**
     * Other Minecraft Java game directories besides %APPDATA%\.minecraft. CurseForge keeps its own
     * shared install ("curseforge\minecraft\Install") and per-modpack instances; all of them feed the
     * single "Minecraft: Java Edition" entry. Playtime identifies the client by its command line, so
     * these paths only decide whether the card exists, never what is counted.
     */
    static List<Path> minecraftJavaRoots(List<Path> customDirs) {
        List<Path> roots = new ArrayList<>();
        roots.add(Path.of(System.getProperty("user.home"), "curseforge", "minecraft", "Install"));
        if (customDirs != null) for (Path dir : customDirs) {
            if (dir == null) continue;
            roots.add(dir.resolve("curseforge/minecraft/Install"));
            roots.add(dir.resolve("minecraft/Install"));
            roots.add(dir.resolve("Install"));
        }
        return roots;
    }

    public static XboxScanResult xboxAndStore(
            File[] drives,
            List<Path> customDirs,
            Path appDataMinecraft,
            List<Path> standaloneLaunchers,
            List<StoreApp> storeApps,
            List<String> externalWarnings
    ) {
        return xboxAndStore(drives, customDirs, appDataMinecraft, List.of(), standaloneLaunchers, storeApps, externalWarnings);
    }

    public static XboxScanResult xboxAndStore(
            File[] drives,
            List<Path> customDirs,
            Path appDataMinecraft,
            List<Path> otherJavaRoots,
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

        // One card for every launcher/loader/modpack: the official .minecraft wins as folder, else CurseForge.
        Path javaRoot = hasMinecraftJavaEdition(appDataMinecraft) ? appDataMinecraft : null;
        if (otherJavaRoots != null) for (Path root : otherJavaRoots) {
            if (javaRoot != null) break;
            if (hasMinecraftJavaEdition(root)) javaRoot = root;
        }
        if (javaRoot != null) {
            searchedDirs.add(javaRoot.toString());
            byId.put("xbox:minecraft_java", new Game(
                    "xbox:minecraft_java",
                    "Minecraft: Java Edition",
                    "Xbox",
                    javaRoot.toAbsolutePath().normalize().toString(),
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

        if (launcherPresent && javaRoot == null && bedrockApp == null) {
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
                } catch (Exception e) {
                    DetectionIssues.record("Xbox", "MicrosoftGame.Config", e);
                }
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
                } catch (IOException | SecurityException e) {
                    DetectionIssues.record("Xbox", "Minecraft Java versions", e);
                }
            }
        } catch (IOException | SecurityException e) {
            DetectionIssues.record("Xbox", "Minecraft Java versions", e);
        }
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
                } catch (IOException ignored) {
                    // Expected when the process is killed on timeout; the timeout itself is reported.
                }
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

    @Override public String platform() { return "Xbox"; }

    /** Healthy only when the Store query and XboxGames folders produced no warning (Alpha 3 rule). */
    @Override public PlatformScan scan(Context context) {
        PlatformScan.Collector c = new PlatformScan.Collector();
        XboxScanResult xbox = xboxAndStore(context.customDirs());
        c.games.addAll(xbox.games());
        xbox.warnings().forEach(c.warn);
        c.healthy.set(xbox.warnings().isEmpty());
        return c.build(platform());
    }
}
