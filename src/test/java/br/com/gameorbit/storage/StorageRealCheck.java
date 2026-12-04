package br.com.gameorbit.storage;

import br.com.gameorbit.Detector;
import br.com.gameorbit.Game;

import java.io.PrintWriter;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Read-only real-world check (run by {@code scripts/storage-real-check.ps1}, never by the test suite):
 * detects this computer's games with the normal detectors (read only, no database), lists the volumes,
 * then measures every install folder twice with independent walkers (native Win32 and portable NIO) and
 * compares with the size recorded by Steam/Epic. Finally it times a full {@link StorageService} refresh
 * with the app's scheduler and a cache in a temporary folder.
 *
 * <p>Usage: {@code StorageRealCheck <output-folder>}. The detailed per-game report (names and paths of
 * this computer) goes to the output folder; stdout gets only per-platform totals.
 */
public final class StorageRealCheck {
    public static void main(String[] args) throws Exception {
        Path out = Path.of(args[0]);
        Files.createDirectories(out);
        var bean = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();

        long t0 = System.nanoTime();
        Detector.Result scan = Detector.scan(List.of());
        long detectMs = ms(t0);
        VolumeService vs = VolumeService.system();
        t0 = System.nanoTime();
        List<StorageVolume> volumes = vs.volumes();
        long volumeMs = ms(t0);
        InstallPathResolver resolver = InstallPathResolver.system(vs);
        ManifestSizes manifests = ManifestSizes.system();

        Map<String, long[]> perPlatform = new TreeMap<>(); // games, nativeBytes, manifestBytes, manifestGames, maxDiffPermille, walkMs
        try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(out.resolve("per-game.tsv"), StandardCharsets.UTF_8))) {
            w.println("id\tname\tplatform\tstatus\tvolume\tdir\tnativeLogical\tnativeAllocated\tnioLogical\tmanifest\tfiles\tlinksSkipped\tdenied\thardLinkDups\tnativeMs\tnioMs");
            for (Game g : scan.games()) {
                if (!g.installed()) continue;
                var r = resolver.resolve(g);
                String group = StorageAggregator.group(g);
                long[] acc = perPlatform.computeIfAbsent(group, k -> new long[6]);
                acc[0]++;
                if (!r.ok()) {
                    w.println(String.join("\t", g.id(), g.name(), group, r.status().name(), "", String.valueOf(r.directory()), "", "", "", "", "", "", "", "", "", ""));
                    continue;
                }
                var vol = vs.volumeFor(r.directory());
                long cluster = vol.map(StorageVolume::blockSize).orElse(0L);
                boolean ntfs = vol.map(StorageVolume::ntfs).orElse(false);
                long a = System.nanoTime();
                var nat = DirectorySizer.system().measure(r.directory(), cluster, ntfs, () -> false);
                long natMs = ms(a);
                a = System.nanoTime();
                var nio = DirectorySizer.nio().measure(r.directory(), cluster, ntfs, () -> false);
                long nioMs = ms(a);
                var man = manifests.size(g, r.directory());
                acc[1] += Math.max(0, nat.logicalBytes());
                acc[5] += natMs;
                if (man.isPresent() && nat.hasSize()) {
                    acc[2] += man.get().bytes();
                    acc[3]++;
                    long diff = Math.abs(man.get().bytes() - nat.logicalBytes()) * 1000 / Math.max(1, man.get().bytes());
                    acc[4] = Math.max(acc[4], diff);
                }
                w.println(String.join("\t", g.id(), g.name(), group, nat.outcome().name(), vol.map(StorageVolume::id).orElse(""),
                        r.directory().toString(), Long.toString(nat.logicalBytes()), Long.toString(nat.allocatedBytes()),
                        Long.toString(nio.logicalBytes()), man.map(m -> Long.toString(m.bytes())).orElse(""), Long.toString(nat.files()),
                        Long.toString(nat.skippedLinks()), Long.toString(nat.deniedDirectories()), Long.toString(nat.hardLinkDuplicates()),
                        Long.toString(natMs), Long.toString(nioMs)));
            }
        }

        // Full refresh as the page does it (2 threads, 1 per volume, temporary cache), cold cache.
        Path tmpCache = Files.createTempDirectory("gameorbit-storage-check");
        Runtime rt = Runtime.getRuntime();
        System.gc();
        long heapBefore = rt.totalMemory() - rt.freeMemory();
        long cpuBefore = bean.getProcessCpuTime();
        long wall = System.nanoTime();
        long[] peakHeap = {heapBefore};
        try (StorageService s = new StorageService(vs, resolver, manifests, DirectorySizer::system,
                MeasurementCache.inDataDir(tmpCache), Clock.systemUTC(), 2, 1)) {
            s.addListener(() -> peakHeap[0] = Math.max(peakHeap[0], rt.totalMemory() - rt.freeMemory()));
            s.refresh(scan.games(), true);
            s.awaitIdle(30, TimeUnit.MINUTES);
            long refreshMs = ms(wall);
            long cpuMs = (bean.getProcessCpuTime() - cpuBefore) / 1_000_000;
            long[] st = s.walkStats();
            var usage = StorageAggregator.aggregate(s.volumes(), byId(scan.games()), s.measurements());
            try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(out.resolve("summary.txt"), StandardCharsets.UTF_8))) {
                w.printf("detectors=%d ms, volumes=%d ms, volumes listed=%d%n", detectMs, volumeMs, volumes.size());
                for (StorageVolume v : volumes) {
                    w.printf("volume %s fs=%s media=%s bus=%s total=%d free=%d%n", v.shortName(), v.fileSystem(), v.media(), v.bus(), v.totalBytes(), v.freeBytes());
                }
                w.printf("refresh (cold, forced walk)=%d ms, walks=%d, walk ms (sum)=%d, files=%d, process CPU=%d ms, heap before=%d MiB, peak heap seen=%d MiB, cpus=%d%n",
                        refreshMs, st[0], st[1], st[2], cpuMs, heapBefore >> 20, peakHeap[0] >> 20, rt.availableProcessors());
                for (var u : usage) {
                    w.printf("bar %s games=%d other=%d free=%d estimate=%s overflow=%s measured=%d unmeasured=%d%n", u.volume().shortName(),
                            u.gameBytes(), u.otherBytes(), u.freeBytes(), u.estimate(), u.overflow(), u.measuredGames(), u.unmeasuredGames());
                }
            }
            // Warm run: everything from the cache, nothing walked.
            long warm = System.nanoTime();
            try (StorageService s2 = new StorageService(vs, resolver, manifests, DirectorySizer::system,
                    MeasurementCache.inDataDir(tmpCache), Clock.systemUTC(), 2, 1)) {
                s2.refresh(scan.games(), false);
                s2.awaitIdle(30, TimeUnit.MINUTES);
                Files.writeString(out.resolve("summary.txt"), String.format("refresh (warm cache)=%d ms, walks=%d%n", ms(warm), s2.walkStats()[0]),
                        StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.APPEND);
            }
        }
        System.out.println("platform\tgames\tmeasuredBytes\tmanifestGames\tmanifestBytes\tmaxManifestDiff(permille)\twalkMs");
        perPlatform.forEach((k, v) -> System.out.println(k + "\t" + v[0] + "\t" + v[1] + "\t" + v[3] + "\t" + v[2] + "\t" + v[4] + "\t" + v[5]));
        System.out.println("details: " + out);
    }

    private static Map<String, Game> byId(List<Game> games) {
        Map<String, Game> m = new HashMap<>();
        for (Game g : games) m.put(g.id(), g);
        return m;
    }

    private static long ms(long start) {
        return Duration.ofNanos(System.nanoTime() - start).toMillis();
    }
}
