package br.com.gameorbit.ui;

import br.com.gameorbit.NetworkPolicy;
import br.com.gameorbit.deals.SafeLinks;
import br.com.gameorbit.service.update.AppVersion;
import javafx.application.Platform;
import javafx.scene.image.Image;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Giveaway thumbnails from GamerPower for the Deals page.
 *
 * <p>Only URLs accepted by {@link SafeLinks#image(String)} are fetched (https, GamerPower hosts, no
 * redirects), bodies above 1 MB are discarded and the bytes must be a real image of at least 32×16 before
 * they are cached or decoded. Decoded images are small (row width) and kept in a 48-entry memory cache;
 * the files live in {@code <data>/cache/deals} (trimmed to 16 MB, oldest first). Work runs on the Deals
 * service's single thread, only for visible rows; nothing is fetched in offline mode.
 */
public final class DealImages {
    public interface Http {
        byte[] get(URI uri) throws IOException;
    }

    public interface Runner {
        void run(Runnable job);
    }

    static final int MAX_BYTES = 1024 * 1024;
    static final long MAX_CACHE_BYTES = 16L * 1024 * 1024;
    private static final int MEMORY_ENTRIES = 48;

    private final Path dir;
    private final Runner runner;
    private final Http http;
    private final Map<String, Image> memory = new LinkedHashMap<>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Image> e) {
            return size() > MEMORY_ENTRIES;
        }
    };
    private final Set<String> misses = Collections.synchronizedSet(new HashSet<>());

    public DealImages(Path data, Runner runner) {
        this(data.resolve("cache").resolve("deals"), runner, DealImages::download);
    }

    DealImages(Path dir, Runner runner, Http http) {
        this.dir = dir;
        this.runner = runner;
        this.http = http;
    }

    /**
     * Shows the image (on the FX thread) when available.
     *
     * @return cancels the delivery (call when the row is reused for another item)
     */
    public Runnable load(URI uri, int width, Consumer<Image> show) {
        if (uri == null || SafeLinks.image(uri.toString()).isEmpty()) return () -> {};
        String key = uri + "#" + width;
        Image hit = memory.get(key);
        if (hit != null) {
            show.accept(hit);
            return () -> {};
        }
        if (misses.contains(key)) return () -> {};
        AtomicBoolean cancelled = new AtomicBoolean();
        runner.run(() -> {
            if (cancelled.get()) return;
            Image img = resolve(uri, width);
            if (img == null) {
                misses.add(key);
                return;
            }
            deliver(() -> {
                memory.put(key, img);
                if (!cancelled.get()) show.accept(img);
            });
        });
        return () -> cancelled.set(true);
    }

    /** Drops decoded images (window hidden); files stay on disk. */
    public void clearMemory() {
        memory.clear();
    }

    Image resolve(URI uri, int width) {
        byte[] bytes = readCached(uri);
        if (bytes == null) {
            if (NetworkPolicy.offline()) return null;
            try {
                bytes = http.get(uri);
            } catch (IOException e) {
                return null;
            }
            if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES || !ArtworkHttp.hasMinimumDimensions(bytes, 32, 16)) return null;
            store(uri, bytes);
        }
        Image img = new Image(new ByteArrayInputStream(bytes), width, 0, true, true);
        return img.isError() ? null : img;
    }

    Path fileFor(URI uri) {
        return dir.resolve(sha256(uri.toString()) + ".img");
    }

    private byte[] readCached(URI uri) {
        Path f = fileFor(uri);
        try {
            if (!Files.isRegularFile(f) || Files.size(f) > MAX_BYTES) return null;
            byte[] bytes = Files.readAllBytes(f);
            Files.setLastModifiedTime(f, FileTime.fromMillis(System.currentTimeMillis())); // LRU by use
            return bytes;
        } catch (IOException e) {
            return null;
        }
    }

    private void store(URI uri, byte[] bytes) {
        try {
            Files.createDirectories(dir);
            Path tmp = Files.createTempFile(dir, "img", ".tmp");
            Files.write(tmp, bytes);
            Files.move(tmp, fileFor(uri), StandardCopyOption.REPLACE_EXISTING);
            trim();
        } catch (IOException ignored) {
            // the cache is optional
        }
    }

    void trim() throws IOException {
        List<Path> files;
        try (var s = Files.list(dir)) {
            files = new ArrayList<>(s.filter(p -> p.getFileName().toString().endsWith(".img")).toList());
        }
        long total = 0;
        Map<Path, Long> sizes = new HashMap<>();
        for (Path p : files) {
            long size = Files.size(p);
            sizes.put(p, size);
            total += size;
        }
        if (total <= MAX_CACHE_BYTES) return;
        files.sort(Comparator.comparing(p -> {
            try {
                return Files.getLastModifiedTime(p);
            } catch (IOException e) {
                return FileTime.fromMillis(0);
            }
        }));
        for (Path p : files) {
            if (total <= MAX_CACHE_BYTES) break;
            Files.deleteIfExists(p);
            total -= sizes.get(p);
        }
    }

    private static void deliver(Runnable r) {
        try {
            Platform.runLater(r);
        } catch (IllegalStateException e) {
            r.run(); // toolkit not started (unit tests)
        }
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** One GET without redirects; the host was checked by {@link SafeLinks}. */
    static byte[] download(URI uri) throws IOException {
        NetworkPolicy.requireOnline();
        HttpURLConnection conn = (HttpURLConnection) uri.toURL().openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout(ArtworkHttp.CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(ArtworkHttp.READ_TIMEOUT_MS);
        conn.setRequestProperty("User-Agent", "GameOrbit/" + AppVersion.CURRENT);
        try {
            if (conn.getResponseCode() != 200) return null;
            try (InputStream in = conn.getInputStream()) {
                byte[] body = in.readNBytes(MAX_BYTES + 1);
                return body.length > MAX_BYTES ? null : body;
            }
        } finally {
            conn.disconnect();
        }
    }
}
