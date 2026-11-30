package br.com.gameorbit.ui;

import br.com.gameorbit.Game;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Stage 5: the pieces extracted from Artwork keep their rules. */
class ArtworkPartsTest {
    @TempDir Path dir;

    private static Game game(String id) {
        return new Game(id, "Name", "Steam", "", "", "", true, "", 0, false);
    }

    @Test
    void onlyHttpsOnAllowedHostsIsAccepted() throws Exception {
        assertTrue(ArtworkHttp.isAllowedHost("cdn2.steamgriddb.com"));
        assertTrue(ArtworkHttp.isAllowedHost("shared.fastly.steamstatic.com"));
        assertTrue(ArtworkHttp.isAllowedHost("CDN.CLOUDFLARE.STEAMSTATIC.COM"));
        assertFalse(ArtworkHttp.isAllowedHost("steamstatic.com.evil.example"));
        assertFalse(ArtworkHttp.isAllowedHost("evil.example"));
        assertFalse(ArtworkHttp.isAllowedHost(null));
        IOException http = assertThrows(IOException.class, () -> ArtworkHttp.get("http://cdn2.steamgriddb.com/x.png"));
        assertTrue(http.getMessage().contains("Disallowed"));
        assertThrows(IOException.class, () -> ArtworkHttp.get("https://evil.example/x.png"));
    }

    @Test
    void cacheFileNamesAreStablePerGameAndKind() {
        ArtworkDiskCache cache = new ArtworkDiskCache(dir);
        assertEquals(dir.resolve("570-COVER.jpg"), cache.fileFor(game("steam:570"), Artwork.Kind.COVER, ""));
        Path epic = cache.fileFor(game("epic:abc"), Artwork.Kind.BANNER, "");
        assertEquals(epic, cache.fileFor(game("epic:abc"), Artwork.Kind.BANNER, ""));
        assertNotEquals(epic, cache.fileFor(game("epic:abc"), Artwork.Kind.COVER, ""));
        assertTrue(epic.getFileName().toString().startsWith("art-"));
    }

    @Test
    void trimRemovesOldestCacheFilesOnlyAndTracksSize() throws IOException {
        ArtworkDiskCache cache = new ArtworkDiskCache(dir);
        byte[] mb = new byte[700 * 1024];
        cache.store(dir.resolve("1-COVER.jpg"), mb);
        cache.store(dir.resolve("2-COVER.jpg"), mb);
        Files.setLastModifiedTime(dir.resolve("1-COVER.jpg"), FileTime.fromMillis(1_000));
        Path userFile = Files.writeString(dir.resolve("notes.txt"), "keep me");

        cache.trim(1);
        assertFalse(Files.exists(dir.resolve("1-COVER.jpg")), "oldest cache file removed");
        assertTrue(Files.exists(dir.resolve("2-COVER.jpg")));
        assertTrue(Files.exists(userFile), "files outside the cache naming pattern are never deleted");
        assertEquals(mb.length, cache.sizeBytes());
        assertEquals(List.of(), Files.list(dir).filter(p -> p.toString().endsWith(".tmp")).toList(), "no temp files left");
    }
}
