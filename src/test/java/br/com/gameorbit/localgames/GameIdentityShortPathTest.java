package br.com.gameorbit.localgames;

import br.com.gameorbit.Game;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** A library path written with an 8.3 short name (or another spelling) must still identify the same game. */
@EnabledOnOs(OS.WINDOWS)
class GameIdentityShortPathTest {
    @TempDir Path dir;

    private static String shortPath(Path p) {
        try {
            char[] buf = new char[1024];
            int n = com.sun.jna.platform.win32.Kernel32.INSTANCE.GetShortPathName(p.toString(), buf, buf.length);
            return n > 0 && n < buf.length ? new String(buf, 0, n) : "";
        } catch (RuntimeException | LinkageError e) { return ""; }
    }

    @Test
    void aLibraryPathInShortOrDifferentlyCasedFormIsTheSameGame() throws Exception {
        Path folder = Files.createDirectories(dir.resolve("A Very Long Game Folder Name/bin"));
        Path exe = Files.write(folder.resolve("a_long_executable_name.exe"), new byte[]{1});
        String shortExe = shortPath(exe);
        assumeTrue(!shortExe.isBlank() && !shortExe.equalsIgnoreCase(exe.toString()) && Files.exists(Path.of(shortExe)), "8.3 names are not enabled on this volume");
        Game g = new Game("custom:1", "Long", "Manual", "", shortExe, "", true, "", 0, false);
        var index = new GameIdentity.Index(List.of(g));
        assertEquals("custom:1", index.knownGame(exe, folder).orElseThrow());
        assertEquals("custom:1", index.knownGame(Path.of(exe.toString().toUpperCase()), folder).orElseThrow());
    }

    /** Same canonicalization without 8.3 names: the library stores the path through a junction, the scan sees the real one. */
    @Test
    void aLibraryPathThroughAJunctionIsTheSameGame() throws Exception {
        Path real = Files.createDirectories(dir.resolve("Real/Game/bin"));
        Path exe = Files.write(real.resolve("game.exe"), new byte[]{1});
        Path link = dir.resolve("Link");
        Process p = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), dir.resolve("Real").toString()).redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        assumeTrue(p.waitFor() == 0 && Files.exists(link), "junctions are not available here");
        Game g = new Game("custom:2", "Game", "Manual", "", link.resolve("Game/bin/game.exe").toString(), "", true, "", 0, false);
        assertEquals("custom:2", new GameIdentity.Index(List.of(g)).knownGame(exe, real).orElseThrow());
    }
}
