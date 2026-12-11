package br.com.gameorbit.localgames;

import br.com.gameorbit.LocalGameSupport;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.KnownFolders;
import com.sun.jna.platform.win32.Shell32Util;
import com.sun.jna.platform.win32.WinReg;

import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The real sources on Windows: Desktop and Start Menu shortcuts (read only through the shell's link
 * interface), uninstall entries read in process with the registry API (no {@code reg.exe} per key) and the
 * game folders the user configured plus the common {@code Games} and {@code Jogos} folders of fixed and
 * removable drives. Everything is bounded and ignores what it cannot read.
 */
public final class WindowsLocalGameSources implements LocalGameSources {
    private static final int MAX_SHORTCUTS = 3000;
    private static final int MAX_UNINSTALL_ENTRIES = 3000;
    private static final List<String> COMMON_GAME_FOLDERS = List.of("Games", "Jogos");
    private static final String UNINSTALL = "SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall";
    private static final String UNINSTALL_32 = "SOFTWARE\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Uninstall";

    private final List<Path> customDirs;

    public WindowsLocalGameSources(List<Path> customDirs) {
        this.customDirs = customDirs == null ? List.of() : List.copyOf(customDirs);
    }

    @Override public List<ShortcutRef> shortcuts() {
        List<ShortcutRef> out = new ArrayList<>();
        for (Path dir : known(KnownFolders.FOLDERID_Desktop, KnownFolders.FOLDERID_PublicDesktop)) addShortcuts(out, dir, dir, false, 0);
        for (Path dir : known(KnownFolders.FOLDERID_Programs, KnownFolders.FOLDERID_CommonPrograms)) addShortcuts(out, dir, dir, true, 0);
        return out;
    }

    private static List<Path> known(com.sun.jna.platform.win32.Guid.GUID... ids) {
        List<Path> out = new ArrayList<>();
        for (var id : ids) {
            try {
                String p = Shell32Util.getKnownFolderPath(id);
                if (p != null && !p.isBlank() && Files.isDirectory(Path.of(p))) out.add(Path.of(p));
            } catch (LinkageError | RuntimeException ignored) {
                // folder not available for this user
            }
        }
        return out;
    }

    private void addShortcuts(List<ShortcutRef> out, Path root, Path dir, boolean startMenu, int depth) {
        if (out.size() >= MAX_SHORTCUTS) return;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            for (Path p : stream) {
                if (out.size() >= MAX_SHORTCUTS) return;
                String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
                if (Files.isDirectory(p) && !Files.isSymbolicLink(p)) {
                    if (startMenu && depth < 3) addShortcuts(out, root, p, true, depth + 1);
                } else if (name.endsWith(".lnk")) {
                    LocalGameSupport.shortcutExecutable(p).ifPresent(exe -> out.add(
                            new ShortcutRef(p, exe, startMenu, startMenu && gamesFolder(root, p))));
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // unreadable folder: nothing from it
        }
    }

    private static boolean gamesFolder(Path root, Path shortcut) {
        Path rel = root.relativize(shortcut).getParent();
        if (rel == null) return false;
        for (Path part : rel) {
            String s = part.toString().toLowerCase(Locale.ROOT).strip();
            if (s.equals("games") || s.equals("jogos") || s.equals("game") || s.equals("my games") || s.equals("meus jogos")) return true; // exact: "GameOrbit" is not a games folder
        }
        return false;
    }

    @Override public List<UninstallEntry> uninstallEntries() {
        List<UninstallEntry> out = new ArrayList<>();
        readUninstall(out, WinReg.HKEY_LOCAL_MACHINE, UNINSTALL);
        readUninstall(out, WinReg.HKEY_LOCAL_MACHINE, UNINSTALL_32);
        readUninstall(out, WinReg.HKEY_CURRENT_USER, UNINSTALL);
        return out;
    }

    private static void readUninstall(List<UninstallEntry> out, WinReg.HKEY hive, String path) {
        try {
            if (!Advapi32Util.registryKeyExists(hive, path)) return;
            for (String sub : Advapi32Util.registryGetKeys(hive, path)) {
                if (out.size() >= MAX_UNINSTALL_ENTRIES) return;
                String key = path + "\\" + sub;
                try {
                    String name = string(hive, key, "DisplayName");
                    if (name.isBlank() || string(hive, key, "ParentKeyName").length() > 0) continue;
                    if (Advapi32Util.registryValueExists(hive, key, "SystemComponent")
                            && Advapi32Util.registryGetIntValue(hive, key, "SystemComponent") == 1) continue;
                    String location = unquote(string(hive, key, "InstallLocation"));
                    String icon = unquote(string(hive, key, "DisplayIcon"));
                    int comma = icon.lastIndexOf(',');
                    if (comma > 0) icon = icon.substring(0, comma);
                    Path loc = location.isBlank() ? null : Path.of(location);
                    Path ico = icon.toLowerCase(Locale.ROOT).endsWith(".exe") ? Path.of(icon) : null;
                    out.add(new UninstallEntry(name, string(hive, key, "Publisher"), loc, ico));
                } catch (RuntimeException ignored) {
                    // malformed entry: skipped
                }
            }
        } catch (LinkageError | RuntimeException ignored) {
            // hive not readable
        }
    }

    private static String string(WinReg.HKEY hive, String key, String name) {
        try {
            return Advapi32Util.registryValueExists(hive, key, name) ? Advapi32Util.registryGetStringValue(hive, key, name) : "";
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static String unquote(String s) {
        String t = s == null ? "" : s.strip();
        return t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"") ? t.substring(1, t.length() - 1) : t;
    }

    @Override public List<Path> gameFolders() {
        Set<Path> out = new LinkedHashSet<>();
        for (Path p : customDirs) if (Files.isDirectory(p)) out.add(p);
        for (File root : File.listRoots()) {
            int type;
            try {
                type = Kernel32.INSTANCE.GetDriveType(root.getPath());
            } catch (LinkageError | RuntimeException e) {
                continue;
            }
            if (type != Kernel32.DRIVE_FIXED && type != Kernel32.DRIVE_REMOVABLE) continue; // never touch network or optical drives
            for (String name : COMMON_GAME_FOLDERS) {
                Path p = root.toPath().resolve(name);
                try {
                    if (Files.isDirectory(p)) out.add(p);
                } catch (RuntimeException ignored) {
                    // drive went away
                }
            }
        }
        return List.copyOf(out);
    }
}
