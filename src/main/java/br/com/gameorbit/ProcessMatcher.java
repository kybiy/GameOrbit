package br.com.gameorbit;

import java.time.Instant;
import java.util.*;
import java.util.stream.Stream;

import br.com.gameorbit.Playtime.*;

import static br.com.gameorbit.JavaProcessRules.*;

/**
 * Decides which game a running process belongs to. Stateless: the same inputs always give the
 * same answer, which keeps it easy to test.
 *
 * <p>Priority: executable from the manifest/user/platform rules, then the install folder as a
 * controlled fallback (no helpers; the deepest folder wins). Launchers, anti-cheat services and
 * other helpers are never counted as the game ({@link ExecutableRules}).
 */
final class ProcessMatcher {
    private ProcessMatcher() {}

    record MatchOutcome(
            Game matched,
            List<Game> conflictingGames,
            String reason,
            String pertinentIgnoreReason,
            Game associatedIgnoreGame
    ) {}

    static MatchOutcome evaluateProcess(List<Game> installedGames, ObservedProcess proc) {
        String rawPath = proc.executablePath();
        String rawName = !proc.executableName().isBlank() ? proc.executableName() : extractFileName(rawPath);
        String lowerName = normalize(rawName);
        if (!lowerName.endsWith(".exe")) {
            return new MatchOutcome(null, List.of(), "", null, null);
        }

        // Case 1: Full path is available (via ProcessHandle or QueryFullProcessImageName)
        if (!rawPath.isBlank()) {
            List<Game> matches = new ArrayList<>(2);
            for (Game g : installedGames) {
                if (matches(g, rawPath, proc.commandLine())) {
                    matches.add(g);
                }
            }
            // Priority: executable known from a manifest/the user/platform rules, then the folder
            // fallback, where the most specific (deepest) install folder wins over enclosing ones.
            if (matches.size() > 1) {
                List<Game> exact = matches.stream().filter(g -> !isFolderFallbackMatch(g, rawPath)).toList();
                if (!exact.isEmpty()) {
                    matches = exact;
                } else {
                    int deepest = matches.stream().mapToInt(g -> normalize(g.folder()).length()).max().orElse(0);
                    matches = matches.stream().filter(g -> normalize(g.folder()).length() == deepest).toList();
                }
            }
            if (matches.size() == 1) {
                Game g = matches.getFirst();
                String via = isFolderFallbackMatch(g, rawPath) ? "Matched by install folder (fallback; no known executable)"
                        : "ProcessHandle".equals(proc.resolutionSource()) ? "Matched by executable path"
                        : "Matched by limited Win32 image path (" + proc.resolutionSource() + ")";
                return new MatchOutcome(g, List.of(), via, null, null);
            }
            if (matches.size() > 1) {
                return new MatchOutcome(null, matches, "Ambiguous match across multiple installed games", null, null);
            }
            // The process is no game itself, but it may be running one (compatibility layer or runner).
            List<Game> hosted = HostedGameRules.games(proc.commandLine(), installedGames);
            if (hosted.size() == 1) {
                return new MatchOutcome(hosted.getFirst(), List.of(), "Matched by the game executable this program is running", null, null);
            }
            if (hosted.size() > 1) {
                return new MatchOutcome(null, hosted, "Ambiguous match across multiple installed games", null, null);
            }
            return explainIgnoredProcess(installedGames, rawPath, lowerName);
        }

        // Case 2: Full path denied by OS / anti-cheat; only executable filename from Toolhelp32 is available
        if (LAUNCHER_EXES.contains(lowerName)) {
            return new MatchOutcome(null, List.of(), "", launcherIgnoreReason(lowerName), null);
        }
        if (GENERIC_EXE_NAMES.contains(lowerName) || isHelperExecutablePattern(lowerName)) {
            return new MatchOutcome(null, List.of(), "", null, null);
        }

        List<Game> nameCandidates = matchByExecutableNameOnly(installedGames, lowerName);
        if (nameCandidates.size() == 1) {
            return new MatchOutcome(
                    nameCandidates.getFirst(),
                    List.of(),
                    "Matched by unique executable name (full path restricted by Windows/anti-cheat)",
                    null,
                    null
            );
        }
        if (nameCandidates.size() > 1) {
            return new MatchOutcome(
                    null,
                    nameCandidates,
                    "Ambiguous executable name with restricted path access",
                    null,
                    null
            );
        }
        return new MatchOutcome(null, List.of(), "", null, null);
    }

    static List<Game> matchByExecutableNameOnly(List<Game> installedGames, String lowerExeName) {
        List<Game> candidates = new ArrayList<>(2);
        for (Game g : installedGames) {
            if (!g.installed()) continue;
            if (g.id().equals("xbox:minecraft_java") || g.id().equals("xbox:minecraft_launcher")) continue;
            if (g.id().equals("riot:teamfighttactics") && lowerExeName.equals("league of legends.exe")) continue;

            if (g.robloxPlayer() && lowerExeName.equals("robloxplayerbeta.exe")) {
                candidates.add(g);
                continue;
            }
            if (g.id().equals("xbox:minecraft_bedrock") && lowerExeName.equals("minecraft.windows.exe")) {
                candidates.add(g);
                continue;
            }
            String target = !g.monitorOverride().isBlank() ? g.monitorOverride() : g.executable();
            if (target.isBlank()) continue;
            String targetFile = extractFileName(normalize(target));
            if (targetFile.equals(lowerExeName)) {
                candidates.add(g);
            }
        }
        return candidates;
    }

    static MatchOutcome explainIgnoredProcess(List<Game> installedGames, String rawPath, String lowerName) {
        if (LAUNCHER_EXES.contains(lowerName)) {
            return new MatchOutcome(null, List.of(), "", launcherIgnoreReason(lowerName), null);
        }
        String normPath = normalize(rawPath);
        for (Game g : installedGames) {
            String root = normalize(g.folder());
            if (!root.isBlank() && normPath.startsWith(root + "/")) {
                String reason = isHelperExecutablePattern(lowerName)
                        ? "Ignored auxiliary/crash/anti-cheat executable in game folder"
                        : !g.monitorOverride().isBlank()
                        ? "Ignored because custom monitored executable override is set"
                        : (g.manual() || g.platform().equals("Riot Games"))
                        ? "Ignored non-match executable in game folder (expects " + extractFileName(g.executable()) + ")"
                        : "Ignored executable";
                return new MatchOutcome(null, List.of(), "", reason, g);
            }
        }
        return new MatchOutcome(null, List.of(), "", null, null);
    }

    static String launcherIgnoreReason(String lowerName) {
        return switch (lowerName) {
            case "leagueclient.exe", "leagueclientux.exe", "leagueclientuxrender.exe", "tftclient.exe" ->
                    "Ignored lobby/client process (waiting for real match executable)";
            case "riotclientservices.exe", "riotclientux.exe", "riotclientuxrender.exe" ->
                    "Ignored Riot Client launcher process";
            case "vgc.exe", "vgtray.exe" ->
                    "Ignored Riot Vanguard anti-cheat service/tray";
            case "steam.exe", "steamwebhelper.exe", "steamservice.exe", "steamerrorreporter.exe" ->
                    "Ignored Steam client/helper process";
            case "epicgameslauncher.exe", "epicwebhelper.exe", "epicgameslauncher-win32-shipping.exe" ->
                    "Ignored Epic Games Launcher process";
            case "loadingbaylauncher.exe", "loadingbayinstaller.exe", "loadingbayservice.exe", "marvelrivals_launcher.exe" ->
                    "Ignored Loading Bay launcher process";
            case "minecraft.exe", "minecraftlauncher.exe", "gamelaunchhelper.exe" ->
                    "Ignored Xbox / Minecraft Launcher process";
            default -> "Ignored launcher or auxiliary helper executable";
        };
    }

    static final Set<String> LAUNCHER_EXES = Set.of(
            "steam.exe", "steamwebhelper.exe", "steamservice.exe", "steamerrorreporter.exe",
            "epicgameslauncher.exe", "epicwebhelper.exe", "epicgameslauncher-win32-shipping.exe",
            "riotclientservices.exe", "riotclientux.exe", "riotclientuxrender.exe", "riotclientcrashhandler.exe",
            "leagueclient.exe", "leagueclientux.exe", "leagueclientuxrender.exe",
            "leaguecrashhandler.exe", "leaguecrashhandler64.exe",
            "tftclient.exe", "crashpad_handler.exe", "vgc.exe", "vgtray.exe",
            "eadesktop.exe", "upc.exe", "battle.net.exe", "galaxyclient.exe",
            "loadingbaylauncher.exe", "loadingbayinstaller.exe", "loadingbayservice.exe",
            "marvelrivals_launcher.exe", "unicrashreporter.exe", "capturepro.exe",
            "client_diagnose.exe", "upload_profile.exe", "game_graphics_setter.exe",
            "qtwebengineprocess.exe", "webview_support_browser.exe", "render.exe", "offlinelauncher.exe",
            "minecraft.exe", "minecraftlauncher.exe", "gamelaunchhelper.exe",
            "robloxplayerinstaller.exe", "robloxcrashhandler.exe"
    );

    static final Set<String> GENERIC_EXE_NAMES = Set.of(
            "java.exe", "javaw.exe", "python.exe", "pythonw.exe",
            "cmd.exe", "powershell.exe", "pwsh.exe", "conhost.exe", "explorer.exe",
            "svchost.exe", "dllhost.exe", "rundll32.exe", "taskhostw.exe",
            "game.exe", "client.exe", "play.exe", "start.exe", "main.exe", "shipping.exe"
    );

    static String detectLauncherPlatform(String command) {
        if (command == null || command.isBlank()) return null;
        String name = extractFileName(normalize(command));
        return switch (name) {
            case "riotclientservices.exe", "riotclientux.exe", "leagueclient.exe", "leagueclientux.exe", "tftclient.exe" -> "Riot Games";
            case "loadingbaylauncher.exe", "loadingbayinstaller.exe", "marvelrivals_launcher.exe" -> "Loading Bay";
            case "minecraft.exe", "minecraftlauncher.exe" -> "Xbox";
            default -> null;
        };
    }

    static String normalize(String s) {
        if (s == null) return "";
        String t = s.strip();
        if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) {
            t = t.substring(1, t.length() - 1).strip();
        }
        return t.replace('\\', '/').toLowerCase(Locale.ROOT);
    }

    static String extractFileName(String path) {
        if (path == null || path.isBlank()) return "";
        String norm = path.replace('\\', '/');
        int idx = norm.lastIndexOf('/');
        return idx >= 0 ? norm.substring(idx + 1) : norm;
    }

    static boolean isHelperExecutablePattern(String lowerName) {
        return ExecutableRules.isHelper(lowerName);
    }

    static Game uniqueMatch(List<Game> games, String command) {
        return uniqueMatch(games, command, "");
    }

    static Game uniqueMatch(List<Game> games, String command, String commandLine) {
        Game found = null;
        for (Game game : games) {
            if (game.installed() && matches(game, command, commandLine)) {
                if (found != null) return null;
                found = game;
            }
        }
        return found;
    }

    public static boolean matches(Game g, String command) {
        return matches(g, command, "");
    }

    public static boolean matches(Game g, String command, String commandLine) {
        String p = normalize(command), root = normalize(g.folder()), exe = normalize(g.executable());
        String name = extractFileName(p);
        if (!name.endsWith(".exe")) return false;
        if (!g.monitorOverride().isBlank()) return p.equals(normalize(g.monitorOverride()));
        if (LAUNCHER_EXES.contains(name)) return false;
        if (g.robloxPlayer()) return !root.isBlank() && p.startsWith(root + "/") && name.equals("robloxplayerbeta.exe");
        if (g.id().equals("xbox:minecraft_java")) {
            if (!(name.equals("javaw.exe") || name.equals("java.exe")) || commandLine == null) return false;
            return commandLine.startsWith(MINECRAFT_EVIDENCE) || isMinecraftJavaCommandLine(commandLine);
        }
        if (g.id().equals("xbox:minecraft_bedrock")) {
            return name.equals("minecraft.windows.exe");
        }
        if (g.id().equals("xbox:minecraft_launcher")) {
            return false;
        }
        // When League of Legends.exe runs, it is shared with LoL; exclude TFT for League of Legends.exe
        // to avoid ambiguous uniqueMatch collisions and prevent double-counting. Standalone TFTClient-Win64-Shipping.exe still matches TFT.
        if (g.id().equals("riot:teamfighttactics")
                && (name.equals("league of legends.exe") || exe.endsWith("/league of legends.exe") || exe.equals("league of legends.exe"))) {
            return false;
        }
        if (g.manual() || g.platform().equals("Riot Games")) return !exe.isBlank() && p.equals(exe);
        // An executable confirmed by the platform manifest (Epic LaunchExecutable, Xbox
        // MicrosoftGame.Config, Loading Bay) always counts, even if its name looks like a helper.
        if (!exe.isBlank() && p.equals(exe)) return true;
        // Generic names (Game.exe of RPG Maker, a bundled java.exe) are legitimate inside an install
        // folder; that list only guards name-only matching when no path is available.
        if (isHelperExecutablePattern(name)) return false;
        // Controlled fallback (Steam has no executable in its manifest; some games start a
        // different binary than the manifest's): any other non-helper .exe inside the install folder.
        return !root.isBlank() && p.startsWith(root + "/");
    }

    /** True when {@link #matches} accepted the path only through the install-folder fallback. */
    static boolean isFolderFallbackMatch(Game g, String command) {
        if (!g.monitorOverride().isBlank() || g.robloxPlayer() || g.manual() || g.platform().equals("Riot Games")
                || g.id().startsWith("xbox:minecraft_")) return false;
        String exe = normalize(g.executable());
        return exe.isBlank() || !normalize(command).equals(exe);
    }
}
