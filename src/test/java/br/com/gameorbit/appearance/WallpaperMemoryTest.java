package br.com.gameorbit.appearance;

import br.com.gameorbit.FxToolkit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.lang.ref.WeakReference;
import java.nio.file.Path;
import java.util.List;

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
}
