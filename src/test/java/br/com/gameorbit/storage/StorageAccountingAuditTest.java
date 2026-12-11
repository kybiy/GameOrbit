package br.com.gameorbit.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static br.com.gameorbit.storage.StorageTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Audit of the storage accounting on a real NTFS folder tree, measured with the native walker (real allocation):
 * nested categories, games and caches never count twice, compressed and sparse files report their allocation, and
 * interrupted scans are never presented as complete. Hard links shared between two separate folders are a known,
 * documented double count (see docs/STORAGE-ACCOUNTING-AUDIT.md) and are pinned here so a change is noticed.
 */
@EnabledOnOs(OS.WINDOWS)
class StorageAccountingAuditTest {
    @TempDir Path dir;

    private static long run(String... cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        p.getInputStream().readAllBytes();
        return p.waitFor();
    }

    private DirectorySizer.Result walk(Path p) {
        return DirectorySizer.system().measure(p, 4096, true, () -> false);
    }

    @Test
    void aCompressedFileReportsLessAllocationThanItsLogicalSize() throws Exception {
        Path f = dir.resolve("compressible.bin");
        Files.write(f, new byte[512 * 1024]); // zeros compress to almost nothing
        assumeTrue(run("compact", "/c", f.toString()) == 0, "NTFS compression is not available here");
        var r = walk(dir);
        assertEquals(512 * 1024, r.logicalBytes());
        assertTrue(r.allocatedExact(), "allocation comes from the file system, not an estimate");
        assertTrue(r.allocatedBytes() < r.logicalBytes() / 2, "compressed: allocated " + r.allocatedBytes() + " vs logical " + r.logicalBytes());
    }

    @Test
    void aSparseFileReportsOnlyItsAllocatedRanges() throws Exception {
        Path f = dir.resolve("sparse.bin");
        Files.write(f, new byte[8]);
        assumeTrue(run("fsutil", "sparse", "setflag", f.toString()) == 0, "sparse files are not available here");
        try (var ch = java.nio.channels.FileChannel.open(f, java.nio.file.StandardOpenOption.WRITE)) {
            ch.position(64L * 1024 * 1024 - 1);
            ch.write(java.nio.ByteBuffer.wrap(new byte[]{1}));
        }
        var r = walk(dir);
        assertEquals(64L * 1024 * 1024, r.logicalBytes());
        assertTrue(r.allocatedBytes() < 1024 * 1024, "sparse: allocated " + r.allocatedBytes());
    }

    @Test
    void theNestedCategoriesGamesAndCachesAddUpToTheWholeWithoutDoubleCounting() throws Exception {
        Path appData = dir.resolve("Users/me/AppData/Local");
        Path temp = appData.resolve("Temp");
        Path chrome = appData.resolve("Google/Chrome/User Data");
        Path nvidia = appData.resolve("NVIDIA/DXCache");
        Path programFiles = dir.resolve("Program Files");
        Path game = programFiles.resolve("Game Co/Big Game");
        file(appData.resolve("own.bin"), 300_000);
        file(temp.resolve("t.bin"), 200_000);
        file(chrome.resolve("c.bin"), 400_000);
        file(nvidia.resolve("d.bin"), 100_000);
        file(programFiles.resolve("Tool/tool.bin"), 150_000);
        file(game.resolve("g.bin"), 900_000);
        VolumeService vs = new VolumeService(probeFor(dir, 100L * GIB, 40L * GIB));
        var entries = List.of(
                new BreakdownLocator.Entry(BreakdownCategory.APP_DATA, "AppData (Local)", appData.toRealPath()),
                new BreakdownLocator.Entry(BreakdownCategory.TEMPORARY, "Temp", temp.toRealPath()),
                new BreakdownLocator.Entry(BreakdownCategory.BROWSERS, "Chrome", chrome.toRealPath()),
                new BreakdownLocator.Entry(BreakdownCategory.APPLICATIONS, "Program Files", programFiles.toRealPath()));
        try (StorageService s = new StorageService(vs, new InstallPathResolver(vs, List.of()), new ManifestSizes(dir.resolve("epic")),
                DirectorySizer::system, new MeasurementCache(dir.resolve("m.tsv"), Duration.ofDays(1)), Clock.systemUTC(), 2, 1)) {
            s.measureFolders(entries.stream().map(BreakdownLocator.Entry::dir).toList(), true);
            assertTrue(await(s));
            var folders = s.folderMeasurements();
            long own = walk(appData).allocatedBytes() - walk(temp).allocatedBytes() - walk(chrome).allocatedBytes() - walk(nvidia).allocatedBytes();
            long gameBytes = walk(game).allocatedBytes(), cacheBytes = walk(nvidia).allocatedBytes();
            var counted = List.of(new StorageBreakdown.Counted(game.toRealPath(), gameBytes, true),
                    new StorageBreakdown.Counted(nvidia.toRealPath(), cacheBytes, true));
            StorageVolume v = vs.volumes().get(0);
            var r = StorageBreakdown.compute(v, entries, folders, counted, gameBytes, cacheBytes);
            Map<String, Long> net = new java.util.HashMap<>();
            r.lines().forEach(l -> net.put(l.label(), l.bytes()));
            assertEquals(walk(temp).allocatedBytes(), net.get("Temp"));
            assertEquals(walk(chrome).allocatedBytes(), net.get("Chrome"));
            assertEquals(own, net.get("AppData (Local)"), "AppData keeps only what its classified children and the cache do not hold");
            assertEquals(walk(programFiles).allocatedBytes() - gameBytes, net.get("Program Files"), "the installed game is not in Program Files too");
            long sumNet = net.values().stream().mapToLong(Long::longValue).sum();
            assertEquals(sumNet, r.classifiedBytes());
            // The identity of the bar: games + caches + classified + unclassified = what Windows reports as used.
            assertEquals(v.usedBytes(), gameBytes + cacheBytes + r.classifiedBytes() + r.unclassifiedBytes());
            assertFalse(r.overflow());
            assertEquals(StorageBreakdown.Kind.MEASURED, r.lines().stream().filter(l -> l.label().equals("AppData (Local)")).findFirst().orElseThrow().kind());
        }
    }

    @Test
    void aHardLinkSharedByTwoSeparateFoldersIsCountedInBothAKnownLimitation() throws Exception {
        Path a = dir.resolve("A");
        Path b = dir.resolve("B");
        Path original = a.resolve("shared.bin");
        file(original, 1_000_000);
        Files.createDirectories(b);
        try {
            Files.createLink(b.resolve("link.bin"), original);
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "hard links are not available here");
        }
        assertEquals(1_000_000, walk(a).logicalBytes());
        assertEquals(1_000_000, walk(b).logicalBytes(), "each walk sees the file once; the walks do not know about each other");
        // Inside one walk the link is counted once.
        assertEquals(1_000_000, walk(dir).logicalBytes());
        assertEquals(1, walk(dir).hardLinkDuplicates());
    }

    @Test
    void anInterruptedScanNeverReportsASize() throws Exception {
        for (int i = 0; i < 40; i++) file(dir.resolve("d" + i + "/x.bin"), 100);
        AtomicBoolean stop = new AtomicBoolean();
        var r = DirectorySizer.system().measure(dir, 4096, true, () -> stop.getAndSet(true) || false); // cancels at the second check
        assertEquals(DirectorySizer.Outcome.CANCELLED, r.outcome());
        assertFalse(r.hasSize(), "a cancelled walk has no usable size");
        var m = StorageService.toMeasurement("folder:x", dir.toString(), "C:\\", r, "", java.time.Instant.now());
        assertFalse(m.hasSize());
        assertEquals(StorageMeasurement.Status.CANCELLED, m.status());
    }
}
