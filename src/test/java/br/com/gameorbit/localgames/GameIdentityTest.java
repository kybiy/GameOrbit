package br.com.gameorbit.localgames;

import br.com.gameorbit.Game;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GameIdentityTest {
    @TempDir Path dir;

    private static Game game(String id, String folder, String exe) {
        return new Game(id, id, "Local", folder, exe, "", true, "", 0, false);
    }

    @Test
    void keysIgnoreCaseSlashesAndTrailingSeparators() {
        assertEquals(GameIdentity.key("D:\\Games\\Foo"), GameIdentity.key("d:/games/FOO/"));
        assertEquals("c:\\", GameIdentity.key("C:\\"));
        assertEquals("", GameIdentity.key(" "));
        assertEquals("", GameIdentity.key((Path) null));
    }

    @Test
    void broadFoldersAreRecognised() {
        assertTrue(GameIdentity.broad("d:\\"));
        assertTrue(GameIdentity.broad("d:\\games"));
        assertTrue(GameIdentity.broad("c:\\program files (x86)"));
        assertFalse(GameIdentity.broad("d:\\games\\foo"));
        assertFalse(GameIdentity.broad("d:\\foo"), "a game installed straight on the drive is not a generic folder name");
    }

    @Test
    void executableFolderNestedFolderAndMonitorOverrideMatch() {
        Game steam = game("steam:1", dir.resolve("Lib/common/X").toString(), dir.resolve("Lib/common/X/bin/x.exe").toString());
        Game withOverride = new Game("local:2", "Y", "Local", dir.resolve("Y").toString(), dir.resolve("Y/y.exe").toString(), "", true,
                dir.resolve("Y/real/y-win64.exe").toString(), 0, false);
        var index = new GameIdentity.Index(List.of(steam, withOverride));
        assertEquals("steam:1", index.knownGame(dir.resolve("Lib/common/X/bin/x.exe"), dir.resolve("anything")).orElseThrow());
        assertEquals("steam:1", index.knownGame(dir.resolve("other.exe"), dir.resolve("Lib/common/X")).orElseThrow(), "same installation folder");
        assertEquals("steam:1", index.knownGame(dir.resolve("Lib/common/X/more/z.exe"), dir.resolve("Lib/common/X/more")).orElseThrow(), "inside it");
        assertEquals("local:2", index.knownGame(dir.resolve("Y/real/y-win64.exe"), dir.resolve("Y/real")).orElseThrow(), "monitored executable");
        assertTrue(index.knownGame(dir.resolve("Z/z.exe"), dir.resolve("Z")).isEmpty());
    }

    @Test
    void similarNamesAreNotEvidence() {
        Game known = game("steam:1", dir.resolve("Lib/Game").toString(), dir.resolve("Lib/Game/game.exe").toString());
        var index = new GameIdentity.Index(List.of(known));
        assertTrue(index.knownGame(dir.resolve("Other/Game/game.exe"), dir.resolve("Other/Game")).isEmpty(),
                "same name and same exe file name in another folder is another installation");
        assertTrue(index.knownGame(dir.resolve("Lib/Game 2/game.exe"), dir.resolve("Lib/Game 2")).isEmpty(), "a folder that merely starts with the same text");
    }
}
