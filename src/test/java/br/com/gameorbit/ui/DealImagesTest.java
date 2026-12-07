package br.com.gameorbit.ui;

import br.com.gameorbit.FxToolkit;
import br.com.gameorbit.NetworkPolicy;
import javafx.scene.image.Image;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Giveaway thumbnails: allow-list, size/format checks, disk + memory cache, offline mode. Needs the FX toolkit. */
@EnabledIfSystemProperty(named = "gameorbit.uiTest", matches = "true")
final class DealImagesTest {
    static final URI GOOD = URI.create("https://www.gamerpower.com/offers/1/a.jpg");

    @TempDir Path dir;

    @BeforeAll
    static void fx() {
        FxToolkit.start();
    }

    @AfterEach
    void online() {
        NetworkPolicy.offline(false);
    }

    static byte[] png(int w, int h) throws IOException {
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    private static Image await(DealImages images, URI uri) throws Exception {
        CompletableFuture<Image> got = new CompletableFuture<>();
        images.load(uri, 120, got::complete);
        // The runner is synchronous: a hit is already queued on the FX thread, so flushing the queue is enough.
        CompletableFuture<Void> flushed = new CompletableFuture<>();
        javafx.application.Platform.runLater(() -> flushed.complete(null));
        flushed.get(5, TimeUnit.SECONDS);
        return got.getNow(null);
    }

    @Test
    void downloadsOnceCachesOnDiskAndInMemory() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        byte[] body = png(200, 100);
        DealImages images = new DealImages(dir, Runnable::run, u -> { calls.incrementAndGet(); return body; });
        Image first = await(images, GOOD);
        assertNotNull(first);
        assertEquals(120, first.getWidth(), 0.5, "decoded at the requested width");
        assertTrue(Files.isRegularFile(images.fileFor(GOOD)));
        assertSame(first, await(images, GOOD), "memory hit");
        images.clearMemory();
        assertNotNull(await(images, GOOD));
        assertEquals(1, calls.get(), "second decode came from the disk cache");

        NetworkPolicy.offline(true);
        DealImages fresh = new DealImages(dir, Runnable::run, u -> { calls.incrementAndGet(); return body; });
        assertNotNull(await(fresh, GOOD), "cached files still show offline");
        assertEquals(1, calls.get());
    }

    @Test
    void refusesForeignHostsTinyHugeBrokenAndOfflineDownloads() throws Exception {
        List<URI> asked = new ArrayList<>();
        byte[][] next = {png(16, 16)};
        DealImages images = new DealImages(dir, Runnable::run, u -> { asked.add(u); return next[0]; });
        assertNull(await(images, URI.create("https://evil.example.com/a.jpg")));
        assertNull(await(images, URI.create("http://www.gamerpower.com/a.jpg")));
        assertTrue(asked.isEmpty(), "never requested");

        assertNull(await(images, URI.create("https://www.gamerpower.com/tiny.png")), "below 32x16");
        next[0] = new byte[DealImages.MAX_BYTES + 1];
        assertNull(await(images, URI.create("https://www.gamerpower.com/huge.png")));
        next[0] = "not an image".getBytes();
        assertNull(await(images, URI.create("https://www.gamerpower.com/text.png")));
        DealImages failing = new DealImages(dir, Runnable::run, u -> { throw new IOException("boom"); });
        assertNull(await(failing, URI.create("https://www.gamerpower.com/err.png")));
        int before = asked.size();
        assertNull(await(images, URI.create("https://www.gamerpower.com/tiny.png")), "a miss is remembered");
        assertEquals(before, asked.size());

        NetworkPolicy.offline(true);
        next[0] = png(200, 100);
        assertNull(await(images, URI.create("https://www.gamerpower.com/offline.png")));
        assertEquals(before, asked.size(), "offline: no request");
        try (var files = Files.list(dir)) {
            assertEquals(0, files.count(), "nothing invalid was cached");
        }
    }

    @Test
    void cancelledRowsDoNotReceiveTheImage() throws Exception {
        List<Runnable> queued = new ArrayList<>();
        byte[] body = png(200, 100);
        DealImages images = new DealImages(dir, queued::add, u -> body);
        AtomicInteger shown = new AtomicInteger();
        Runnable cancel = images.load(GOOD, 120, i -> shown.incrementAndGet());
        cancel.run();
        queued.removeFirst().run();
        Thread.sleep(200);
        assertEquals(0, shown.get());
    }

    @Test
    void diskCacheIsTrimmedOldestFirst() throws Exception {
        DealImages images = new DealImages(dir, Runnable::run, u -> null);
        Files.createDirectories(dir);
        byte[] chunk = new byte[6 * 1024 * 1024];
        for (int i = 0; i < 4; i++) {
            Path f = dir.resolve("f" + i + ".img");
            Files.write(f, chunk);
            Files.setLastModifiedTime(f, FileTime.fromMillis(1_000_000L * (i + 1)));
        }
        images.trim();
        assertFalse(Files.exists(dir.resolve("f0.img")));
        assertFalse(Files.exists(dir.resolve("f1.img")));
        assertTrue(Files.exists(dir.resolve("f2.img")));
        assertTrue(Files.exists(dir.resolve("f3.img")), "newest kept, total back under 16 MB");
    }
}
