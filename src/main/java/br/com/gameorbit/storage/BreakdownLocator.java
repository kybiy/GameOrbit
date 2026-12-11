package br.com.gameorbit.storage;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Well-known folders that take space outside the games, found from Windows environment variables and
 * the Steam folders the library already knows. Nothing is guessed: a folder that does not exist is not
 * listed, and a whole application folder is never called a cache ("Program Files" is APPLICATIONS).
 * No user names or drive letters are written in the code, and nothing here walks a folder.
 *
 * <p>Folders may contain each other (AppData contains Temp and the browser profiles);
 * {@link StorageBreakdown} subtracts the inner ones so no byte is counted twice.
 */
public final class BreakdownLocator {
    /** One folder to measure, with the category its size is reported under. */
    public record Entry(BreakdownCategory category, String label, Path dir) {}

    private BreakdownLocator() {}

    public static List<Entry> discover(Function<String, String> env, List<Path> steamRoots) {
        Map<Path, Entry> found = new LinkedHashMap<>();
        Path home = path(env, "USERPROFILE");
        Path local = path(env, "LOCALAPPDATA");
        Path roaming = path(env, "APPDATA");
        add(found, BreakdownCategory.WINDOWS, "Windows", path(env, "SystemRoot") != null ? path(env, "SystemRoot") : path(env, "windir"));
        add(found, BreakdownCategory.APPLICATIONS, "Program Files", path(env, "ProgramFiles"));
        add(found, BreakdownCategory.APPLICATIONS, "Program Files (x86)", path(env, "ProgramFiles(x86)"));
        add(found, BreakdownCategory.APPLICATIONS, "ProgramData", path(env, "ProgramData"));
        if (local != null) add(found, BreakdownCategory.APPLICATIONS, "Programs (user)", local.resolve("Programs"));
        add(found, BreakdownCategory.TEMPORARY, "Temp", path(env, "TEMP"));
        if (local != null) add(found, BreakdownCategory.TEMPORARY, "Temp", local.resolve("Temp"));
        Path root = path(env, "SystemRoot");
        if (root != null) add(found, BreakdownCategory.TEMPORARY, "Windows Temp", root.resolve("Temp"));
        if (home != null) {
            add(found, BreakdownCategory.DOWNLOADS, "Downloads", home.resolve("Downloads"));
            for (String doc : List.of("Documents", "Desktop", "Pictures", "Videos", "Music")) {
                add(found, BreakdownCategory.DOCUMENTS, doc, home.resolve(doc));
            }
            for (String tool : List.of(".m2", ".gradle", ".nuget", ".cargo", ".rustup", ".npm", ".vscode", ".docker")) {
                add(found, BreakdownCategory.DEVELOPMENT, tool, home.resolve(tool));
            }
            add(found, BreakdownCategory.MINECRAFT, "CurseForge", home.resolve("curseforge"));
        }
        if (local != null) {
            add(found, BreakdownCategory.BROWSERS, "Chrome", local.resolve("Google").resolve("Chrome").resolve("User Data"));
            add(found, BreakdownCategory.BROWSERS, "Edge", local.resolve("Microsoft").resolve("Edge").resolve("User Data"));
            add(found, BreakdownCategory.BROWSERS, "Brave", local.resolve("BraveSoftware").resolve("Brave-Browser").resolve("User Data"));
            add(found, BreakdownCategory.BROWSERS, "Firefox (cache)", local.resolve("Mozilla").resolve("Firefox"));
            for (String tool : List.of("pip", "npm-cache", "JetBrains", "Docker")) {
                add(found, BreakdownCategory.DEVELOPMENT, tool, local.resolve(tool));
            }
            add(found, BreakdownCategory.LAUNCHER_CACHES, "Steam web cache", local.resolve("Steam").resolve("htmlcache"));
            Path epic = local.resolve("EpicGamesLauncher").resolve("Saved");
            if (Files.isDirectory(epic)) {
                try (DirectoryStream<Path> s = Files.newDirectoryStream(epic, "webcache*")) {
                    for (Path p : s) add(found, BreakdownCategory.LAUNCHER_CACHES, "Epic web cache", p);
                } catch (IOException | RuntimeException ignored) {
                    // not readable: simply not listed
                }
            }
            add(found, BreakdownCategory.APP_DATA, "AppData (Local)", local);
        }
        if (roaming != null) {
            add(found, BreakdownCategory.BROWSERS, "Firefox", roaming.resolve("Mozilla").resolve("Firefox"));
            add(found, BreakdownCategory.BROWSERS, "Opera", roaming.resolve("Opera Software"));
            add(found, BreakdownCategory.MINECRAFT, "Minecraft", roaming.resolve(".minecraft"));
            add(found, BreakdownCategory.MINECRAFT, "Prism Launcher", roaming.resolve("PrismLauncher"));
            add(found, BreakdownCategory.APP_DATA, "AppData (Roaming)", roaming);
        }
        for (Path steam : steamRoots == null ? List.<Path>of() : steamRoots) {
            for (String sub : List.of("appcache", "depotcache")) {
                add(found, BreakdownCategory.LAUNCHER_CACHES, "Steam " + sub, steam.resolve(sub));
            }
            for (String sub : List.of("downloading", "temp")) {
                add(found, BreakdownCategory.LAUNCHER_CACHES, "Steam " + sub, steam.resolve("steamapps").resolve(sub));
            }
        }
        return List.copyOf(found.values());
    }

    private static void add(Map<Path, Entry> found, BreakdownCategory category, String label, Path dir) {
        if (dir == null) return;
        try {
            if (!Files.isDirectory(dir)) return;
            Path real = dir.toRealPath();
            found.putIfAbsent(real, new Entry(category, label, real));
        } catch (IOException | RuntimeException ignored) {
            // missing or unreadable: not listed
        }
    }

    private static Path path(Function<String, String> env, String name) {
        String v = env.apply(name);
        if (v == null || v.isBlank()) return null;
        try {
            return Path.of(v.strip());
        } catch (RuntimeException e) {
            return null;
        }
    }

}
