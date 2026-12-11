package br.com.gameorbit.storage;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Splits the space a volume reports as used into games, graphics caches, measured folders and what is
 * still unknown. Everything here is arithmetic on measurements already taken; it never touches the disk.
 *
 * <ul>
 *   <li>Each folder keeps only what is not in a measured folder inside it: AppData loses Temp and the
 *       browser profiles, Program Files loses the games installed there, so no byte is counted twice.</li>
 *   <li>A line is {@link Kind#MEASURED} (exact), {@link Kind#ESTIMATED} (a subtraction used a size that
 *       is not exact or a walk found unreadable folders inside), {@link Kind#PARTIAL} (the walk could not
 *       read some folders, so the size is a lower bound), {@link Kind#INACCESSIBLE} (nothing readable),
 *       or {@link Kind#PENDING}.</li>
 *   <li>The remainder is {@code unclassified}: never negative. When the parts exceed what Windows reports
 *       as used, {@code overflow} is set instead of hiding the difference.</li>
 * </ul>
 */
public final class StorageBreakdown {
    private StorageBreakdown() {}

    public enum Kind { MEASURED, ESTIMATED, PARTIAL, INACCESSIBLE, PENDING }

    /** A folder already counted elsewhere on the drive bar (a game or a graphics cache). */
    public record Counted(Path dir, long bytes, boolean exact) {}

    public record Line(BreakdownCategory category, String label, Path dir, long bytes, long measuredBytes, Kind kind,
                       Instant measuredAt) {}

    public record Result(List<Line> lines, long classifiedBytes, long unclassifiedBytes, boolean estimate,
                         boolean overflow, int pending, int inaccessible) {}

    public static Result compute(StorageVolume volume, List<BreakdownLocator.Entry> entries,
                                 Map<String, StorageMeasurement> folders, List<Counted> counted,
                                 long gameBytes, long cacheBytes) {
        record Item(BreakdownLocator.Entry entry, String key, StorageMeasurement m) {}
        List<Item> items = new ArrayList<>();
        for (BreakdownLocator.Entry e : entries) {
            StorageMeasurement m = folders.get(StorageService.folderId(e.dir()));
            if (m != null && !m.volumeId().equalsIgnoreCase(volume.id())) continue;
            if (m == null && !onVolume(volume, e.dir())) continue;
            items.add(new Item(e, StorageAggregator.dirKey(e.dir().toString()), m));
        }
        items.sort(Comparator.comparingInt((Item i) -> i.key.length()).thenComparing(Item::key));
        List<Line> lines = new ArrayList<>();
        long classified = 0;
        boolean estimate = false;
        int pending = 0, inaccessible = 0;
        for (Item item : items) {
            StorageMeasurement m = item.m;
            if (m == null || !m.hasSize()) {
                Kind kind = m != null && m.status() == StorageMeasurement.Status.INACCESSIBLE ? Kind.INACCESSIBLE : Kind.PENDING;
                if (kind == Kind.INACCESSIBLE) inaccessible++;
                else pending++;
                // Never measured: no timestamp (the attempt that failed or has not run yet is not a measurement).
                lines.add(new Line(item.entry.category(), item.entry.label(), item.entry.dir(), 0, 0, kind, null));
                continue;
            }
            long measured = m.diskBytes();
            long inside = 0;
            boolean inexact = m.accuracy() != StorageMeasurement.Accuracy.EXACT;
            // Outermost measured folders strictly inside this one (sorted by path length, so inner ones come later).
            List<String> taken = new ArrayList<>();
            for (Item other : items) {
                if (other == item || other.m == null || !other.m.hasSize() || !inside(item.key, other.key)) continue;
                if (taken.stream().anyMatch(t -> inside(t, other.key) || t.equals(other.key))) continue;
                taken.add(other.key);
                inside += other.m.diskBytes();
                if (other.m.accuracy() != StorageMeasurement.Accuracy.EXACT) inexact = true;
            }
            for (Counted c : counted) {
                String ck = StorageAggregator.dirKey(c.dir().toString());
                if (!inside(item.key, ck) || taken.stream().anyMatch(t -> t.equals(ck) || inside(t, ck))) continue;
                if (taken.stream().anyMatch(t -> inside(ck, t))) continue;
                taken.add(ck);
                inside += c.bytes();
                if (!c.exact()) inexact = true;
            }
            long net = Math.max(0, measured - inside);
            Kind kind = m.accuracy() == StorageMeasurement.Accuracy.PARTIAL ? Kind.PARTIAL
                    : inexact ? Kind.ESTIMATED : Kind.MEASURED;
            if (inside > measured) kind = Kind.ESTIMATED; // inner parts larger than the folder: sizes disagree
            if (kind != Kind.MEASURED) estimate = true;
            classified += net;
            lines.add(new Line(item.entry.category(), item.entry.label(), item.entry.dir(), net, measured, kind, m.measuredAt()));
        }
        long used = volume.usedBytes();
        long parts = gameBytes + cacheBytes + classified;
        boolean overflow = parts > used;
        long unclassified = Math.max(0, used - parts);
        lines.sort(Comparator.comparingLong(Line::bytes).reversed().thenComparing(Line::label));
        return new Result(List.copyOf(lines), classified, unclassified, estimate || pending > 0 || overflow, overflow, pending, inaccessible);
    }

    private static boolean onVolume(StorageVolume v, Path dir) {
        return dir.startsWith(v.root());
    }

    /** True when {@code inner} is strictly inside {@code outer} (both lower-case backslash keys). */
    static boolean inside(String outer, String inner) {
        String prefix = outer.endsWith("\\") ? outer : outer + "\\";
        return !inner.equals(outer) && inner.startsWith(prefix);
    }

    /** Category totals, largest first, for the category summary. */
    public static Map<BreakdownCategory, Long> byCategory(Result r) {
        Map<BreakdownCategory, Long> out = new java.util.EnumMap<>(BreakdownCategory.class);
        for (Line l : r.lines()) out.merge(l.category(), l.bytes(), Long::sum);
        return out;
    }
}
