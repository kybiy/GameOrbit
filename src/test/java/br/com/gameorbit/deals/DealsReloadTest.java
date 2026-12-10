package br.com.gameorbit.deals;

import br.com.gameorbit.deals.DealsService.Problem;
import br.com.gameorbit.deals.DealsService.Status;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

/** Local feed replaced by the generator while the Deals page is open: detected cheaply, never loses the good copy. */
class DealsReloadTest {
    @TempDir Path dir;
    private static final Instant NOW = Instant.parse("2026-12-04T12:00:00Z");

    private DealsService service(String source) {
        DealsLogicTest.MutableClock clock = new DealsLogicTest.MutableClock();
        return new DealsService(() -> source, FeedCache.inDataDir(dir.resolve("data")), clock, Runnable::run, () -> new DealsLogicTest.DirectExecutor());
    }

    /** Writes like the generator: a temporary file moved over the target. */
    private void replace(Path target, byte[] content, long modifiedMillis) throws IOException {
        Path tmp = Files.createTempFile(target.getParent(), ".feed-", ".tmp");
        Files.write(tmp, content);
        Files.setLastModifiedTime(tmp, FileTime.fromMillis(modifiedMillis));
        try {
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** The valid fixture, optionally generated at another time (a new generation of the feed). */
    private byte[] valid(String generatedAt) throws IOException {
        String json = new String(DealsLogicTest.fixture("feed-valid.json"), StandardCharsets.UTF_8);
        if (generatedAt != null) json = json.replace("2026-12-07T10:00:00Z", generatedAt);
        return json.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void anUnchangedFileCostsNothingAndStartsNoLoad() throws Exception {
        Path feed = dir.resolve("feeds/feed-v1.json");
        Files.createDirectories(feed.getParent());
        replace(feed, valid(null), 1_000_000L);
        var s = service(feed.toString());
        assertTrue(s.watchesLocalFile());
        assertTrue(s.load(false));
        assertEquals(Status.OK, s.state().status());
        assertFalse(s.reloadIfLocalChanged(), "same modified time and size");
        assertFalse(s.reloadIfLocalChanged());
    }

    @Test
    void aReplacedFileIsReloadedWithoutRestartingTheApp() throws Exception {
        Path feed = dir.resolve("feeds/feed-v1.json");
        Files.createDirectories(feed.getParent());
        replace(feed, valid(null), 1_000_000L);
        var s = service(feed.toString());
        s.load(false);
        assertEquals(Instant.parse("2026-12-07T10:00:00Z"), s.state().feed().generatedAt());
        // The generator publishes the next generation of the feed.
        replace(feed, valid("2026-12-07T11:00:00Z"), 2_000_000L);
        assertTrue(s.reloadIfLocalChanged());
        assertEquals(Status.OK, s.state().status());
        assertEquals(Instant.parse("2026-12-07T11:00:00Z"), s.state().feed().generatedAt(), "the new generation is shown");
        assertFalse(s.reloadIfLocalChanged(), "already read this version");
    }

    @Test
    void anInvalidReplacementKeepsTheLastGoodFeedAndIsNotReadAgainUntilItChanges() throws Exception {
        Path feed = dir.resolve("feeds/feed-v1.json");
        Files.createDirectories(feed.getParent());
        replace(feed, valid(null), 1_000_000L);
        var s = service(feed.toString());
        s.load(false);
        DealsFeed good = s.state().feed();
        replace(feed, "{ this is not json".getBytes(StandardCharsets.UTF_8), 2_000_000L);
        assertTrue(s.reloadIfLocalChanged());
        assertEquals(Status.CACHED, s.state().status(), "the last good copy is shown");
        assertEquals(Problem.INVALID_JSON, s.state().problem());
        assertEquals(good, s.state().feed(), "same content as before");
        assertTrue(s.state().stale(NOW), "flagged as possibly outdated");
        assertFalse(s.reloadIfLocalChanged(), "the same bad file is not parsed again every poll");
        replace(feed, valid("2026-12-07T12:00:00Z"), 3_000_000L);
        assertTrue(s.reloadIfLocalChanged());
        assertEquals(Status.OK, s.state().status());
        assertEquals(Problem.NONE, s.state().problem());
    }

    @Test
    void aFileThatIsMissingForAMomentCountsAsUnchanged() throws Exception {
        Path feed = dir.resolve("feeds/feed-v1.json");
        Files.createDirectories(feed.getParent());
        replace(feed, valid(null), 1_000_000L);
        var s = service(feed.toString());
        s.load(false);
        Files.delete(feed);
        assertFalse(s.reloadIfLocalChanged(), "no flash of an error while the generator swaps the file");
        assertEquals(Status.OK, s.state().status());
    }

    @Test
    void remoteAndUnconfiguredSourcesAreNeverWatched() {
        assertFalse(service("").watchesLocalFile());
        assertFalse(service("https://example.org/feed.json").watchesLocalFile());
        assertFalse(service("").reloadIfLocalChanged());
        assertFalse(service("https://example.org/feed.json").reloadIfLocalChanged());
    }
}
