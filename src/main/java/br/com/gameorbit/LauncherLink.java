package br.com.gameorbit;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns a launcher link (a URI such as {@code steam://rungameid/620}, a Store app id, or a launcher
 * executable with its arguments) into the id of the detected game it opens. A link is never evidence of
 * an installation by itself: it only points at a game whose installation the launcher scan confirms.
 */
public final class LauncherLink {
    private LauncherLink() {}

    /** Executables that only open a launcher or the shell: their existence says nothing about a game. */
    static final Set<String> LAUNCHER_EXECUTABLES = Set.of(
            "steam.exe", "epicgameslauncher.exe", "riotclientservices.exe", "riotclientux.exe",
            "loadingbaylauncher.exe", "explorer.exe", "xboxpcapp.exe", "gamelaunchhelper.exe");

    private static final Pattern STEAM = Pattern.compile("steam://(?:rungameid|run|launch)/(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern STEAM_ARG = Pattern.compile("(?:^|\\s)-applaunch\\s+(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern EPIC = Pattern.compile("com\\.epicgames\\.launcher://apps/([^?\\s\"]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern RIOT = Pattern.compile("--launch-product=([A-Za-z0-9_-]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern LOADING_BAY = Pattern.compile("loadingbay://mygame/\\?gameId=(\\d+)", Pattern.CASE_INSENSITIVE);
    /** Package family name in "shell:AppsFolder\Name_publisherhash!App" or a parsing name ending the same way. */
    private static final Pattern STORE = Pattern.compile("([A-Za-z0-9.-]+)_[a-z0-9]{13}!", Pattern.CASE_INSENSITIVE);

    public static boolean isLauncherExecutable(String fileName) {
        return fileName != null && LAUNCHER_EXECUTABLES.contains(fileName.strip().toLowerCase(Locale.ROOT));
    }

    /**
     * @param text     URI, shell parsing name and/or arguments, joined by spaces
     * @param detected detected (non-manual) games, to match their exact launch URI first
     * @return the game id the link opens, or empty when it cannot be told
     */
    static Optional<String> gameId(String text, Collection<Game> detected) {
        if (text == null || text.isBlank()) return Optional.empty();
        String t = text.strip();
        for (Game g : detected) {
            String uri = g.launchUri();
            if (!g.manual() && uri != null && uri.length() > 4 && containsLink(t, uri)) return Optional.of(g.id());
        }
        Matcher m;
        if ((m = STEAM.matcher(t)).find() || (m = STEAM_ARG.matcher(t)).find()) return Optional.of("steam:" + m.group(1));
        if ((m = EPIC.matcher(t)).find()) {
            String target = URLDecoder.decode(m.group(1), StandardCharsets.UTF_8);
            String app = target.substring(target.lastIndexOf(':') + 1);
            return app.isBlank() ? Optional.empty() : Optional.of("epic:" + app);
        }
        if ((m = LOADING_BAY.matcher(t)).find()) return Optional.of("loadingbay:" + m.group(1));
        if ((m = RIOT.matcher(t)).find()) return Optional.of("riot:" + m.group(1).toLowerCase(Locale.ROOT));
        if ((m = STORE.matcher(t)).find()) return Optional.of("xbox:" + m.group(1).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._]+", "_"));
        return Optional.empty();
    }

    /** Platform name ("Steam", "Epic Games"...) of a detected game id, as {@link PlatformScan} reports health. */
    static String platformOf(String gameId) {
        String prefix = gameId.substring(0, Math.max(0, gameId.indexOf(':')));
        return switch (prefix) {
            case "steam" -> "Steam";
            case "epic" -> "Epic Games";
            case "riot" -> "Riot Games";
            case "loadingbay" -> "Loading Bay";
            case "xbox" -> "Xbox";
            default -> "";
        };
    }

    /** True when {@code link} appears in {@code text} as a whole link (".../10" never matches inside ".../100"). */
    static boolean containsLink(String text, String link) {
        String h = text.toLowerCase(Locale.ROOT), n = link.toLowerCase(Locale.ROOT);
        for (int i = h.indexOf(n); i >= 0; i = h.indexOf(n, i + 1)) {
            int end = i + n.length();
            if (end == h.length() || !Character.isLetterOrDigit(h.charAt(end))) return true;
        }
        return false;
    }
}
