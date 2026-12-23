package br.com.gameorbit.appearance;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Decodes a wallpaper into bounded, ready-to-show frames off the JavaFX thread (Beta 6).
 *
 * <p>Animated GIFs are composed exactly as browsers do: every frame is drawn on the logical screen at its
 * offset, transparent pixels keep what is underneath, and after showing, a frame is disposed by keeping it,
 * clearing its rectangle to transparent, or restoring the canvas from before it. Each kept frame is then
 * scaled to the size it is shown at (never above the original) and, when a blur is chosen, blurred once at a
 * reduced resolution — no effect is recalculated while the animation plays.
 *
 * <p>Bounds: the profile's frame-rate cap merges frames shorter than 1/fps into the previous one (the
 * animation keeps its speed: delays are summed, nothing is slowed down). If the frames still exceed the
 * profile's memory budget, their resolution is lowered (down to a 240 px short side) and then more frames are
 * merged. Frames that cannot be read after the first one end the animation where they start.
 */
public final class WallpaperDecoder {
    private WallpaperDecoder() {}

    /** One frame in ARGB (non-premultiplied), shown for {@code delayMs} (0 for a still image). */
    public record RasterFrame(int width, int height, int[] argb, int delayMs) {}

    /**
     * @param frames   main frames, already blurred when a background blur was asked
     * @param backdrop heavily blurred low-resolution copies for the frosted sidebar (empty when off)
     * @param loops    0 = forever, n = play n times, -1 = once (no loop block in the file)
     */
    public record Decoded(List<RasterFrame> frames, List<RasterFrame> backdrop, int loops, int sourceWidth, int sourceHeight,
                          long bytes, int sourceFrames, boolean truncated) {
        public boolean animated() { return frames.size() > 1; }
        public long totalMs() { long t = 0; for (RasterFrame f : frames) t += f.delayMs(); return t; }
    }

    /** Window size the wallpaper is decoded for, in pixels. */
    public record Target(int width, int height) {
        public Target { width = Math.max(320, width); height = Math.max(240, height); }
    }

    /**
     * Receives every finished frame as soon as it is composed (main or frosted backdrop) and returns what the result
     * keeps for it. {@link #KEEP} keeps the pixels; a caller that converts frames as they come can return a frame
     * without pixels ({@code argb == null}), so the decoder never holds the whole animation in the Java heap.
     */
    public interface Sink { RasterFrame accept(RasterFrame frame, boolean backdrop); }
    public static final Sink KEEP = (frame, backdrop) -> frame;

    public static final int MIN_DELAY_MS = 20;
    static final int MIN_SHORT_SIDE = 240;

    public static Decoded decode(Path file, WallpaperStore.Probe probe, Target target, AppearanceSettings.Profile profile,
                                 int blur, boolean sidebarBlur, BooleanSupplier cancelled) throws WallpaperStore.WallpaperException {
        return decode(file, probe, target, profile, blur, sidebarBlur, cancelled, KEEP);
    }

    public static Decoded decode(Path file, WallpaperStore.Probe probe, Target target, AppearanceSettings.Profile profile,
                                 int blur, boolean sidebarBlur, BooleanSupplier cancelled, Sink sink) throws WallpaperStore.WallpaperException {
        try (ImageInputStream in = ImageIO.createImageInputStream(file.toFile())) {
            if (in == null) throw new WallpaperStore.WallpaperException("appearance.error.missing", "No stream");
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) throw new WallpaperStore.WallpaperException("appearance.error.unsupported", "Unknown format");
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, false, false);
                return probe.format() == WallpaperStore.Format.GIF
                        ? decodeGif(reader, probe, target, profile, blur, sidebarBlur, cancelled, sink)
                        : decodeStill(reader, probe, target, profile, blur, sidebarBlur, sink);
            } finally {
                reader.dispose();
            }
        } catch (WallpaperStore.WallpaperException e) {
            throw e;
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            throw new WallpaperStore.WallpaperException("appearance.error.corrupt", "Wallpaper could not be decoded", e);
        }
    }

    /** Scale (≤ 1) at which the source covers the window at the profile's resolution. */
    static double coverScale(int srcW, int srcH, Target t, double profileScale) {
        double s = Math.max(t.width() * profileScale / srcW, t.height() * profileScale / srcH);
        return Math.min(1.0, s);
    }

    private static Decoded decodeStill(ImageReader reader, WallpaperStore.Probe probe, Target target,
                                       AppearanceSettings.Profile profile, int blur, boolean sidebarBlur, Sink sink) throws IOException {
        // Still images cost nothing per frame: full window resolution except in Economy.
        double scale = coverScale(probe.width(), probe.height(), target, profile == AppearanceSettings.Profile.ECONOMY ? 0.75 : 1.0);
        int tw = Math.max(1, (int) Math.round(probe.width() * scale)), th = Math.max(1, (int) Math.round(probe.height() * scale));
        ImageReadParam param = reader.getDefaultReadParam();
        // Bounded decoding: subsample huge images while reading so a 100-megapixel file never sits in memory whole.
        int sub = Math.max(1, (int) Math.floor(Math.min(probe.width() / (double) (tw * 2), probe.height() / (double) (th * 2))));
        if (sub > 1) param.setSourceSubsampling(sub, sub, 0, 0);
        BufferedImage img = reader.read(0, param);
        int[] pixels = scaled(img, tw, th);
        RasterFrame frame = new RasterFrame(tw, th, pixels, 0);
        List<RasterFrame> backdrop = sidebarBlur ? List.of(sink.accept(frosted(frame), true)) : List.of();
        if (blur > 0) frame = blurred(frame, blur, scale);
        frame = sink.accept(frame, false);
        return new Decoded(List.of(frame), backdrop, 0, probe.width(), probe.height(), bytes(List.of(frame)) + bytes(backdrop), 1, false);
    }

    /** First frame that fits {@code maxW x maxH}, subsampled while reading (a huge image is never held whole). Closes {@code in}. */
    static RasterFrame thumbnail(ImageInputStream in, int maxW, int maxH) throws IOException {
        try (in) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) throw new IOException("Unknown format");
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                double scale = Math.min(1, Math.min(maxW / (double) w, maxH / (double) h));
                int tw = Math.max(1, (int) Math.round(w * scale)), th = Math.max(1, (int) Math.round(h * scale));
                ImageReadParam param = reader.getDefaultReadParam();
                int sub = Math.max(1, Math.min(w / (tw * 2), h / (th * 2)));
                if (sub > 1) param.setSourceSubsampling(sub, sub, 0, 0);
                return new RasterFrame(tw, th, scaled(reader.read(0, param), tw, th), 0);
            } finally {
                reader.dispose();
            }
        }
    }

    private static Decoded decodeGif(ImageReader reader, WallpaperStore.Probe probe, Target target, AppearanceSettings.Profile profile,
                                     int blur, boolean sidebarBlur, BooleanSupplier cancelled, Sink sink) throws IOException {
        int screenW = probe.width(), screenH = probe.height();
        int count = Math.max(1, probe.frames());
        List<GifMetadata.Frame> meta = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            try { meta.add(GifMetadata.frame(reader, i)); }
            catch (IOException | RuntimeException e) { if (i == 0) throw e; break; }
        }
        int[] delays = new int[meta.size()];
        for (int i = 0; i < delays.length; i++) delays[i] = normalizedDelay(meta.get(i).delayMs());

        // Resolution and frame selection within the budget.
        double scale = coverScale(screenW, screenH, target, profile.scale);
        int minInterval = Math.max(MIN_DELAY_MS, 1000 / profile.maxFps);
        boolean[] keep = FrameTiming.keep(delays, minInterval);
        double blurFactor = blur > 0 ? 0.25 : 1.0;
        double minScale = Math.min(1.0, MIN_SHORT_SIDE / (double) Math.min(screenW, screenH));
        while (true) {
            int kept = FrameTiming.count(keep);
            long bytes = framesBytes(screenW, screenH, scale, blurFactor, sidebarBlur) * kept;
            if (bytes <= profile.frameBudgetBytes || kept <= 1) break;
            if (scale > minScale + 1e-6) {
                // First lower the resolution (down to a 240 px short side)...
                scale = Math.max(minScale, scale * Math.sqrt(profile.frameBudgetBytes / (double) bytes) * 0.98);
            } else {
                // ...then merge more frames (speed preserved: delays are summed).
                minInterval *= 2;
                keep = FrameTiming.keep(delays, minInterval);
                if (minInterval > 60_000) break;
            }
        }
        int[] keptDelays = FrameTiming.mergedDelays(delays, keep);

        int tw = Math.max(1, (int) Math.round(screenW * scale)), th = Math.max(1, (int) Math.round(screenH * scale));
        int[] canvas = new int[screenW * screenH];
        BufferedImage canvasImage = wrap(canvas, screenW, screenH);
        int[] previous = null;
        int[] row = new int[0];
        List<RasterFrame> frames = new ArrayList<>();
        List<RasterFrame> backdrop = new ArrayList<>();
        boolean truncated = false;
        int k = 0;
        for (int i = 0; i < meta.size(); i++) {
            if (cancelled.getAsBoolean()) throw new WallpaperStore.WallpaperException("appearance.error.cancelled", "Superseded");
            GifMetadata.Frame f = meta.get(i);
            BufferedImage img;
            try {
                img = reader.read(i);
            } catch (IOException | RuntimeException e) {
                if (i == 0) throw e;
                truncated = true; // malformed tail: the animation ends at the last good frame
                break;
            }
            if (f.disposal() == GifMetadata.Disposal.PREVIOUS) {
                if (previous == null) previous = new int[canvas.length];
                System.arraycopy(canvas, 0, previous, 0, canvas.length);
            }
            int fw = Math.min(img.getWidth(), screenW - Math.max(0, f.x())), fh = Math.min(img.getHeight(), screenH - Math.max(0, f.y()));
            if (row.length < img.getWidth()) row = new int[img.getWidth()];
            for (int y = 0; y < fh && f.x() >= 0 && f.y() >= 0; y++) {
                img.getRGB(0, y, img.getWidth(), 1, row, 0, img.getWidth());
                int base = (f.y() + y) * screenW + f.x();
                for (int x = 0; x < fw; x++) {
                    int p = row[x];
                    if ((p >>> 24) != 0) canvas[base + x] = p; // transparent pixels keep what is underneath
                }
            }
            if (keep[i]) {
                int[] px = scaled(canvasImage, tw, th);
                RasterFrame frame = new RasterFrame(tw, th, px, keptDelays[k++]);
                if (sidebarBlur) backdrop.add(sink.accept(frosted(frame), true));
                frames.add(sink.accept(blur > 0 ? blurred(frame, blur, scale) : frame, false));
            }
            switch (f.disposal()) {
                case BACKGROUND -> {
                    for (int y = Math.max(0, f.y()); y < Math.min(screenH, f.y() + f.height()); y++)
                        Arrays.fill(canvas, y * screenW + Math.max(0, f.x()), y * screenW + Math.min(screenW, f.x() + f.width()), 0);
                }
                case PREVIOUS -> { if (previous != null) System.arraycopy(previous, 0, canvas, 0, canvas.length); }
                default -> { /* keep */ }
            }
        }
        if (frames.isEmpty()) throw new WallpaperStore.WallpaperException("appearance.error.corrupt", "No readable frame");
        if (truncated) {
            // The delays were computed for the whole file: the last good frame takes the remaining time of its group.
            RasterFrame last = frames.getLast();
            frames.set(frames.size() - 1, new RasterFrame(last.width(), last.height(), last.argb(), Math.max(last.delayMs(), MIN_DELAY_MS)));
        }
        int loops = GifMetadata.loopCount(reader, 0);
        return new Decoded(List.copyOf(frames), List.copyOf(backdrop), loops, screenW, screenH, bytes(frames) + bytes(backdrop), meta.size(), truncated);
    }

    /** Bytes of one kept frame (main + frosted copy) at this scale. */
    static long framesBytes(int screenW, int screenH, double scale, double blurFactor, boolean sidebarBlur) {
        long w = Math.max(1, Math.round(screenW * scale)), h = Math.max(1, Math.round(screenH * scale));
        long main = blurFactor < 1 ? 4L * Math.max(16, w / 4) * Math.max(16, h / 4) : 4L * w * h;
        return main + (sidebarBlur ? 4L * Math.max(8, w / 8) * Math.max(8, h / 8) : 0);
    }

    /** Browsers show 0/10 ms frames for 100 ms; this keeps the same speed as a browser. */
    static int normalizedDelay(int ms) { return ms <= 10 ? 100 : ms; }

    private static long bytes(List<RasterFrame> frames) {
        long b = 0;
        for (RasterFrame f : frames) b += 4L * f.width() * f.height();
        return b;
    }

    private static BufferedImage wrap(int[] pixels, int w, int h) {
        var model = java.awt.image.ColorModel.getRGBdefault();
        var raster = java.awt.image.Raster.createPackedRaster(new DataBufferInt(pixels, pixels.length), w, h, w,
                new int[] {0xff0000, 0xff00, 0xff, 0xff000000}, null);
        return new BufferedImage(model, raster, false, null);
    }

    /** Bilinear scaling, halving first so large reductions do not alias. Returns a new ARGB array. */
    static int[] scaled(BufferedImage src, int tw, int th) {
        BufferedImage current = src;
        int cw = src.getWidth(), ch = src.getHeight();
        while (cw / 2 >= tw && ch / 2 >= th && cw > 1 && ch > 1) {
            cw /= 2; ch /= 2;
            current = draw(current, cw, ch);
        }
        if (cw != tw || ch != th || current == src || current.getType() != BufferedImage.TYPE_INT_ARGB) current = draw(current, tw, th);
        return ((DataBufferInt) current.getRaster().getDataBuffer()).getData();
    }

    private static BufferedImage draw(BufferedImage src, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setComposite(AlphaComposite.Src);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(src, 0, 0, w, h, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    /** Background blur: a quarter-resolution copy blurred once; shown scaled up (smooth), which is itself soft. */
    static RasterFrame blurred(RasterFrame f, int blur, double scale) {
        int w = Math.max(16, f.width() / 4), h = Math.max(16, f.height() / 4);
        int[] small = scaled(wrap(f.argb(), f.width(), f.height()), w, h);
        int radius = Math.max(1, (int) Math.round(blur * 0.25 * Math.max(0.25, scale)));
        BoxBlur.blur(small, w, h, radius, 3);
        return new RasterFrame(w, h, small, f.delayMs());
    }

    /** Frosted sidebar: an eighth-resolution copy with a strong blur. */
    static RasterFrame frosted(RasterFrame f) {
        int w = Math.max(8, f.width() / 8), h = Math.max(8, f.height() / 8);
        int[] small = scaled(wrap(f.argb(), f.width(), f.height()), w, h);
        BoxBlur.blur(small, w, h, 3, 3);
        return new RasterFrame(w, h, small, f.delayMs());
    }
}
