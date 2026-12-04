package br.com.gameorbit.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static br.com.gameorbit.storage.StorageTestSupport.file;
import static org.junit.jupiter.api.Assertions.*;

/** Folder walks: links never followed, hard links once, errors never shown as 0 bytes. */
class DirectorySizerTest {
    @TempDir Path dir;

    private Path tree() throws Exception {
        Path game = dir.resolve("Game");
        file(game.resolve("a.bin"), 1000);
        file(game.resolve("data/b.bin"), 5000);
        file(game.resolve("data/deep/c.bin"), 123);
        Files.createDirectories(game.resolve("empty"));
        return game;
    }

    @Test
    void nioAndNativeWalksAgreeOnLogicalSize() throws Exception {
        Path game = tree();
        for (DirectorySizer s : List.of(DirectorySizer.nio(), DirectorySizer.system())) {
            var r = s.measure(game, 4096, true, () -> false);
            assertEquals(DirectorySizer.Outcome.COMPLETE, r.outcome());
            assertEquals(6123, r.logicalBytes());
            assertEquals(3, r.files());
            assertEquals(4, r.directories());
            assertTrue(r.allocatedBytes() >= 0);
        }
        var nio = DirectorySizer.nio().measure(game, 4096, true, () -> false);
        assertFalse(nio.allocatedExact(), "the portable walk only estimates allocation");
        assertEquals(3 * 4096 + 4096, nio.allocatedBytes(), "rounded up to the cluster per file");
        assertEquals(-1, DirectorySizer.nio().measure(game, 0, true, () -> false).allocatedBytes(), "no cluster: allocation unknown");
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void junctionsAreNeverFollowedAndRealAllocationIsReported() throws Exception {
        Path game = tree();
        Path outside = dir.resolve("Outside");
        file(outside.resolve("huge.bin"), 200_000);
        Process p = new ProcessBuilder("cmd", "/c", "mklink", "/J", game.resolve("link").toString(), outside.toString())
                .redirectErrorStream(true).start();
        assertTrue(p.waitFor(20, TimeUnit.SECONDS));
        assertEquals(0, p.exitValue(), new String(p.getInputStream().readAllBytes()));
        // A junction back to the parent would loop forever if followed.
        Process loop = new ProcessBuilder("cmd", "/c", "mklink", "/J", game.resolve("data/up").toString(), game.toString()).start();
        assertTrue(loop.waitFor(20, TimeUnit.SECONDS));

        for (DirectorySizer s : List.of(DirectorySizer.nio(), DirectorySizer.system())) {
            var r = s.measure(game, 4096, true, () -> false);
            assertEquals(6123, r.logicalBytes(), "junction target not counted");
            assertEquals(2, r.skippedLinks());
        }
        var nativeResult = DirectorySizer.system().measure(game, 4096, true, () -> false);
        assertTrue(nativeResult.allocatedExact(), "native lister reports real allocation");
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void hardLinksCountOnceOnNtfs() throws Exception {
        Path game = tree();
        Files.createLink(game.resolve("data/a-link.bin"), game.resolve("a.bin"));
        assumeNtfs();
        var r = DirectorySizer.system().measure(game, 4096, true, () -> false);
        assertEquals(6123, r.logicalBytes());
        assertEquals(1, r.hardLinkDuplicates());
        assertEquals(7123, DirectorySizer.system().measure(game, 4096, false, () -> false).logicalBytes(),
                "without dedupe (non-NTFS) each name counts");
    }

    private void assumeNtfs() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.getFileStore(dir).type().equalsIgnoreCase("NTFS"));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void deniedFoldersAreUnknownNotZero() throws Exception {
        Path game = tree();
        Path locked = game.resolve("data");
        String user = System.getenv("USERNAME");
        assertEquals(0, icacls(locked, "/deny", user + ":(OI)(CI)(RX)"));
        try {
            for (DirectorySizer s : List.of(DirectorySizer.nio(), DirectorySizer.system())) {
                var sub = s.measure(game, 4096, true, () -> false);
                assertEquals(DirectorySizer.Outcome.PARTIAL, sub.outcome());
                assertEquals(1000, sub.logicalBytes(), "only the readable part");
                assertEquals(1, sub.deniedDirectories());
                var root = s.measure(locked, 4096, true, () -> false);
                assertEquals(DirectorySizer.Outcome.ACCESS_DENIED, root.outcome());
                assertFalse(root.hasSize(), "never reported as 0 bytes");
            }
        } finally {
            icacls(locked, "/remove:d", user);
        }
    }

    private static int icacls(Path p, String op, String who) throws Exception {
        Process pr = new ProcessBuilder("icacls", p.toString(), op, who).redirectErrorStream(true).start();
        pr.getInputStream().readAllBytes();
        assertTrue(pr.waitFor(20, TimeUnit.SECONDS));
        return pr.exitValue();
    }

    @Test
    void missingFolderCancellationAndVanishingFiles() throws Exception {
        Path game = tree();
        assertEquals(DirectorySizer.Outcome.NOT_FOUND, DirectorySizer.nio().measure(dir.resolve("nope"), 0, false, () -> false).outcome());
        assertEquals(DirectorySizer.Outcome.NOT_FOUND, DirectorySizer.nio().measure(game.resolve("a.bin"), 0, false, () -> false).outcome());
        var cancelled = DirectorySizer.nio().measure(game, 0, false, () -> true);
        assertEquals(DirectorySizer.Outcome.CANCELLED, cancelled.outcome());
        assertFalse(cancelled.hasSize());

        AtomicInteger calls = new AtomicInteger();
        var stopsLater = DirectorySizer.nio().measure(game, 0, false, () -> calls.incrementAndGet() > 2);
        assertEquals(DirectorySizer.Outcome.CANCELLED, stopsLater.outcome(), "checked between directories");

        // A subfolder deleted during the walk and an entry that vanished while being read.
        DirectoryLister flaky = new DirectoryLister() {
            @Override public Listing list(String d, Entries out) {
                if (d.endsWith("gone")) return Listing.GONE;
                if (d.endsWith("broken")) return Listing.FAILED;
                out.entry("f", false, false, 10, -1, 0);
                out.vanished();
                if (!d.endsWith("gone") && !d.endsWith("broken") && !d.contains("sub")) {
                    out.entry("gone", true, false, 0, -1, 0);
                    out.entry("broken", true, false, 0, -1, 0);
                    out.entry("sub", true, false, 0, -1, 0);
                }
                return Listing.OK;
            }

            @Override public boolean reportsAllocation() { return false; }

            @Override public boolean reportsFileIds() { return false; }
        };
        var r = new DirectorySizer(flaky).measure(game, 0, false, () -> false);
        assertEquals(DirectorySizer.Outcome.PARTIAL, r.outcome(), "an unreadable subfolder makes it partial");
        assertEquals(20, r.logicalBytes());
        assertEquals(3, r.vanished(), "two vanished entries plus one vanished folder");
        assertEquals(1, r.deniedDirectories());
    }

    @Test
    void longSetDeduplicatesAcrossGrowth() {
        var set = new DirectorySizer.LongSet();
        for (long i = 0; i < 5000; i++) assertTrue(set.add(i * 7919));
        for (long i = 0; i < 5000; i++) assertFalse(set.add(i * 7919));
        assertEquals(5000, set.size());
        assertTrue(set.add(-1));
        assertFalse(set.add(-1));
    }
}
