package br.com.gameorbit.storage;

import br.com.gameorbit.Game;

import java.util.*;

/**
 * Splits each volume into platform segments, "other files" and free space.
 *
 * <ul>
 *   <li>Folders are deduplicated: two games with the same folder (League of Legends and Teamfight
 *       Tactics) or a folder inside another measured folder count once, for the outer folder.</li>
 *   <li>"Other files" = space the file system reports in use minus the deduplicated game bytes. It is
 *       never negative: when game sizes exceed the used space (logical sizes of compressed files, a stale
 *       manifest) the game part is scaled down to the used space for the bar and the volume is flagged
 *       {@link VolumeUsage#overflow()}.</li>
 *   <li>The result is an {@link VolumeUsage#estimate() estimate} whenever a game on the volume has no
 *       size yet, a size is partial or logical (manifest), or the bytes overflowed.</li>
 * </ul>
 * <p>Graphics caches ({@link GraphicsCache}) are separate segments. A measured cache is deducted from "other files"
 * only when its folder is not inside a folder that is already counted (a game folder or another cache),
 * because then its bytes are already in that total. A cache without a size yet is left inside "other files" and
 * marks the volume as an estimate. Games and caches together are scaled to the used space on overflow, never
 * hidden: the volume is flagged {@link VolumeUsage#overflow()}.
 *
 * Fractions of a volume never sum to more than 1.
 */
public final class StorageAggregator {
    private StorageAggregator() {}

    public record Segment(String group, long bytes, int games, double fraction) {}

    /** A graphics cache folder with its measurement (null while nothing is known). */
    public record CacheUsage(GraphicsCache cache, StorageMeasurement measurement) {}

    public record VolumeUsage(StorageVolume volume, List<Segment> segments, long gameBytes, long otherBytes,
                              long freeBytes, double otherFraction, double freeFraction, boolean estimate,
                              boolean overflow, int measuredGames, int unmeasuredGames,
                              List<Segment> cacheSegments, long cacheBytes, int unmeasuredCaches) {}

    /** Storage group of a game: its library platform, with Roblox apart (the library files it under Local). */
    public static String group(Game g) {
        if (g == null) return "Outros";
        if (g.robloxPlayer()) return "Roblox";
        String p = g.platform();
        return p == null || p.isBlank() ? "Outros" : p;
    }

    public static List<VolumeUsage> aggregate(List<StorageVolume> volumes, Map<String, Game> games,
                                              Map<String, StorageMeasurement> measurements) {
        return aggregate(volumes, games, measurements, List.of());
    }

    public static List<VolumeUsage> aggregate(List<StorageVolume> volumes, Map<String, Game> games,
                                              Map<String, StorageMeasurement> measurements, List<CacheUsage> caches) {
        List<VolumeUsage> out = new ArrayList<>();
        for (StorageVolume v : volumes) out.add(volume(v, games, measurements, caches));
        return out;
    }

    public static VolumeUsage volume(StorageVolume v, Map<String, Game> games, Map<String, StorageMeasurement> measurements) {
        return volume(v, games, measurements, List.of());
    }

    public static VolumeUsage volume(StorageVolume v, Map<String, Game> games, Map<String, StorageMeasurement> measurements,
                                     List<CacheUsage> caches) {
        record Item(String dir, String gameId, String group, long bytes, boolean exact) {}
        List<Item> items = new ArrayList<>();
        int unmeasured = 0;
        for (StorageMeasurement m : measurements.values()) {
            if (!m.volumeId().equalsIgnoreCase(v.id())) continue;
            Game g = games.get(m.gameId());
            if (g == null || !g.installed()) continue;
            if (!m.hasSize()) {
                if (m.status() != StorageMeasurement.Status.NOT_INSTALLED) unmeasured++;
                continue;
            }
            boolean exact = m.accuracy() == StorageMeasurement.Accuracy.EXACT && m.allocatedExact();
            items.add(new Item(dirKey(m.installDir()), m.gameId(), group(g), m.diskBytes(), exact));
        }
        items.sort(Comparator.comparingInt((Item i) -> i.dir.length()).thenComparing(Item::dir).thenComparing(Item::gameId));
        List<String> roots = new ArrayList<>();
        Map<String, long[]> byGroup = new TreeMap<>();
        long gameBytes = 0;
        boolean estimate = unmeasured > 0;
        int measured = 0;
        for (Item i : items) {
            measured++;
            if (covered(roots, i.dir)) continue; // shared or nested folder: already counted
            roots.add(i.dir);
            gameBytes += i.bytes;
            long[] acc = byGroup.computeIfAbsent(i.group, k -> new long[2]);
            acc[0] += i.bytes;
            acc[1]++;
            if (!i.exact) estimate = true;
        }
        // Graphics caches: counted once, never inside a folder that is already counted.
        record CacheItem(String dir, String vendor, long bytes, boolean exact) {}
        List<CacheItem> cacheItems = new ArrayList<>();
        int unmeasuredCaches = 0;
        for (CacheUsage cu : caches == null ? List.<CacheUsage>of() : caches) {
            StorageMeasurement m = cu.measurement();
            if (m == null || !m.volumeId().equalsIgnoreCase(v.id())) continue;
            if (!m.hasSize()) {
                if (m.status() != StorageMeasurement.Status.NOT_FOUND && m.status() != StorageMeasurement.Status.NOT_INSTALLED) unmeasuredCaches++;
                continue;
            }
            cacheItems.add(new CacheItem(dirKey(m.installDir()), cu.cache().vendor().name(), m.diskBytes(),
                    m.accuracy() == StorageMeasurement.Accuracy.EXACT && m.allocatedExact()));
        }
        cacheItems.sort(Comparator.comparingInt((CacheItem i) -> i.dir.length()).thenComparing(CacheItem::dir));
        Map<String, long[]> byVendor = new TreeMap<>();
        long cacheBytes = 0;
        for (CacheItem c : cacheItems) {
            if (covered(roots, c.dir)) continue; // already inside a counted game folder or cache
            roots.add(c.dir);
            cacheBytes += c.bytes;
            long[] acc = byVendor.computeIfAbsent(c.vendor, k -> new long[2]);
            acc[0] += c.bytes;
            acc[1]++;
            if (!c.exact) estimate = true;
        }
        if (unmeasuredCaches > 0) estimate = true;

        long used = v.usedBytes();
        long counted = gameBytes + cacheBytes;
        boolean overflow = counted > used;
        double scale = overflow && counted > 0 ? (double) used / counted : 1.0;
        double total = Math.max(1, v.totalBytes());
        List<Segment> segments = new ArrayList<>();
        double sum = 0;
        for (var e : byGroup.entrySet()) {
            double f = Math.max(0, Math.min(1 - sum, e.getValue()[0] * scale / total));
            sum += f;
            segments.add(new Segment(e.getKey(), e.getValue()[0], (int) e.getValue()[1], f));
        }
        segments.sort(Comparator.comparingLong(Segment::bytes).reversed().thenComparing(Segment::group));
        List<Segment> cacheSegments = new ArrayList<>();
        for (var e : byVendor.entrySet()) {
            double f = Math.max(0, Math.min(1 - sum, e.getValue()[0] * scale / total));
            sum += f;
            cacheSegments.add(new Segment(e.getKey(), e.getValue()[0], (int) e.getValue()[1], f));
        }
        cacheSegments.sort(Comparator.comparingLong(Segment::bytes).reversed().thenComparing(Segment::group));
        long other = Math.max(0, used - counted);
        double otherFraction = Math.max(0, Math.min(1 - sum, other / total));
        sum += otherFraction;
        double freeFraction = Math.max(0, Math.min(1 - sum, v.freeBytes() / total));
        return new VolumeUsage(v, List.copyOf(segments), gameBytes, other, v.freeBytes(), otherFraction, freeFraction,
                estimate || overflow, overflow, measured, unmeasured, List.copyOf(cacheSegments), cacheBytes, unmeasuredCaches);
    }

    static String dirKey(String dir) {
        String s = dir.replace('/', '\\').toLowerCase(Locale.ROOT);
        while (s.endsWith("\\") && s.length() > 3) s = s.substring(0, s.length() - 1);
        return s;
    }

    private static boolean covered(List<String> roots, String dir) {
        for (String r : roots) {
            if (dir.equals(r)) return true;
            String prefix = r.endsWith("\\") ? r : r + "\\";
            if (dir.startsWith(prefix)) return true;
        }
        return false;
    }

    /** Folder of {@code gameId} is shared with, or inside, another measured game's folder (shown on the row). */
    public static Optional<String> coveredBy(String gameId, Map<String, StorageMeasurement> measurements) {
        StorageMeasurement self = measurements.get(gameId);
        if (self == null || self.installDir().isBlank()) return Optional.empty();
        String dir = dirKey(self.installDir());
        for (StorageMeasurement m : measurements.values()) {
            if (m.gameId().equals(gameId) || m.installDir().isBlank() || !m.hasSize()) continue;
            String other = dirKey(m.installDir());
            if (other.equals(dir) && m.gameId().compareTo(gameId) < 0) return Optional.of(m.gameId());
            if (!other.equals(dir) && dir.startsWith(other.endsWith("\\") ? other : other + "\\")) return Optional.of(m.gameId());
        }
        return Optional.empty();
    }
}
