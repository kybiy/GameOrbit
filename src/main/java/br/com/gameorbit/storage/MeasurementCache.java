package br.com.gameorbit.storage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Disposable cache of folder measurements, kept apart from {@code library.db}: a text file in
 * {@code <data>\storage-cache\measurements-v1.tsv}. Losing or corrupting it only means folders are
 * measured again, so there is no migration: a file with another header is ignored and rewritten.
 *
 * <p>Writes go to a temporary file in the same folder and replace the old one with an atomic move
 * (plain replace when the file system refuses atomic moves). Only sized results of a disk walk are
 * kept (manifest sizes are re-read, they are cheap). Entries expire after {@link #maxAge}.
 */
public final class MeasurementCache {
    static final String HEADER = "GameOrbitStorageCache\t1";
    static final int MAX_ENTRIES = 5000;

    private final Path file;
    private final Duration maxAge;
    private final Map<String, StorageMeasurement> entries = new LinkedHashMap<>();
    private boolean loaded, dirty;

    public MeasurementCache(Path file, Duration maxAge) {
        this.file = file;
        this.maxAge = maxAge;
    }

    public static MeasurementCache inDataDir(Path data) {
        return new MeasurementCache(data.resolve("storage-cache").resolve("measurements-v1.tsv"), Duration.ofDays(7));
    }

    public Path file() {
        return file;
    }

    /** A cached walk for this game and folder that is still fresh and matches the manifest stamp. */
    public synchronized Optional<StorageMeasurement> get(String gameId, String installDir, String stamp, Instant now) {
        load();
        StorageMeasurement m = entries.get(gameId);
        if (m == null || !m.installDir().equalsIgnoreCase(installDir)) return Optional.empty();
        if (!m.stamp().equals(stamp == null ? "" : stamp)) return Optional.empty();
        if (m.measuredAt() == null || m.measuredAt().plus(maxAge).isBefore(now) || m.measuredAt().isAfter(now.plusSeconds(300))) {
            return Optional.empty();
        }
        return Optional.of(m);
    }

    public synchronized void put(StorageMeasurement m) {
        load();
        if (m.source() != StorageMeasurement.Source.DISK_WALK || !m.hasSize()) return;
        entries.remove(m.gameId());
        entries.put(m.gameId(), m);
        while (entries.size() > MAX_ENTRIES) entries.remove(entries.keySet().iterator().next());
        dirty = true;
    }

    public synchronized void remove(String gameId) {
        load();
        if (entries.remove(gameId) != null) dirty = true;
    }

    public synchronized int size() {
        load();
        return entries.size();
    }

    /** Writes pending changes; failures are reported to the caller and leave the old file intact. */
    public synchronized void flush() throws IOException {
        if (!dirty) return;
        Files.createDirectories(file.getParent());
        StringBuilder out = new StringBuilder(HEADER).append('\n');
        for (StorageMeasurement m : entries.values()) {
            out.append(String.join("\t",
                    esc(m.gameId()), esc(m.installDir()), esc(m.volumeId()),
                    Long.toString(m.logicalBytes()), Long.toString(m.allocatedBytes()), m.allocatedExact() ? "1" : "0",
                    Long.toString(m.files()), m.source().name(), Long.toString(m.measuredAt().toEpochMilli()),
                    m.accuracy().name(), m.status().name(), esc(m.stamp()))).append('\n');
        }
        Path tmp = Files.createTempFile(file.getParent(), "measurements-", ".tmp");
        try {
            Files.writeString(tmp, out, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            dirty = false;
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private void load() {
        if (loaded) return;
        loaded = true;
        List<String> lines;
        try {
            if (!Files.isRegularFile(file)) return;
            if (Files.size(file) > 16L * 1024 * 1024) return; // not ours or damaged: start over
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            return;
        }
        if (lines.isEmpty() || !lines.getFirst().equals(HEADER)) {
            dirty = true; // unknown version: replaced at the next flush
            return;
        }
        for (String line : lines.subList(1, lines.size())) {
            String[] f = line.split("\t", -1);
            if (f.length != 12) continue;
            try {
                StorageMeasurement m = new StorageMeasurement(unesc(f[0]), unesc(f[1]), unesc(f[2]), Long.parseLong(f[3]),
                        Long.parseLong(f[4]), f[5].equals("1"), Long.parseLong(f[6]), StorageMeasurement.Source.valueOf(f[7]),
                        Instant.ofEpochMilli(Long.parseLong(f[8])), StorageMeasurement.Accuracy.valueOf(f[9]),
                        StorageMeasurement.Status.valueOf(f[10]), unesc(f[11]));
                if (m.source() == StorageMeasurement.Source.DISK_WALK && m.hasSize()) entries.put(m.gameId(), m);
            } catch (RuntimeException ignored) {
                // damaged line: that folder is simply measured again
            }
        }
    }

    static String esc(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            switch (c) {
                case '\\' -> b.append("\\\\");
                case '\t' -> b.append("\\t");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                default -> b.append(c);
            }
        }
        return b.toString();
    }

    static String unesc(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                b.append(switch (n) {
                    case 't' -> '\t';
                    case 'n' -> '\n';
                    case 'r' -> '\r';
                    default -> n;
                });
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }
}
