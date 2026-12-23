package br.com.gameorbit.appearance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

import static br.com.gameorbit.appearance.GifFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

/** Wallpaper import, GIF decoding (composition, disposal, timing, loops), limits and the player's lifecycle. */
final class WallpaperEngineTest {
    @TempDir Path dir;
    static final WallpaperDecoder.Target BIG = new WallpaperDecoder.Target(1920, 1080);

    private WallpaperDecoder.Decoded decode(Path file, AppearanceSettings.Profile profile) throws Exception {
        return WallpaperDecoder.decode(file, WallpaperStore.probe(file), BIG, profile, 0, false, () -> false);
    }

    private static int px(WallpaperDecoder.RasterFrame f, int x, int y) { return f.argb()[y * f.width() + x]; }

    @Test void transparencyOffsetsAndDisposalAreComposedLikeABrowser() throws Exception {
        int[][] blue = {{T, BLUE}, {BLUE, BLUE}}; // top-left pixel transparent
        Path gif = write(dir, "compose.gif", gif(List.of(
                Frame.fill(0, 0, 8, 8, RED, 10, "none"),
                new Frame(2, 2, blue, 10, "restoreToBackgroundColor"),
                Frame.fill(0, 0, 1, 1, GREEN, 10, "restoreToPrevious"),
                Frame.fill(7, 7, 1, 1, WHITE, 10, "none")), 0));
        var d = decode(gif, AppearanceSettings.Profile.QUALITY);
        assertEquals(4, d.frames().size());
        assertEquals(8, d.frames().getFirst().width(), "never scaled above the original");
        var f1 = d.frames().get(1);
        assertEquals(ARGB[RED], px(f1, 2, 2), "transparent pixel keeps what is underneath");
        assertEquals(ARGB[BLUE], px(f1, 3, 2));
        assertEquals(ARGB[BLUE], px(f1, 3, 3));
        var f2 = d.frames().get(2);
        assertEquals(0, px(f2, 3, 3) >>> 24, "frame 1 was disposed to transparent background");
        assertEquals(ARGB[RED], px(f2, 5, 5));
        assertEquals(ARGB[GREEN], px(f2, 0, 0));
        var f3 = d.frames().get(3);
        assertEquals(ARGB[RED], px(f3, 0, 0), "frame 2 restored the canvas from before it");
        assertEquals(ARGB[WHITE], px(f3, 7, 7));
        assertEquals(0, px(f3, 3, 3) >>> 24);
        assertEquals(0, d.loops(), "NETSCAPE 0 = forever");
    }

    @Test void delaysLoopsAndBrowserMinimumDelay() throws Exception {
        Path once = write(dir, "once.gif", gif(List.of(Frame.fill(0, 0, 4, 4, RED, 0, "none"), Frame.fill(0, 0, 4, 4, BLUE, 25, "none")), null));
        var d = decode(once, AppearanceSettings.Profile.QUALITY);
        assertEquals(-1, d.loops(), "no loop block: plays once");
        assertEquals(List.of(100, 250), d.frames().stream().map(WallpaperDecoder.RasterFrame::delayMs).toList(), "0 cs shown for 100 ms");
        Path three = write(dir, "three.gif", gif(List.of(Frame.fill(0, 0, 4, 4, RED, 5, "none"), Frame.fill(0, 0, 4, 4, BLUE, 5, "none")), 3));
        assertEquals(3, decode(three, AppearanceSettings.Profile.QUALITY).loops());
    }

    @Test void frameRateCapKeepsTheAnimationSpeed() throws Exception {
        List<Frame> frames = new ArrayList<>();
        for (int i = 0; i < 60; i++) frames.add(Frame.fill(0, 0, 4, 4, i % 2 == 0 ? RED : BLUE, 2, "none")); // 50 fps
        Path fast = write(dir, "fast.gif", gif(frames, 0));
        var quality = decode(fast, AppearanceSettings.Profile.QUALITY);
        var balanced = decode(fast, AppearanceSettings.Profile.BALANCED);
        var economy = decode(fast, AppearanceSettings.Profile.ECONOMY);
        assertEquals(60, quality.frames().size());
        assertEquals(1200, quality.totalMs());
        assertEquals(1200, balanced.totalMs(), "same speed at 30 fps");
        assertEquals(1200, economy.totalMs(), "same speed at 15 fps");
        assertTrue(balanced.frames().size() <= 30 && balanced.frames().size() >= 20, "about 30 fps: " + balanced.frames().size());
        assertEquals(15, economy.frames().size());
        assertTrue(economy.frames().stream().allMatch(f -> f.delayMs() >= 66));

        List<Frame> slow = new ArrayList<>();
        for (int i = 0; i < 5; i++) slow.add(Frame.fill(0, 0, 4, 4, RED, 50, "none")); // 2 fps
        var s = decode(write(dir, "slow.gif", gif(slow, 0)), AppearanceSettings.Profile.ECONOMY);
        assertEquals(5, s.frames().size(), "a slow GIF is never given fewer or extra frames");
        assertEquals(2500, s.totalMs());
    }

    @Test void frameTimingMath() {
        int[] delays = {20, 20, 20, 20, 100, 20};
        boolean[] keep = FrameTiming.keep(delays, 66);
        // Starts 0, 20, 40, 60, 80, 180 ms: kept at 0, 80 and 180 (each at least 66 ms after the previous kept one).
        assertArrayEquals(new boolean[] {true, false, false, false, true, true}, keep);
        assertArrayEquals(new int[] {80, 100, 20}, FrameTiming.mergedDelays(delays, keep));
        assertEquals(Arrays.stream(delays).sum(), Arrays.stream(FrameTiming.mergedDelays(delays, keep)).sum());
    }

    @Test void largeAnimationsStayWithinTheProfileBudget() throws Exception {
        List<Frame> frames = new ArrayList<>();
        for (int i = 0; i < 120; i++) frames.add(Frame.fill(0, 0, 1280, 720, i % 2 == 0 ? RED : BLUE, 4, "none"));
        Path big = write(dir, "big.gif", gif(frames, 0));
        for (var profile : AppearanceSettings.Profile.values()) {
            var d = decode(big, profile);
            assertTrue(d.bytes() <= profile.frameBudgetBytes, profile + " uses " + d.bytes());
            assertEquals(4800, d.totalMs(), profile + " keeps the speed");
            assertTrue(Math.min(d.frames().getFirst().width(), d.frames().getFirst().height()) >= 240 || d.frames().size() < 120);
        }
    }

    @Test void blurAndFrostAreBakedAtLowResolution() throws Exception {
        Path png = png(dir, "wall.png", 1920, 1080, 0xff336699);
        var probe = WallpaperStore.probe(png);
        var d = WallpaperDecoder.decode(png, probe, BIG, AppearanceSettings.Profile.BALANCED, 20, true, () -> false);
        assertEquals(1, d.frames().size());
        assertEquals(480, d.frames().getFirst().width(), "blurred background is a quarter-resolution copy");
        assertEquals(1, d.backdrop().size());
        assertEquals(240, d.backdrop().getFirst().width(), "sidebar frost is an eighth");
        assertEquals(0xff336699, d.frames().getFirst().argb()[100], "a uniform image stays uniform after blurring");
    }

    @Test void stillImagesAreDecodedAtWindowSizeAndSubsampled() throws Exception {
        Path huge = png(dir, "huge.png", 6000, 3000, 0xff112233);
        var d = decode(huge, AppearanceSettings.Profile.QUALITY);
        var f = d.frames().getFirst();
        assertEquals(2160, f.width(), "covers 1920x1080 without keeping 6000 px");
        assertEquals(1080, f.height());
        assertEquals(6000, d.sourceWidth());
        Path bmp = dir.resolve("small.bmp");
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(100, 50, java.awt.image.BufferedImage.TYPE_3BYTE_BGR), "bmp", bmp.toFile());
        assertEquals(WallpaperStore.Format.BMP, WallpaperStore.probe(bmp).format());
        assertEquals(100, decode(bmp, AppearanceSettings.Profile.BALANCED).frames().getFirst().width());
    }

    @Test void refusedFilesExplainWhy() throws Exception {
        assertEquals("appearance.error.missing", assertThrows(WallpaperStore.WallpaperException.class,
                () -> WallpaperStore.probe(dir.resolve("nope.png"))).key);
        assertEquals("appearance.error.unsupported", assertThrows(WallpaperStore.WallpaperException.class,
                () -> WallpaperStore.probe(write(dir, "text.png", "not an image".getBytes()))).key);
        assertEquals("appearance.error.corrupt", assertThrows(WallpaperStore.WallpaperException.class,
                () -> WallpaperStore.probe(write(dir, "empty.gif", new byte[0]))).key);
        assertEquals("appearance.error.dimensions", assertThrows(WallpaperStore.WallpaperException.class,
                () -> WallpaperStore.probe(write(dir, "screen.gif", gifHeaderClaiming(5000, 5000)))).key);
        assertEquals("appearance.error.dimensions", assertThrows(WallpaperStore.WallpaperException.class,
                () -> WallpaperStore.probe(write(dir, "giant.png", pngHeaderClaiming(20_000, 20_000)))).key);
        // A truncated PNG passes the header check and fails cleanly when decoded.
        Path truncated = write(dir, "trunc.png", pngHeaderClaiming(800, 600));
        var probe = WallpaperStore.probe(truncated);
        assertEquals("appearance.error.corrupt", assertThrows(WallpaperStore.WallpaperException.class,
                () -> WallpaperDecoder.decode(truncated, probe, BIG, AppearanceSettings.Profile.BALANCED, 0, false, () -> false)).key);
    }

    @Test void malformedGifTailEndsTheAnimationAtTheLastGoodFrame() throws Exception {
        List<Frame> frames = new ArrayList<>();
        for (int i = 0; i < 6; i++) frames.add(Frame.fill(0, 0, 64, 64, i % 2 == 0 ? RED : BLUE, 10, "none"));
        byte[] full = gif(frames, 0);
        byte[] cut = Arrays.copyOf(full, full.length * 2 / 3);
        Path broken = write(dir, "broken.gif", cut);
        var probe = WallpaperStore.probe(broken);
        var d = WallpaperDecoder.decode(broken, probe, BIG, AppearanceSettings.Profile.QUALITY, 0, false, () -> false);
        assertTrue(d.frames().size() >= 1 && d.frames().size() < 6, "frames: " + d.frames().size());
    }

    @Test void importCopiesWithoutTouchingTheOriginalAndPrunes() throws Exception {
        Path original = png(dir, "mine.png", 40, 30, 0xff00ff00);
        byte[] before = Files.readAllBytes(original);
        Path data = Files.createDirectories(dir.resolve("data"));
        var store = new WallpaperStore(data);
        var imported = store.importFile(original);
        assertTrue(WallpaperStore.isManagedName(imported.name()));
        assertTrue(imported.name().endsWith(".png"));
        Path managed = store.resolve(imported.name());
        assertArrayEquals(before, Files.readAllBytes(managed));
        assertArrayEquals(before, Files.readAllBytes(original), "original untouched");
        assertEquals(imported.name(), store.importFile(original).name(), "same content stored once");
        Files.delete(original);
        assertTrue(Files.isRegularFile(managed), "the managed copy survives the original's deletion");
        Path other = png(dir, "other.png", 10, 10, 0xff0000ff);
        var second = store.importFile(other);
        Path foreign = Files.writeString(store.directory().resolve("notes.txt"), "user file");
        assertEquals(1, store.prune(Set.of(second.name())));
        assertFalse(Files.exists(managed));
        assertTrue(Files.exists(store.resolve(second.name())));
        assertTrue(Files.exists(foreign), "files the store did not write are never removed");
        assertNull(store.resolve("../library.db"));
        assertNull(store.resolve("wp-123.exe"));
    }

    @Test void settingsFallBackToDefaultsAndRoundTrip() {
        var junk = AppearanceSettings.load((k, d) -> switch (k) {
            case "accent" -> "red";
            case "appearance.wallpaper" -> "..\\..\\Windows\\win.ini";
            case "appearance.sidebarOpacity" -> "5";
            case "appearance.blur" -> "999";
            case "appearance.profile" -> "TURBO";
            case "appearance.position" -> "tile";
            case "appearance.loop" -> "maybe";
            default -> d;
        });
        assertEquals(AppearanceSettings.DEFAULT_ACCENT, junk.accent());
        assertEquals("", junk.wallpaper(), "only managed names are accepted");
        assertEquals(AppearanceSettings.MIN_SIDEBAR_OPACITY, junk.sidebarOpacity());
        assertEquals(AppearanceSettings.MAX_BLUR, junk.blur());
        assertEquals(AppearanceSettings.Profile.BALANCED, junk.profile());
        assertEquals(AppearanceSettings.Position.TILE, junk.position());
        assertTrue(junk.loop());
        assertTrue(AppearanceSettings.load((k, d) -> d).isDefault(), "nothing stored = the Beta 5 look");
        var custom = AppearanceSettings.DEFAULT.withAccent("#FF9E64").withWallpaper("wp-0123456789abcdef.gif").withSidebar(60, true).withCardOpacity(70)
                .withAnimation(AppearanceSettings.Profile.ECONOMY, false, false).withPosition(AppearanceSettings.Position.FIT, 10, 90);
        Map<String, String> stored = custom.toSettings();
        assertEquals(custom, AppearanceSettings.load((k, d) -> stored.getOrDefault(k, d)));
    }

    /** Manual clock and scheduler: tasks run only when the test advances time. */
    static final class ManualScheduler implements WallpaperPlayer.Scheduler {
        long now;
        final List<Object[]> tasks = new ArrayList<>();
        @Override public Future<?> schedule(Runnable task, long delayMs) {
            CompletableFuture<Void> f = new CompletableFuture<>();
            tasks.add(new Object[] {now + delayMs, task, f});
            return f;
        }
        void advance(long ms) {
            long target = now + ms;
            while (true) {
                Object[] next = tasks.stream().filter(t -> !((CompletableFuture<?>) t[2]).isCancelled()).min(Comparator.comparingLong(t -> (long) t[0])).orElse(null);
                if (next == null || (long) next[0] > target) break;
                tasks.remove(next);
                now = (long) next[0];
                ((Runnable) next[1]).run();
            }
            now = target;
        }
        long live() { return tasks.stream().filter(t -> !((CompletableFuture<?>) t[2]).isCancelled()).count(); }
    }

    @Test void playerFollowsDelaysAndOverlappingPauses() {
        var clock = new ManualScheduler();
        List<Integer> shown = new ArrayList<>();
        var p = new WallpaperPlayer(new int[] {100, 200, 300}, 0, false, shown::add, clock, () -> clock.now);
        p.start();
        assertEquals(List.of(0), shown);
        clock.advance(99);
        assertEquals(0, p.frame());
        clock.advance(1);
        assertEquals(1, p.frame());
        clock.advance(150);
        p.pause(WallpaperPlayer.Reason.MINIMIZED);
        p.pause(WallpaperPlayer.Reason.GAME);
        assertEquals(0, clock.live(), "nothing scheduled while paused");
        clock.advance(10_000);
        assertEquals(1, p.frame(), "no frame changes while paused");
        p.resume(WallpaperPlayer.Reason.GAME);
        assertTrue(p.paused(), "still minimized: does not resume early");
        assertEquals(0, clock.live());
        p.resume(WallpaperPlayer.Reason.MINIMIZED);
        assertFalse(p.paused());
        clock.advance(49);
        assertEquals(1, p.frame(), "resumes with the time left in the frame (50 ms)");
        clock.advance(1);
        assertEquals(2, p.frame());
        clock.advance(300);
        assertEquals(0, p.frame(), "loops forever");
        long before = p.changes();
        p.close();
        clock.advance(10_000);
        assertEquals(before, p.changes(), "nothing after close");
        assertEquals(0, clock.live());
        p.resume(WallpaperPlayer.Reason.USER);
        assertFalse(p.scheduled());
    }

    @Test void playerHonoursLoopCountsAndContinuousLoop() {
        var clock = new ManualScheduler();
        var once = new WallpaperPlayer(new int[] {100, 100}, -1, false, i -> {}, clock, () -> clock.now);
        once.start();
        clock.advance(1000);
        assertTrue(once.finished());
        assertEquals(1, once.frame(), "ends on the last frame");
        var twice = new WallpaperPlayer(new int[] {100, 100}, 1, false, i -> {}, clock, () -> clock.now);
        twice.start();
        clock.advance(350);
        assertFalse(twice.finished());
        clock.advance(1000);
        assertTrue(twice.finished());
        var forced = new WallpaperPlayer(new int[] {100, 100}, -1, true, i -> {}, clock, () -> clock.now);
        forced.start();
        clock.advance(10_000);
        assertFalse(forced.finished(), "continuous-loop option");
        var paused = new WallpaperPlayer(new int[] {100, 100}, 0, false, i -> {}, clock, () -> clock.now);
        paused.pause(WallpaperPlayer.Reason.USER);
        paused.start();
        assertEquals(0, paused.frame());
        assertFalse(paused.scheduled(), "starting while paused shows one frame and schedules nothing");
    }

    @Test void repeatedDecodesReleaseMemory() throws Exception {
        List<Frame> frames = new ArrayList<>();
        for (int i = 0; i < 30; i++) frames.add(Frame.fill(0, 0, 640, 360, i % 2 == 0 ? RED : BLUE, 4, "none"));
        Path gif = write(dir, "repeat.gif", gif(frames, 0));
        Runtime rt = Runtime.getRuntime();
        System.gc();
        long base = rt.totalMemory() - rt.freeMemory();
        for (int i = 0; i < 25; i++) {
            var d = decode(gif, AppearanceSettings.Profile.BALANCED);
            assertEquals(30, d.frames().size() + 0 * d.frames().size(), "decoded");
        }
        System.gc();
        long after = rt.totalMemory() - rt.freeMemory();
        assertTrue(after - base < 64L << 20, "no growth across 25 decodes: " + ((after - base) >> 20) + " MB");
    }

    @Test void decodingCanBeCancelled() throws Exception {
        List<Frame> frames = new ArrayList<>();
        for (int i = 0; i < 10; i++) frames.add(Frame.fill(0, 0, 32, 32, RED, 10, "none"));
        Path gif = write(dir, "cancel.gif", gif(frames, 0));
        assertEquals("appearance.error.cancelled", assertThrows(WallpaperStore.WallpaperException.class,
                () -> WallpaperDecoder.decode(gif, WallpaperStore.probe(gif), BIG, AppearanceSettings.Profile.BALANCED, 0, false, () -> true)).key);
    }

    @Test void geometryOfEachPositioningMode() {
        assertArrayEquals(new double[] {0, -100, 1000, 700}, WallpaperGeometry.of(AppearanceSettings.Position.FILL, 1000, 700, 1000, 500, 0.5, 0.5), 0.01);
        assertArrayEquals(new double[] {0, 0, 1000, 700}, WallpaperGeometry.of(AppearanceSettings.Position.FILL, 1000, 700, 1000, 500, 0.5, 0), 0.01, "focus at the top");
        assertArrayEquals(new double[] {142.86, 0, 714.29, 500}, WallpaperGeometry.of(AppearanceSettings.Position.FIT, 1000, 700, 1000, 500, 0.5, 0.5), 0.01);
        assertArrayEquals(new double[] {400, 200, 200, 100}, WallpaperGeometry.of(AppearanceSettings.Position.CENTER, 200, 100, 1000, 500, 0.5, 0.5), 0.01);
        assertArrayEquals(new double[] {0, 0, 1000, 500}, WallpaperGeometry.of(AppearanceSettings.Position.STRETCH, 200, 100, 1000, 500, 0.5, 0.5), 0.01);
    }

    static String sha(Path p) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p)));
    }
}
