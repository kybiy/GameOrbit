package br.com.gameorbit.deals;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.*;
import java.time.Instant;
import java.util.Optional;
import java.util.Properties;

/**
 * The last feed that parsed successfully, kept in {@code <data>/deals/} so the page works offline and
 * after a failed refresh. Two files: the raw feed and a small properties file (source id, time of the last
 * successful refresh, ETag), both written atomically. Disposable: deleting the folder only loses the cache.
 * Not part of the SQLite database, so no schema migration is needed.
 */
public final class FeedCache {
    public record Entry(byte[] body, String sourceId, Instant lastSuccess, String etag) {}

    private final Path dir;

    public FeedCache(Path dir) {
        this.dir = dir;
    }

    public static FeedCache inDataDir(Path data) {
        return new FeedCache(data.resolve("deals"));
    }

    Path dir() {
        return dir;
    }

    /** The cached feed, only when it was fetched from the same source. */
    public Optional<Entry> read(String sourceId) {
        Path feed = dir.resolve("feed-v1.json");
        Path meta = dir.resolve("feed-v1.properties");
        try {
            if (!Files.isRegularFile(feed) || !Files.isRegularFile(meta)) return Optional.empty();
            if (Files.size(feed) > FeedParser.MAX_BYTES) return Optional.empty();
            Properties p = new Properties();
            try (InputStream in = Files.newInputStream(meta)) {
                p.load(in);
            }
            if (!sourceId.equals(p.getProperty("source"))) return Optional.empty();
            Instant when = Instant.ofEpochMilli(Long.parseLong(p.getProperty("lastSuccess", "0")));
            return Optional.of(new Entry(Files.readAllBytes(feed), sourceId, when, p.getProperty("etag")));
        } catch (IOException | NumberFormatException e) {
            return Optional.empty();
        }
    }

    /** Stores a feed that has already been validated. Failures only cost the cache, never the page. */
    public void write(byte[] body, String sourceId, Instant lastSuccess, String etag) throws IOException {
        Files.createDirectories(dir);
        atomic(dir.resolve("feed-v1.json"), out -> out.write(body));
        Properties p = new Properties();
        p.setProperty("source", sourceId);
        p.setProperty("lastSuccess", Long.toString(lastSuccess.toEpochMilli()));
        if (etag != null) p.setProperty("etag", etag);
        atomic(dir.resolve("feed-v1.properties"), out -> p.store(out, "GameOrbit Deals feed cache"));
    }

    /** Records a successful "not modified" check without rewriting the feed. */
    public void touch(String sourceId, Instant lastSuccess, String etag) throws IOException {
        var current = read(sourceId);
        if (current.isPresent()) write(current.get().body(), sourceId, lastSuccess, etag);
    }

    private interface Body {
        void write(OutputStream out) throws IOException;
    }

    private void atomic(Path target, Body body) throws IOException {
        Path tmp = Files.createTempFile(dir, target.getFileName().toString(), ".tmp");
        try {
            try (OutputStream out = Files.newOutputStream(tmp)) {
                body.write(out);
            }
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
