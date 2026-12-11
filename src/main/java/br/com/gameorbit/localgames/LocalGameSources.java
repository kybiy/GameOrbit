package br.com.gameorbit.localgames;

import java.nio.file.Path;
import java.util.List;

/** Where local games can be found. The real implementation is {@link WindowsLocalGameSources}; tests use fixtures. */
public interface LocalGameSources {
    /** A shortcut that points at an executable. */
    record ShortcutRef(Path shortcut, Path exe, boolean startMenu, boolean inGamesFolder) {}

    /** A Windows uninstall entry. */
    record UninstallEntry(String displayName, String publisher, Path installLocation, Path iconExe) {}

    List<ShortcutRef> shortcuts();

    List<UninstallEntry> uninstallEntries();

    /** Folders whose subfolders are installations (user-configured and common game folders), scanned two levels deep. */
    List<Path> gameFolders();
}
