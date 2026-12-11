package br.com.gameorbit;

import br.com.gameorbit.service.i18n.LanguagePreference;
import br.com.gameorbit.service.i18n.LocalizationService;
import com.sun.jna.Platform;
import com.sun.jna.platform.win32.Shell32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinUser;

import java.awt.Desktop;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

/** Resolves and safely executes games without forwarding launcher protocols to the web browser. */
public final class Launcher {
    private static final LocalizationService DEFAULT_I18N = new LocalizationService(LanguagePreference.SYSTEM);
    private static final String ROBLOX_HOME = "https://www.roblox.com/games";

    public enum LaunchKind {
        LOCAL_EXECUTABLE,
        /** A local executable started through the Windows elevation prompt (UAC), only for a game the user marked. */
        LOCAL_EXECUTABLE_ELEVATED,
        CUSTOM_PROTOCOL,
        WINDOWS_SHORTCUT,
        WEB_URL
    }

    public record LaunchPlan(
            String gameId,
            String gameName,
            String platform,
            LaunchKind kind,
            String method,
            Path executable,
            List<String> command,
            Path workingDirectory,
            String uri
    ) {}

    public record LaunchAttempt(
            Instant timestamp,
            String gameId,
            String gameName,
            String platform,
            LaunchKind kind,
            String method,
            String resolvedExecutable,
            boolean success,
            int windowsErrorCode,
            String errorMessage
    ) {}

    public static final class LaunchException extends IOException {
        private final LaunchAttempt attempt;

        public LaunchException(String message, LaunchAttempt attempt) {
            super(message);
            this.attempt = attempt;
        }

        public LaunchException(String message, Throwable cause, LaunchAttempt attempt) {
            super(message, cause);
            this.attempt = attempt;
        }

        public LaunchAttempt attempt() {
            return attempt;
        }
    }

    interface SystemProbe {
        String registryValue(String key, String name);
        String env(String key);
        List<Path> roots();
        boolean isWindows();
        boolean isRegularFile(Path path);
        boolean isDirectory(Path path);
        String readString(Path path) throws IOException;
        default List<Path> listDirectories(Path dir) {
            if (dir == null || !isDirectory(dir)) return List.of();
            try (var stream = Files.list(dir)) {
                return stream.filter(this::isDirectory).toList();
            } catch (IOException e) {
                return List.of();
            }
        }
        default long lastModifiedMillis(Path path) {
            try {
                return Files.getLastModifiedTime(path).toMillis();
            } catch (IOException e) {
                return 0L;
            }
        }
    }

    interface Executor {
        void startProcess(List<String> command, Path workingDirectory) throws IOException;
        int shellExecute(String verb, String target, String workingDirectory) throws IOException;
        void desktopOpen(Path file) throws IOException;
        void browse(URI uri) throws IOException;

        /** Starts the program through the UAC prompt; executors that cannot elevate fail instead of starting it normally. */
        default ElevatedLaunch.Result startElevated(List<String> command, Path workingDirectory) throws IOException {
            throw new IOException("elevation is not supported by this executor");
        }
    }

    private static final SystemProbe DEFAULT_PROBE = new SystemProbe() {
        @Override public String registryValue(String key, String name) { return WindowsRegistry.registryValue(key, name); }
        @Override public String env(String key) { return System.getenv(key); }
        @Override public List<Path> roots() {
            File[] roots = File.listRoots();
            if (roots == null) return List.of();
            List<Path> out = new ArrayList<>(roots.length);
            for (File root : roots) out.add(root.toPath());
            return out;
        }
        @Override public boolean isWindows() { return Platform.isWindows(); }
        @Override public boolean isRegularFile(Path path) { return Files.isRegularFile(path); }
        @Override public boolean isDirectory(Path path) { return Files.isDirectory(path); }
        @Override public String readString(Path path) throws IOException { return Detector.readManifest(path); }
    };

    private static final Executor DEFAULT_EXECUTOR = new Executor() {
        @Override
        public void startProcess(List<String> command, Path workingDirectory) throws IOException {
            ProcessBuilder pb = new ProcessBuilder(command);
            if (workingDirectory != null) pb.directory(workingDirectory.toFile());
            pb.start();
        }

        @Override
        public int shellExecute(String verb, String target, String workingDirectory) throws IOException {
            if (!Platform.isWindows()) {
                throw new IOException("ShellExecuteW is only available on Windows");
            }
            WinDef.INT_PTR result = Shell32.INSTANCE.ShellExecute(null, verb, target, null, workingDirectory, WinUser.SW_SHOWNORMAL);
            return result == null ? 0 : result.intValue();
        }

        @Override
        public void desktopOpen(Path file) throws IOException {
            if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                throw new IOException("Desktop.OPEN not supported");
            }
            Desktop.getDesktop().open(file.toFile());
        }

        @Override
        public void browse(URI uri) throws IOException {
            if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                throw new IOException("Desktop.BROWSE not supported");
            }
            Desktop.getDesktop().browse(uri);
        }

        @Override
        public ElevatedLaunch.Result startElevated(List<String> command, Path workingDirectory) {
            return ElevatedLaunch.SHELL.run(ElevatedLaunch.request(command, workingDirectory));
        }
    };

    private Launcher() {}

    public static LaunchAttempt open(Game game) throws IOException {
        return open(game, "", "", DEFAULT_I18N);
    }

    public static LaunchAttempt open(Game game, String arguments, String workingDirectory) throws IOException {
        return open(game, arguments, workingDirectory, DEFAULT_I18N);
    }

    public static LaunchAttempt open(Game game, String arguments, String workingDirectory, LocalizationService i18n) throws IOException {
        return open(game, arguments, workingDirectory, i18n, DEFAULT_PROBE, DEFAULT_EXECUTOR);
    }

    /**
     * Opens the game and, when {@code elevated}, asks Windows to run its executable as administrator. Elevation
     * applies only to a plain local executable the user marked; launcher URIs and shortcuts are never elevated.
     */
    public static LaunchAttempt open(Game game, String arguments, String workingDirectory, LocalizationService i18n,
                                     boolean elevated) throws IOException {
        return open(game, arguments, workingDirectory, i18n, DEFAULT_PROBE, DEFAULT_EXECUTOR, elevated);
    }

    static LaunchAttempt open(Game game, String arguments, String workingDirectory,
                              LocalizationService i18n, SystemProbe probe, Executor executor) throws IOException {
        return open(game, arguments, workingDirectory, i18n, probe, executor, false);
    }

    static LaunchAttempt open(Game game, String arguments, String workingDirectory,
                              LocalizationService i18n, SystemProbe probe, Executor executor, boolean elevated) throws IOException {
        LocalizationService loc = i18n == null ? DEFAULT_I18N : i18n;
        LaunchPlan plan = plan(game, arguments, workingDirectory, loc, probe);
        if (elevated) plan = elevate(plan, game, loc);
        return execute(plan, loc, probe, executor);
    }

    private static LaunchPlan elevate(LaunchPlan plan, Game game, LocalizationService loc) throws LaunchException {
        if (plan.kind() != LaunchKind.LOCAL_EXECUTABLE) {
            String msg = loc.t("launcher.err.elevateUnsupported");
            throw new LaunchException(msg, failedAttempt(game, plan.kind(), plan.method(), plan.executable() == null ? "" : plan.executable().toString(), 0, msg));
        }
        return new LaunchPlan(plan.gameId(), plan.gameName(), plan.platform(), LaunchKind.LOCAL_EXECUTABLE_ELEVATED,
                "ShellExecuteEx (runas)", plan.executable(), plan.command(), plan.workingDirectory(), plan.uri());
    }

    public static LaunchPlan plan(Game game, String arguments, String workingDirectory, LocalizationService i18n) throws IOException {
        return plan(game, arguments, workingDirectory, i18n, DEFAULT_PROBE);
    }

    static LaunchPlan plan(Game game, String arguments, String workingDirectory,
                           LocalizationService i18n, SystemProbe probe) throws IOException {
        LocalizationService loc = i18n == null ? DEFAULT_I18N : i18n;
        if (game == null || !game.installed()) {
            String msg = loc.t("launcher.err.notInstalled");
            throw new LaunchException(msg, failedAttempt(game, LaunchKind.LOCAL_EXECUTABLE, "validation", "", 0, msg));
        }

        String id = Objects.toString(game.id(), "");
        String rawUri = Objects.toString(game.launchUri(), "").strip();

        if (id.matches("steam:[0-9]+")) {
            return planSteam(game, id.substring("steam:".length()), rawUri, loc, probe);
        }
        if (id.startsWith("epic:")) {
            return planEpic(game, rawUri, loc, probe);
        }
        if (!game.manual() && "Riot Games".equals(game.platform()) && id.startsWith("riot:")) {
            return planRiot(game, id.substring("riot:".length()), rawUri, loc, probe);
        }
        if (id.matches("loadingbay:[0-9]+")) {
            return planLoadingBay(game, id.substring("loadingbay:".length()), rawUri, loc, probe);
        }
        if (id.startsWith("xbox:")) {
            return planXboxOrStore(game, arguments, workingDirectory, rawUri, loc, probe);
        }
        if (game.robloxPlayer()) {
            return planRoblox(game, rawUri, loc, probe);
        }
        return planLocalOrShortcut(game, rawUri, arguments, workingDirectory, loc, probe);
    }

    static LaunchAttempt execute(LaunchPlan plan, LocalizationService i18n, SystemProbe probe, Executor executor) throws IOException {
        LocalizationService loc = i18n == null ? DEFAULT_I18N : i18n;
        String exeStr = plan.executable() == null ? "" : plan.executable().toString();
        try {
            switch (plan.kind()) {
                case LOCAL_EXECUTABLE -> executor.startProcess(plan.command(), plan.workingDirectory());
                case LOCAL_EXECUTABLE_ELEVATED -> {
                    ElevatedLaunch.Result result = executor.startElevated(plan.command(), plan.workingDirectory());
                    if (result.status() != ElevatedLaunch.Status.STARTED) {
                        String msg = result.status() == ElevatedLaunch.Status.CANCELLED
                                ? loc.t("launcher.err.uacCancelled")
                                : loc.t("launcher.err.elevateFailed", result.code(), describeShellExecuteError(result.code(), loc));
                        throw new LaunchException(msg, new LaunchAttempt(
                                Instant.now(), plan.gameId(), plan.gameName(), plan.platform(),
                                plan.kind(), plan.method(), exeStr, false, result.code(), msg
                        ));
                    }
                }
                case CUSTOM_PROTOCOL -> {
                    String workDir = plan.workingDirectory() == null ? null : plan.workingDirectory().toString();
                    int code = executor.shellExecute("open", plan.uri(), workDir);
                    if (code <= 32) {
                        String detail = describeShellExecuteError(code, loc);
                        String msg = loc.t("launcher.err.shellExecute", code, detail);
                        throw new LaunchException(msg, new LaunchAttempt(
                                Instant.now(), plan.gameId(), plan.gameName(), plan.platform(),
                                plan.kind(), plan.method(), exeStr, false, code, msg
                        ));
                    }
                }
                case WINDOWS_SHORTCUT -> {
                    if (probe.isWindows()) {
                        String workDir = plan.workingDirectory() == null ? null : plan.workingDirectory().toString();
                        int code = executor.shellExecute("open", plan.executable().toAbsolutePath().toString(), workDir);
                        if (code <= 32) {
                            String detail = describeShellExecuteError(code, loc);
                            String msg = loc.t("launcher.err.shellExecute", code, detail);
                            throw new LaunchException(msg, new LaunchAttempt(
                                    Instant.now(), plan.gameId(), plan.gameName(), plan.platform(),
                                    plan.kind(), plan.method(), exeStr, false, code, msg
                            ));
                        }
                    } else {
                        executor.desktopOpen(plan.executable());
                    }
                }
                case WEB_URL -> {
                    try {
                        executor.browse(URI.create(plan.uri()));
                    } catch (IOException e) {
                        String msg = loc.t("launcher.err.noBrowse");
                        throw new LaunchException(msg, e, new LaunchAttempt(
                                Instant.now(), plan.gameId(), plan.gameName(), plan.platform(),
                                plan.kind(), plan.method(), exeStr, false, 0, msg
                        ));
                    }
                }
            }
            return new LaunchAttempt(
                    Instant.now(), plan.gameId(), plan.gameName(), plan.platform(),
                    plan.kind(), plan.method(), exeStr, true, 0, ""
            );
        } catch (LaunchException le) {
            throw le;
        } catch (IOException ioe) {
            String msg = ioe.getMessage() == null || ioe.getMessage().isBlank()
                    ? ioe.getClass().getSimpleName()
                    : ioe.getMessage();
            throw new LaunchException(msg, ioe, new LaunchAttempt(
                    Instant.now(), plan.gameId(), plan.gameName(), plan.platform(),
                    plan.kind(), plan.method(), exeStr, false, 0, msg
            ));
        }
    }

    private static LaunchPlan planSteam(Game game, String appId, String rawUri,
                                        LocalizationService loc, SystemProbe probe) throws LaunchException {
        String runUri = "steam://run/" + appId;
        String rungameidUri = "steam://rungameid/" + appId;
        if (!rawUri.isEmpty() && !rawUri.equals(rungameidUri) && !rawUri.equals(runUri)) {
            String msg = loc.t("launcher.err.protocol");
            throw new LaunchException(msg, failedAttempt(game, LaunchKind.CUSTOM_PROTOCOL, "Steam validation", "", 0, msg));
        }
        Path steamExe = findSteamExecutable(game, probe);
        if (steamExe != null) {
            return new LaunchPlan(
                    game.id(), game.name(), game.platform(),
                    LaunchKind.LOCAL_EXECUTABLE,
                    "steam.exe -applaunch",
                    steamExe,
                    List.of(steamExe.toString(), "-applaunch", appId),
                    steamExe.getParent(),
                    rungameidUri
            );
        }
        return new LaunchPlan(
                game.id(), game.name(), game.platform(),
                LaunchKind.CUSTOM_PROTOCOL,
                "ShellExecuteW (steam://rungameid)",
                null,
                List.of(),
                null,
                rungameidUri
        );
    }

    private static LaunchPlan planEpic(Game game, String rawUri,
                                       LocalizationService loc, SystemProbe probe) throws LaunchException {
        URI uri = validateEpicUri(rawUri);
        if (uri == null) {
            String msg = loc.t("launcher.err.protocol");
            throw new LaunchException(msg, failedAttempt(game, LaunchKind.CUSTOM_PROTOCOL, "Epic validation", "", 0, msg));
        }
        Path epicExe = findEpicExecutable(probe);
        if (epicExe == null && !game.executable().isBlank()) {
            Path fallback = safePath(game.executable());
            if (fallback != null && probe.isRegularFile(fallback)) epicExe = fallback;
        }
        return new LaunchPlan(
                game.id(), game.name(), game.platform(),
                LaunchKind.CUSTOM_PROTOCOL,
                "ShellExecuteW (com.epicgames.launcher)",
                epicExe,
                List.of(),
                epicExe != null ? epicExe.getParent() : null,
                uri.toString()
        );
    }

    private static LaunchPlan planRiot(Game game, String product, String rawUri,
                                       LocalizationService loc, SystemProbe probe) throws LaunchException {
        if (!rawUri.isEmpty() || !product.matches("[a-z0-9_]+")) {
            String msg = loc.t("launcher.err.protocol");
            throw new LaunchException(msg, failedAttempt(game, LaunchKind.LOCAL_EXECUTABLE, "Riot validation", "", 0, msg));
        }
        Path client = findRiotClient(game, probe);
        if (client == null) {
            String msg = loc.t("launcher.err.clientMissing", "Riot Client");
            throw new LaunchException(msg, failedAttempt(game, LaunchKind.LOCAL_EXECUTABLE, "RiotClientServices.exe", "", 0, msg));
        }
        return new LaunchPlan(
                game.id(), game.name(), game.platform(),
                LaunchKind.LOCAL_EXECUTABLE,
                "RiotClientServices.exe",
                client,
                List.of(client.toString(), "--launch-product=" + product, "--launch-patchline=live"),
                client.getParent(),
                ""
        );
    }

    private static LaunchPlan planLoadingBay(Game game, String gameId, String rawUri,
                                             LocalizationService loc, SystemProbe probe) throws LaunchException {
        String canonicalUri = "loadingbay://mygame/?gameId=" + gameId;
        if (!rawUri.isEmpty() && !rawUri.equals(canonicalUri)) {
            String msg = loc.t("launcher.err.protocol");
            throw new LaunchException(msg, failedAttempt(game, LaunchKind.CUSTOM_PROTOCOL, "Loading Bay validation", "", 0, msg));
        }
        Path launcherExe = findLoadingBayLauncher(probe);
        if (launcherExe != null) {
            return new LaunchPlan(
                    game.id(), game.name(), game.platform(),
                    LaunchKind.LOCAL_EXECUTABLE,
                    "LoadingBayLauncher.exe",
                    launcherExe,
                    List.of(launcherExe.toString(), canonicalUri),
                    launcherExe.getParent(),
                    canonicalUri
            );
        }
        Path gameExe = safePath(game.executable());
        if (gameExe != null && !probe.isRegularFile(gameExe)) gameExe = null;
        return new LaunchPlan(
                game.id(), game.name(), game.platform(),
                LaunchKind.CUSTOM_PROTOCOL,
                "ShellExecuteW (loadingbay://)",
                gameExe,
                List.of(),
                null,
                canonicalUri
        );
    }

    private static LaunchPlan planXboxOrStore(Game game, String arguments, String workingDirectory,
                                              String rawUri, LocalizationService loc, SystemProbe probe) throws LaunchException {
        if (rawUri.startsWith("shell:AppsFolder\\") || rawUri.startsWith("shell:AppsFolder/")) {
            String aumid = rawUri.substring("shell:AppsFolder\\".length());
            if (!aumid.matches("[A-Za-z0-9._\\-]+![A-Za-z0-9._\\-]+")) {
                String msg = loc.t("launcher.err.protocol");
                throw new LaunchException(msg, failedAttempt(game, LaunchKind.CUSTOM_PROTOCOL, "Xbox/Store validation", "", 0, msg));
            }
            Path exe = safePath(game.executable());
            if (exe != null && !probe.isRegularFile(exe)) exe = null;
            return new LaunchPlan(
                    game.id(), game.name(), game.platform(),
                    LaunchKind.CUSTOM_PROTOCOL,
                    "ShellExecuteW (shell:AppsFolder)",
                    exe,
                    List.of(),
                    null,
                    "shell:AppsFolder\\" + aumid
            );
        }
        return planLocalOrShortcut(game, rawUri, arguments, workingDirectory, loc, probe);
    }

    private static LaunchPlan planRoblox(Game game, String rawUri,
                                         LocalizationService loc, SystemProbe probe) throws LaunchException {
        if (!rawUri.isEmpty() && !ROBLOX_HOME.equals(rawUri)) {
            String msg = loc.t("launcher.err.protocol");
            throw new LaunchException(msg, failedAttempt(game, LaunchKind.LOCAL_EXECUTABLE, "Roblox validation", "", 0, msg));
        }
        Path exe = findRobloxExecutable(game, probe);
        if (exe != null) {
            return new LaunchPlan(
                    game.id(), game.name(), game.platform(),
                    LaunchKind.LOCAL_EXECUTABLE,
                    "RobloxPlayerBeta.exe --app",
                    exe,
                    List.of(exe.toString(), "--app"),
                    exe.getParent(),
                    ROBLOX_HOME
            );
        }
        String msg = loc.t("launcher.err.robloxDesktopMissing");
        throw new LaunchException(msg, failedAttempt(game, LaunchKind.LOCAL_EXECUTABLE, "RobloxPlayerBeta.exe --app", game.executable(), 0, msg));
    }

    public static void openRobloxWebsite(LocalizationService i18n) throws IOException {
        LocalizationService loc = i18n == null ? DEFAULT_I18N : i18n;
        try {
            DEFAULT_EXECUTOR.browse(URI.create(ROBLOX_HOME));
        } catch (IOException e) {
            throw new IOException(loc.t("launcher.err.noBrowse"), e);
        }
    }

    private static LaunchPlan planLocalOrShortcut(Game game, String rawUri, String arguments,
                                                  String workingDirectory, LocalizationService loc, SystemProbe probe) throws LaunchException {
        if (!rawUri.isEmpty()) {
            String msg = loc.t("launcher.err.protocol");
            throw new LaunchException(msg, failedAttempt(game, LaunchKind.CUSTOM_PROTOCOL, "URI validation", "", 0, msg));
        }
        Path exe = safePath(game.executable());
        if (exe == null || !probe.isRegularFile(exe)) {
            String msg = loc.t("launcher.err.exeMissing");
            throw new LaunchException(msg, failedAttempt(game, LaunchKind.LOCAL_EXECUTABLE, "Executable check", game.executable(), 0, msg));
        }
        String lower = exe.toString().toLowerCase(Locale.ROOT);
        if (lower.endsWith(".lnk")) {
            Path cwd = resolveWorkingDirectory(workingDirectory, exe.getParent(), game, LaunchKind.WINDOWS_SHORTCUT, "ShellExecuteW (.lnk)", exe, loc, probe);
            return new LaunchPlan(
                    game.id(), game.name(), game.platform(),
                    LaunchKind.WINDOWS_SHORTCUT,
                    "ShellExecuteW (.lnk)",
                    exe,
                    List.of(),
                    cwd,
                    ""
            );
        }
        if (!lower.endsWith(".exe")) {
            String msg = loc.t("launcher.err.exeMissing");
            throw new LaunchException(msg, failedAttempt(game, LaunchKind.LOCAL_EXECUTABLE, "ProcessBuilder (.exe)", exe.toString(), 0, msg));
        }
        List<String> parsedArgs = parseArguments(arguments, game, exe, loc);
        Path cwd = resolveWorkingDirectory(workingDirectory, exe.getParent(), game, LaunchKind.LOCAL_EXECUTABLE, "ProcessBuilder (.exe)", exe, loc, probe);
        List<String> command = new ArrayList<>(1 + parsedArgs.size());
        command.add(exe.toString());
        command.addAll(parsedArgs);
        return new LaunchPlan(
                game.id(), game.name(), game.platform(),
                LaunchKind.LOCAL_EXECUTABLE,
                "ProcessBuilder (.exe)",
                exe,
                List.copyOf(command),
                cwd,
                ""
        );
    }

    private static Path resolveWorkingDirectory(String requested, Path fallback, Game game,
                                                LaunchKind kind, String method, Path exe,
                                                LocalizationService loc, SystemProbe probe) throws LaunchException {
        if (requested == null || requested.isBlank()) {
            return fallback;
        }
        Path cwd = safePath(requested.strip());
        if (cwd == null || !probe.isDirectory(cwd)) {
            String msg = loc.t("launcher.err.workDirInvalid");
            throw new LaunchException(msg, failedAttempt(game, kind, method, exe.toString(), 0, msg));
        }
        return cwd;
    }

    private static List<String> parseArguments(String arguments, Game game, Path exe,
                                               LocalizationService loc) throws LaunchException {
        if (arguments == null || arguments.isBlank()) return List.of();
        if (arguments.indexOf('\0') >= 0) {
            String msg = loc.t("launcher.err.invalidArgs");
            throw new LaunchException(msg, failedAttempt(game, LaunchKind.LOCAL_EXECUTABLE, "ProcessBuilder (.exe)", exe.toString(), 0, msg));
        }
        List<String> out = new ArrayList<>();
        for (String line : arguments.split("\\R")) {
            if (!line.isBlank()) {
                out.add(line);
            }
        }
        return out;
    }

    static Path findSteamExecutable(Game game, SystemProbe probe) {
        List<Path> candidates = new ArrayList<>();
        addCandidate(candidates, probe.registryValue("HKCU\\Software\\Valve\\Steam", "SteamExe"));
        addChildCandidate(candidates, probe.registryValue("HKCU\\Software\\Valve\\Steam", "SteamPath"), "steam.exe");
        addChildCandidate(candidates, probe.registryValue("HKLM\\SOFTWARE\\WOW6432Node\\Valve\\Steam", "InstallPath"), "steam.exe");
        addChildCandidate(candidates, probe.registryValue("HKLM\\SOFTWARE\\Valve\\Steam", "InstallPath"), "steam.exe");
        addCandidate(candidates, extractCommandExecutable(probe.registryValue("HKCR\\steam\\Shell\\Open\\Command", ""), "steam.exe"));
        addCandidate(candidates, extractCommandExecutable(probe.registryValue("HKCU\\Software\\Classes\\steam\\Shell\\Open\\Command", ""), "steam.exe"));

        if (game != null && !game.folder().isBlank()) {
            Path cur = safePath(game.folder());
            for (int depth = 0; cur != null && depth < 5; depth++, cur = cur.getParent()) {
                candidates.add(cur.resolve("steam.exe"));
            }
        }
        addChildCandidate(candidates, probe.env("ProgramFiles(x86)"), "Steam/steam.exe");
        addChildCandidate(candidates, probe.env("ProgramFiles"), "Steam/steam.exe");
        for (Path root : probe.roots()) {
            candidates.add(root.resolve("Steam/steam.exe"));
            candidates.add(root.resolve("Program Files (x86)/Steam/steam.exe"));
        }

        for (Path candidate : candidates) {
            if (candidate != null && probe.isRegularFile(candidate)) {
                return candidate.toAbsolutePath().normalize();
            }
        }
        return null;
    }

    static Path findEpicExecutable(SystemProbe probe) {
        List<Path> candidates = new ArrayList<>();
        addCandidate(candidates, extractCommandExecutable(probe.registryValue("HKCR\\com.epicgames.launcher\\shell\\open\\command", ""), "epicgameslauncher.exe"));
        addCandidate(candidates, extractCommandExecutable(probe.registryValue("HKCU\\Software\\Classes\\com.epicgames.launcher\\shell\\open\\command", ""), "epicgameslauncher.exe"));
        addChildCandidate(candidates, probe.env("ProgramFiles(x86)"), "Epic Games/Launcher/Portal/Binaries/Win64/EpicGamesLauncher.exe");
        addChildCandidate(candidates, probe.env("ProgramFiles"), "Epic Games/Launcher/Portal/Binaries/Win64/EpicGamesLauncher.exe");
        for (Path candidate : candidates) {
            if (candidate != null && probe.isRegularFile(candidate)) {
                return candidate.toAbsolutePath().normalize();
            }
        }
        return null;
    }

    static Path findRiotClient(Game game, SystemProbe probe) {
        List<Path> candidates = new ArrayList<>();
        if (game != null && !game.folder().isBlank()) {
            Path folder = safePath(game.folder());
            if (folder != null && folder.getParent() != null) {
                candidates.add(folder.getParent().resolve("Riot Client/RiotClientServices.exe"));
            }
        }
        String programData = probe.env("ProgramData");
        if (programData != null && !programData.isBlank()) {
            Path installs = safePath(programData);
            if (installs != null) {
                Path jsonFile = installs.resolve("Riot Games/RiotClientInstalls.json");
                if (probe.isRegularFile(jsonFile)) {
                    try {
                        Map<String, Object> data = ManifestParser.json(probe.readString(jsonFile));
                        addCandidate(candidates, ManifestParser.str(data, "rc_live"));
                        addCandidate(candidates, ManifestParser.str(data, "rc_default"));
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        for (Path root : probe.roots()) {
            candidates.add(root.resolve("Riot Games/Riot Client/RiotClientServices.exe"));
        }
        for (Path candidate : candidates) {
            if (candidate != null && probe.isRegularFile(candidate)) {
                return candidate.toAbsolutePath().normalize();
            }
        }
        return null;
    }

    static Path findLoadingBayLauncher(SystemProbe probe) {
        List<Path> candidates = new ArrayList<>();
        addCandidate(candidates, extractCommandExecutable(probe.registryValue("HKCR\\loadingbay\\shell\\open\\command", ""), "loadingbaylauncher.exe"));
        addCandidate(candidates, extractCommandExecutable(probe.registryValue("HKLM\\SOFTWARE\\Classes\\loadingbay\\shell\\open\\command", ""), "loadingbaylauncher.exe"));
        addChildCandidate(candidates, probe.env("ProgramFiles"), "LoadingBay/LoadingBayLauncher.exe");
        addChildCandidate(candidates, probe.env("ProgramFiles(x86)"), "LoadingBay/LoadingBayLauncher.exe");
        for (Path candidate : candidates) {
            if (candidate != null && probe.isRegularFile(candidate)) {
                return candidate.toAbsolutePath().normalize();
            }
        }
        return null;
    }

    static Path findRobloxExecutable(Game game, SystemProbe probe) {
        List<Path> candidates = new ArrayList<>();
        addCandidate(candidates, extractCommandExecutable(probe.registryValue("HKCU\\Software\\Classes\\roblox-player\\shell\\open\\command", ""), "robloxplayerbeta.exe"));
        addCandidate(candidates, extractCommandExecutable(probe.registryValue("HKCU\\Software\\Classes\\roblox\\shell\\open\\command", ""), "robloxplayerbeta.exe"));
        for (Path candidate : candidates) {
            if (candidate != null && probe.isRegularFile(candidate)) {
                return candidate.toAbsolutePath().normalize();
            }
        }

        List<Path> versionRoots = new ArrayList<>();
        String localAppData = probe.env("LOCALAPPDATA");
        if (localAppData != null && !localAppData.isBlank()) {
            Path p = safePath(localAppData);
            if (p != null) versionRoots.add(p.resolve("Roblox/Versions"));
        }
        if (game != null && !game.folder().isBlank()) {
            Path folder = safePath(game.folder());
            if (folder != null) versionRoots.add(folder);
        }

        Path latest = null;
        long latestTime = Long.MIN_VALUE;
        for (Path root : versionRoots) {
            for (Path sub : probe.listDirectories(root)) {
                Path exe = sub.resolve("RobloxPlayerBeta.exe").toAbsolutePath().normalize();
                if (probe.isRegularFile(exe)) {
                    long modified = probe.lastModifiedMillis(exe);
                    if (latest == null || modified > latestTime) {
                        latest = exe;
                        latestTime = modified;
                    }
                }
            }
        }
        if (latest != null) return latest;

        if (game != null && !game.executable().isBlank()) {
            Path fallback = safePath(game.executable());
            if (fallback != null && probe.isRegularFile(fallback)) {
                return fallback.toAbsolutePath().normalize();
            }
        }
        return null;
    }

    static URI validateEpicUri(String rawUri) {
        if (rawUri == null || rawUri.isBlank()) return null;
        for (int i = 0; i < rawUri.length(); i++) {
            char c = rawUri.charAt(i);
            if (Character.isWhitespace(c) || c < 0x20 || c == 0x7F) return null;
        }
        try {
            URI uri = URI.create(rawUri);
            if (!"com.epicgames.launcher".equalsIgnoreCase(uri.getScheme())) return null;
            if (!"apps".equalsIgnoreCase(uri.getHost())) return null;
            String path = uri.getRawPath();
            if (path == null || path.isBlank() || path.equals("/")) return null;
            String query = uri.getRawQuery();
            if (query == null || !Arrays.asList(query.split("&")).contains("action=launch")) return null;
            return uri;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static String extractCommandExecutable(String commandLine, String expectedExeLower) {
        if (commandLine == null || commandLine.isBlank()) return "";
        String trimmed = commandLine.strip();
        if (trimmed.startsWith("\"")) {
            int end = trimmed.indexOf('"', 1);
            if (end > 1) {
                String exe = trimmed.substring(1, end);
                if (exe.toLowerCase(Locale.ROOT).endsWith(expectedExeLower)) return exe;
            }
        }
        int idx = trimmed.toLowerCase(Locale.ROOT).indexOf(expectedExeLower);
        if (idx >= 0) {
            return trimmed.substring(0, idx + expectedExeLower.length()).strip();
        }
        return "";
    }

    private static void addCandidate(List<Path> list, String value) {
        Path p = safePath(value);
        if (p != null) list.add(p);
    }

    private static void addChildCandidate(List<Path> list, String base, String child) {
        Path p = safePath(base);
        if (p != null) list.add(p.resolve(child));
    }

    private static Path safePath(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return Path.of(raw.strip()).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            return null;
        }
    }

    private static LaunchAttempt failedAttempt(Game game, LaunchKind kind, String method,
                                               String exe, int winCode, String message) {
        return new LaunchAttempt(
                Instant.now(),
                game == null ? "" : Objects.toString(game.id(), ""),
                game == null ? "" : Objects.toString(game.name(), ""),
                game == null ? "" : Objects.toString(game.platform(), ""),
                kind,
                method,
                Objects.toString(exe, ""),
                false,
                winCode,
                Objects.toString(message, "")
        );
    }

    static String describeShellExecuteError(int code, LocalizationService loc) {
        return switch (code) {
            case 0 -> "Out of memory or resources (0)";
            case 2 -> "ERROR_FILE_NOT_FOUND (2)";
            case 3 -> "ERROR_PATH_NOT_FOUND (3)";
            case 5 -> "SE_ERR_ACCESSDENIED (5)";
            case 8 -> "SE_ERR_OOM (8)";
            case 27 -> "SE_ERR_ASSOCINCOMPLETE (27)";
            case 31 -> "SE_ERR_NOASSOC (31)";
            default -> "Win32 ShellExecute code " + code;
        };
    }
}
