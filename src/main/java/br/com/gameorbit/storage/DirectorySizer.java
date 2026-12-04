package br.com.gameorbit.storage;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.function.BooleanSupplier;

/**
 * Measures one install folder by walking it, without recursion and without ever following links.
 *
 * <ul>
 *   <li>Symbolic links, junctions and mount points inside the folder are skipped (counted in
 *       {@link Result#skippedLinks()}), so a link to another drive or to the parent folder can never
 *       inflate the size or loop.</li>
 *   <li>Hard links are counted once when the lister reports file ids (Windows, NTFS).</li>
 *   <li>A directory that cannot be read is counted in {@link Result#deniedDirectories()} and makes the
 *       result {@link Outcome#PARTIAL}; files that vanish during the walk are counted and skipped.</li>
 *   <li>{@code logicalBytes} is the sum of file sizes (what Explorer calls "Size"). {@code allocatedBytes}
 *       is the space really allocated when the lister reports it, otherwise an estimate rounded up to the
 *       cluster size ({@link Result#allocatedExact()} false), or -1 without a cluster size.</li>
 * </ul>
 */
public final class DirectorySizer {
    public enum Outcome { COMPLETE, PARTIAL, CANCELLED, NOT_FOUND, ACCESS_DENIED, FAILED }

    public record Result(long logicalBytes, long allocatedBytes, boolean allocatedExact, long files, long directories,
                         long skippedLinks, long deniedDirectories, long vanished, long hardLinkDuplicates,
                         Outcome outcome) {
        /** Bytes are meaningful only for a complete or partial walk. */
        public boolean hasSize() {
            return outcome == Outcome.COMPLETE || outcome == Outcome.PARTIAL;
        }
    }

    private final DirectoryLister lister;

    DirectorySizer(DirectoryLister lister) {
        this.lister = lister;
    }

    /** Native lister on Windows (real allocation and hard link ids), portable NIO lister elsewhere. */
    public static DirectorySizer system() {
        return new DirectorySizer(WindowsStorageApi.available() ? new WindowsStorageApi.Lister() : new DirectoryLister.Nio());
    }

    /** Portable NIO lister (no allocation or file ids); used as fallback and to cross-check. */
    public static DirectorySizer nio() {
        return new DirectorySizer(new DirectoryLister.Nio());
    }

    /**
     * @param root        install folder; the caller resolves it to its real path first
     * @param clusterSize allocation unit used for the estimate when the lister reports no allocation (0 = none)
     * @param dedupeIds   true when file ids are unique on this volume (NTFS)
     * @param cancelled   checked before every directory; true stops the walk with {@link Outcome#CANCELLED}
     */
    public Result measure(Path root, long clusterSize, boolean dedupeIds, BooleanSupplier cancelled) {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return empty(Outcome.NOT_FOUND);
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return empty(Outcome.NOT_FOUND);
        Counter c = new Counter(clusterSize, dedupeIds && lister.reportsFileIds());
        ArrayDeque<String> pending = new ArrayDeque<>();
        String start = root.toString();
        pending.push(start);
        boolean first = true;
        while (!pending.isEmpty()) {
            if (cancelled != null && cancelled.getAsBoolean()) return c.result(Outcome.CANCELLED);
            String dir = pending.pop();
            c.current = dir;
            DirectoryLister.Listing listing = lister.list(dir, c.with(pending));
            if (first) {
                first = false;
                if (listing == DirectoryLister.Listing.ACCESS_DENIED) return empty(Outcome.ACCESS_DENIED);
                if (listing == DirectoryLister.Listing.GONE) return empty(Outcome.NOT_FOUND);
                if (listing == DirectoryLister.Listing.FAILED) return empty(Outcome.FAILED);
            } else {
                switch (listing) {
                    case ACCESS_DENIED, FAILED -> c.denied++;
                    case GONE -> c.vanished++;
                    default -> {}
                }
            }
            c.directories++;
        }
        boolean partial = c.denied > 0;
        return c.result(partial ? Outcome.PARTIAL : Outcome.COMPLETE);
    }

    private Result empty(Outcome outcome) {
        return new Result(0, -1, false, 0, 0, 0, 0, 0, 0, outcome);
    }

    private final class Counter implements DirectoryLister.Entries {
        final long cluster;
        final LongSet ids;
        long logical, allocated, files, directories, links, denied, vanished, duplicates;
        String current;
        ArrayDeque<String> pending;

        Counter(long cluster, boolean dedupe) {
            this.cluster = cluster;
            this.ids = dedupe ? new LongSet() : null;
        }

        Counter with(ArrayDeque<String> pending) {
            this.pending = pending;
            return this;
        }

        @Override public void entry(String name, boolean directory, boolean nameSurrogate, long size, long alloc, long fileId) {
            if (nameSurrogate) {
                links++;
                return;
            }
            if (directory) {
                pending.push(lister.child(current, name));
                return;
            }
            if (ids != null && fileId != 0 && !ids.add(fileId)) {
                duplicates++;
                return;
            }
            files++;
            logical += Math.max(0, size);
            if (alloc >= 0) allocated += alloc;
            else if (cluster > 0) allocated += (Math.max(0, size) + cluster - 1) / cluster * cluster;
        }

        @Override public void vanished() {
            vanished++;
        }

        Result result(Outcome outcome) {
            boolean exact = lister.reportsAllocation();
            long alloc = exact || cluster > 0 ? allocated : -1;
            return new Result(logical, alloc, exact, files, directories, links, denied, vanished, duplicates, outcome);
        }
    }

    /** Small open-addressing set of longs (no boxing); 0 is stored with a separate flag. */
    static final class LongSet {
        private long[] table = new long[1024];
        private int size;
        private boolean zero;

        boolean add(long v) {
            if (v == 0) {
                boolean was = zero;
                zero = true;
                return !was;
            }
            if ((size + 1) * 2 > table.length) grow();
            return insert(table, v);
        }

        private boolean insert(long[] t, long v) {
            int mask = t.length - 1;
            int i = (int) (mix(v) & mask);
            while (t[i] != 0) {
                if (t[i] == v) return false;
                i = (i + 1) & mask;
            }
            t[i] = v;
            if (t == table) size++;
            return true;
        }

        private void grow() {
            long[] old = table;
            long[] bigger = new long[old.length * 2];
            for (long v : old) {
                if (v == 0) continue;
                int mask = bigger.length - 1;
                int i = (int) (mix(v) & mask);
                while (bigger[i] != 0) i = (i + 1) & mask;
                bigger[i] = v;
            }
            table = bigger;
        }

        int size() {
            return size + (zero ? 1 : 0);
        }

        private static long mix(long v) {
            v ^= v >>> 33;
            v *= 0xff51afd7ed558ccdL;
            v ^= v >>> 33;
            return v;
        }
    }
}
