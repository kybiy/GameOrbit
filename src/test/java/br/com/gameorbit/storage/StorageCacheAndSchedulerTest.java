package br.com.gameorbit.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Disposable measurement cache and the bounded, pausable scheduler. */
class StorageCacheAndSchedulerTest {
    @TempDir Path dir;
    private static final Instant NOW = Instant.parse("2026-12-04T12:00:00Z");

    private static StorageMeasurement walk(String id, String folder, long bytes, String stamp, Instant at) {
        return new StorageMeasurement(id, folder, "C:\\", bytes, bytes + 10, true, 3, StorageMeasurement.Source.DISK_WALK,
                at, StorageMeasurement.Accuracy.EXACT, StorageMeasurement.Status.MEASURED, stamp);
    }

    @Test
    void cacheSurvivesRestartsAndExpiresOrInvalidates() throws Exception {
        Path file = dir.resolve("storage-cache/measurements-v1.tsv");
        var cache = new MeasurementCache(file, Duration.ofDays(7));
        cache.put(walk("local:a\tb", "C:\\Games\\A\\new\nline", 1234, "", NOW));
        cache.put(walk("steam:1", "C:\\S\\common\\X", 99, "steam:99:1:4", NOW));
        cache.put(new StorageMeasurement("steam:2", "C:\\S", "C:\\", 5, -1, false, 0, StorageMeasurement.Source.STEAM_MANIFEST,
                NOW, StorageMeasurement.Accuracy.EXACT, StorageMeasurement.Status.MEASURED, ""));
        cache.put(StorageMeasurement.without("local:z", "C:\\Z", "C:\\", StorageMeasurement.Status.INACCESSIBLE, NOW));
        cache.flush();
        assertEquals(MeasurementCache.HEADER, Files.readAllLines(file).getFirst());
        try (var files = Files.list(file.getParent())) {
            assertEquals(1, files.count(), "no temporary file left behind");
        }

        var again = new MeasurementCache(file, Duration.ofDays(7));
        assertEquals(2, again.size(), "only sized disk walks are cached");
        var a = again.get("local:a\tb", "c:\\games\\a\\new\nline", "", NOW.plusSeconds(60)).orElseThrow();
        assertEquals(1234, a.logicalBytes());
        assertTrue(again.get("local:a\tb", "C:\\Games\\Other", "", NOW).isEmpty(), "folder changed");
        assertTrue(again.get("steam:1", "C:\\S\\common\\X", "steam:100:2:4", NOW).isEmpty(), "manifest changed");
        assertTrue(again.get("steam:1", "C:\\S\\common\\X", "steam:99:1:4", NOW.plus(Duration.ofDays(8))).isEmpty(), "expired");
        assertTrue(again.get("steam:1", "C:\\S\\common\\X", "steam:99:1:4", NOW.minus(Duration.ofDays(1))).isEmpty(), "clock went back");
        again.remove("steam:1");
        again.flush();
        assertEquals(1, new MeasurementCache(file, Duration.ofDays(7)).size());
    }

    @Test
    void damagedOrUnknownCacheFilesAreIgnoredAndReplaced() throws Exception {
        Path file = dir.resolve("m.tsv");
        Files.writeString(file, "SomethingElse\t9\nx\n", StandardCharsets.UTF_8);
        var cache = new MeasurementCache(file, Duration.ofDays(7));
        assertEquals(0, cache.size());
        cache.flush();
        assertEquals(List.of(MeasurementCache.HEADER), Files.readAllLines(file), "rewritten with the current header");

        Files.writeString(file, MeasurementCache.HEADER + "\nonly\tthree\tfields\n"
                + "id\tC:\\X\tC:\\\tNaN\t1\t1\t1\tDISK_WALK\t1\tEXACT\tMEASURED\t\n", StandardCharsets.UTF_8);
        assertEquals(0, new MeasurementCache(file, Duration.ofDays(7)).size(), "damaged lines skipped");
        assertEquals("a\\b\tc\nd", MeasurementCache.unesc(MeasurementCache.esc("a\\b\tc\nd")));
    }

    @Test
    void schedulerLimitsEachVolumeAndCoalescesKeys() throws Exception {
        List<StorageMeasurement> done = new CopyOnWriteArrayList<>();
        Map<String, AtomicInteger> active = new ConcurrentHashMap<>();
        AtomicInteger maxSameVolume = new AtomicInteger(), maxTotal = new AtomicInteger(), total = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1);
        try (var s = new MeasurementScheduler(2, 1, done::add)) {
            for (String key : List.of("c1", "c2", "c3", "d1")) {
                String vol = key.startsWith("c") ? "C:\\" : "D:\\";
                assertTrue(s.submit(key, vol, cancelled -> {
                    int now = active.computeIfAbsent(vol, v -> new AtomicInteger()).incrementAndGet();
                    maxSameVolume.accumulateAndGet(now, Math::max);
                    maxTotal.accumulateAndGet(total.incrementAndGet(), Math::max);
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    active.get(vol).decrementAndGet();
                    total.decrementAndGet();
                    return StorageMeasurement.without(key, "", vol, StorageMeasurement.Status.NOT_FOUND, NOW);
                }));
            }
            assertFalse(s.submit("c2", "C:\\", c -> null), "already queued: no overlapping refresh");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (total.get() < 2 && System.nanoTime() < deadline) Thread.sleep(5); // both walks started
            assertEquals(2, total.get(), "c1 and d1 started");
            assertEquals(2, s.runningCount(), "c1 and d1 run; c2/c3 wait for C:");
            assertFalse(s.submit("c1", "C:\\", c -> null), "already running");
            release.countDown();
            assertTrue(s.awaitIdle(10, TimeUnit.SECONDS));
            assertEquals(1, maxSameVolume.get());
            assertEquals(2, maxTotal.get());
            assertEquals(4, done.size());
        }
    }

    @Test
    void pausingCancelsRunningWalksAndResumesThemLater() throws Exception {
        List<StorageMeasurement> done = new CopyOnWriteArrayList<>();
        AtomicInteger runs = new AtomicInteger();
        CountDownLatch started = new CountDownLatch(1);
        try (var s = new MeasurementScheduler(1, 1, done::add)) {
            s.submit("g", "C:\\", cancelled -> {
                int n = runs.incrementAndGet();
                started.countDown();
                if (n == 1) {
                    long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                    while (!cancelled.getAsBoolean() && System.nanoTime() < end) Thread.onSpinWait();
                    return StorageMeasurement.without("g", "", "C:\\", StorageMeasurement.Status.CANCELLED, NOW);
                }
                return StorageMeasurement.without("g", "", "C:\\", StorageMeasurement.Status.NOT_FOUND, NOW);
            });
            assertTrue(started.await(5, TimeUnit.SECONDS));
            s.setPaused(true);
            assertTrue(s.awaitIdle(5, TimeUnit.SECONDS));
            assertEquals(1, s.queuedCount(), "cancelled walk went back to the queue");
            assertTrue(done.isEmpty(), "a cancelled walk delivers nothing");
            Thread.sleep(100);
            assertEquals(1, runs.get(), "nothing starts while paused");
            s.setPaused(false);
            assertTrue(s.awaitIdle(5, TimeUnit.SECONDS));
            assertEquals(2, runs.get());
            assertEquals(1, done.size());

            s.setPaused(true);
            s.submit("h", "C:\\", c -> null);
            s.cancelAll();
            assertEquals(0, s.queuedCount());
            assertFalse(s.busy());
        }
        assertThrows(IllegalArgumentException.class, () -> new MeasurementScheduler(0, 1, null));
    }
}
