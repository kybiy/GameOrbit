package br.com.gameorbit.appearance;

import br.com.gameorbit.FxToolkit;
import javafx.application.Platform;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static br.com.gameorbit.appearance.GifFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Once frames are converted to JavaFX images, nothing keeps the decoded pixel arrays: an animated wallpaper is held
 * once in memory, not twice (found by the Beta 6 measurements: the heap held both copies).
 */
@EnabledIfSystemProperty(named = "gameorbit.uiTest", matches = "true")
final class WallpaperMemoryTest {
    @TempDir Path dir;

    @BeforeAll static void fx() { FxToolkit.start(); }

    @Test void preparedImagesDoNotKeepTheDecodedPixels() throws Exception {
        Path gif = write(dir, "anim.gif", gif(List.of(
                Frame.fill(0, 0, 8, 8, RED, 10, "none"),
                Frame.fill(0, 0, 8, 8, GREEN, 10, "none"),
                Frame.fill(0, 0, 8, 8, WHITE, 10, "none")), 0));
        var decoded = WallpaperDecoder.decode(gif, WallpaperStore.probe(gif), new WallpaperDecoder.Target(1920, 1080),
                AppearanceSettings.Profile.QUALITY, 0, true, () -> false);
        WeakReference<int[]> pixels = new WeakReference<>(decoded.frames().getFirst().argb());
        WeakReference<Object> whole = new WeakReference<>(decoded);
        var prepared = WallpaperLayer.prepare(decoded);
        decoded = null;
        for (int i = 0; i < 50 && (pixels.get() != null || whole.get() != null); i++) {
            System.gc();
            Thread.sleep(20);
        }
        assertNull(whole.get(), "the decoded result is not referenced by the prepared images");
        assertNull(pixels.get(), "decoded pixel arrays are collectable");
        assertEquals(3, prepared.frames().size());
        assertTrue(prepared.source().animated());
        assertArrayEquals(new int[] {100, 100, 100}, prepared.source().delays(), "timing is kept (10 ms reads as 100 ms)");
        assertEquals(8, prepared.source().sourceWidth());
    }

    @Test void loopOptionReachesTheAnimationAlreadyOnScreen() throws Exception {
        // No loop block: the file plays once unless the user asks for a continuous loop.
        Path gif = write(dir, "once.gif", gif(List.of(
                Frame.fill(0, 0, 8, 8, RED, 3, "none"),
                Frame.fill(0, 0, 8, 8, GREEN, 3, "none")), null));
        var settings = AppearanceSettings.DEFAULT.withAnimation(AppearanceSettings.Profile.QUALITY, false, true);
        var prepared = WallpaperLayer.prepare(WallpaperDecoder.decode(gif, WallpaperStore.probe(gif), new WallpaperDecoder.Target(1920, 1080),
                AppearanceSettings.Profile.QUALITY, 0, false, () -> false));
        FutureTask<WallpaperLayer> shown = new FutureTask<>(() -> {
            var layer = new WallpaperLayer();
            layer.show(prepared, settings, Set.of());
            return layer;
        });
        Platform.runLater(shown);
        var layer = shown.get(10, TimeUnit.SECONDS);
        var player = layer.player();
        for (int i = 0; i < 100 && !player.finished(); i++) Thread.sleep(20);
        assertTrue(player.finished(), "played once");
        FutureTask<Void> loop = new FutureTask<>(() -> { layer.apply(settings.withAnimation(AppearanceSettings.Profile.QUALITY, true, true)); return null; });
        Platform.runLater(loop);
        loop.get(10, TimeUnit.SECONDS);
        long before = player.changes();
        for (int i = 0; i < 50 && player.changes() <= before + 2; i++) Thread.sleep(20);
        assertTrue(player.changes() > before + 2, "turning the loop on restarts the animation");
        Platform.runLater(() -> layer.apply(settings));
        for (int i = 0; i < 100 && !player.finished(); i++) Thread.sleep(20);
        assertTrue(player.finished(), "turning it off ends the animation at the end of the current pass");
        Platform.runLater(layer::clear);
    }

    @Test void streamingDecodeKeepsNoPixelsAndShowsTheSameImages() throws Exception {
        Path gif = write(dir, "stream.gif", gif(List.of(
                Frame.fill(0, 0, 8, 8, RED, 10, "none"),
                Frame.fill(0, 0, 8, 8, GREEN, 10, "none")), 0));
        var probe = WallpaperStore.probe(gif);
        var target = new WallpaperDecoder.Target(1920, 1080);
        var kept = WallpaperDecoder.decode(gif, probe, target, AppearanceSettings.Profile.QUALITY, 0, true, () -> false);
        var collector = new WallpaperLayer.Collector();
        var streamed = WallpaperDecoder.decode(gif, probe, target, AppearanceSettings.Profile.QUALITY, 0, true, () -> false, collector);
        assertTrue(streamed.frames().stream().allMatch(f -> f.argb() == null), "the decoder kept no pixel array");
        assertTrue(streamed.backdrop().stream().allMatch(f -> f.argb() == null));
        var prepared = collector.prepared(streamed);
        assertEquals(kept.frames().size(), prepared.frames().size());
        assertEquals(kept.backdrop().size(), prepared.backdrop().size());
        assertArrayEquals(WallpaperLayer.prepare(kept).source().delays(), prepared.source().delays());
        for (int i = 0; i < kept.frames().size(); i++) {
            var reader = prepared.frames().get(i).getPixelReader();
            assertEquals(kept.frames().get(i).argb()[0], reader.getArgb(0, 0), "frame " + i + " shows the decoded color");
        }
    }

    @Test void singleTextureAnimatedLayerUpdatesPixelsInPlaceAndFreesOnTrimAndClear() throws Exception {
        Path gif = write(dir, "single-tex.gif", gif(List.of(
                Frame.fill(0, 0, 16, 16, RED, 5, "none"),
                Frame.fill(0, 0, 16, 16, GREEN, 5, "none"),
                Frame.fill(0, 0, 16, 16, WHITE, 5, "none")), 0));
        WallpaperLayer layer = fx(WallpaperLayer::new);
        List<WeakReference<ByteBuffer>> refs = loadAndShow(layer, gif);
        Image initialImage = fx(() -> ((ImageView) layer.getChildrenUnmodifiable().getFirst()).getImage());
        assertNotNull(initialImage);

        Set<Integer> seenColors = new HashSet<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline && seenColors.size() < 2) {
            fx(() -> {
                Image cur = ((ImageView) layer.getChildrenUnmodifiable().getFirst()).getImage();
                assertSame(initialImage, cur, "animated wallpaper must reuse a single WritableImage");
                if (layer.shownFrame() >= 0) {
                    seenColors.add(cur.getPixelReader().getArgb(0, 0));
                }
                return null;
            });
            if (seenColors.size() < 2) Thread.sleep(25);
        }
        assertTrue(seenColors.size() >= 2, "expected single PixelBuffer image to update in place across frames, saw: " + seenColors);

        // Trim releases N-1 frame buffers and stops player while keeping the shown frame visible.
        assertTrue(fx(layer::trimToShownFrame));
        assertNull(fx(layer::player));
        assertTrue(fx(layer::showing));
        awaitReclaimed(refs, refs.size() - 1);
        long aliveAfterTrim = refs.stream().filter(r -> r.get() != null).count();
        assertEquals(1, aliveAfterTrim, "only the currently shown frame buffer stays allocated after trim");

        // Clear releases the last buffer as well.
        fx(() -> { layer.clear(); return null; });
        assertFalse(fx(layer::showing));
        awaitReclaimed(refs, refs.size());
        long aliveAfterClear = refs.stream().filter(r -> r.get() != null).count();
        assertEquals(0, aliveAfterClear, "all off-heap frame buffers are reclaimable after clear");
    }

    private List<WeakReference<ByteBuffer>> loadAndShow(WallpaperLayer layer, Path gif) throws Exception {
        var probe = WallpaperStore.probe(gif);
        var collector = new WallpaperLayer.Collector();
        var decoded = WallpaperDecoder.decode(gif, probe, new WallpaperDecoder.Target(128, 128),
                AppearanceSettings.Profile.QUALITY, 0, true, () -> false, collector);
        WallpaperLayer.Prepared prepared = collector.prepared(decoded);
        List<WeakReference<ByteBuffer>> refs = prepared.mainBuffers().stream()
                .map(b -> new WeakReference<>(b.direct())).toList();
        fx(() -> {
            layer.show(prepared, AppearanceSettings.DEFAULT.withWallpaper("single-tex.gif"), Set.of());
            return null;
        });
        return refs;
    }

    private static void awaitReclaimed(List<WeakReference<ByteBuffer>> refs, int expectedCollected) throws InterruptedException {
        for (int i = 0; i < 60; i++) {
            System.gc();
            long collected = refs.stream().filter(r -> r.get() == null).count();
            if (collected >= expectedCollected) return;
            Thread.sleep(25);
        }
    }

    private static <T> T fx(Callable<T> job) throws Exception {
        FutureTask<T> task = new FutureTask<>(job);
        Platform.runLater(task);
        return task.get(15, TimeUnit.SECONDS);
    }
}
