package br.com.gameorbit.appearance;

import javafx.application.Platform;
import javafx.geometry.Bounds;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.PixelBuffer;
import javafx.scene.image.WritableImage;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The layer behind the whole window (sidebar included) that shows the wallpaper (Beta 6). It owns the frames,
 * the player and the overlay; {@link #clear()} releases all of them. Brightness is a translucent overlay and
 * blur is baked into the frames by {@link WallpaperDecoder}, so nothing is recalculated per frame. The frosted
 * sidebar shows a strongly blurred low-resolution copy, clipped to the sidebar's area and aligned with the main
 * image, so only the background behind the sidebar is blurred — never its text or icons.
 */
public final class WallpaperLayer extends Region {
    /** Frames converted for JavaFX; built off the JavaFX thread by {@link #prepare}. */
    public record Prepared(List<Image> frames, List<Image> backdrop, Info source) {}

    /**
     * What the layer needs after decoding — sizes and timing, never pixels: the decoded arrays are garbage once the
     * images exist (keeping them doubled the memory of an animated wallpaper).
     */
    public record Info(int sourceWidth, int sourceHeight, int[] delays, int loops) {
        public boolean animated() { return delays.length > 1; }
    }

    private final ImageView main = new ImageView(), frost = new ImageView();
    private final Region tile = new Region(), frostTile = new Region();
    private final Region overlay = new Region();
    private final Rectangle frostClip = new Rectangle();
    private Prepared current;
    private AppearanceSettings settings = AppearanceSettings.DEFAULT;
    private WallpaperPlayer player;
    private final AtomicInteger requested = new AtomicInteger(-1);
    private final java.util.concurrent.atomic.AtomicBoolean posted = new java.util.concurrent.atomic.AtomicBoolean();
    private int shown = -1;
    private Bounds sidebar;

    public WallpaperLayer() {
        getStyleClass().add("wallpaper-layer");
        setMouseTransparent(true);
        setFocusTraversable(false);
        main.setSmooth(true);
        frost.setSmooth(true);
        frost.setClip(frostClip);
        Rectangle clip = new Rectangle();
        clip.widthProperty().bind(widthProperty());
        clip.heightProperty().bind(heightProperty());
        setClip(clip);
        getChildren().addAll(main, tile, frost, frostTile, overlay);
        // Laid out by hand: the image's size must never become the window's preferred or minimum size.
        getChildren().forEach(n -> n.setManaged(false));
        setMinSize(0, 0);
        setPrefSize(0, 0);
        setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE); // a StackPane stretches it over the whole window
        frostTile.setClip(new Rectangle());
        setVisible(false);
    }

    /** Converts decoded pixels to images. Any thread; the decoded arrays can be dropped afterwards. */
    public static Prepared prepare(WallpaperDecoder.Decoded d) {
        List<Image> main = new ArrayList<>(d.frames().size()), back = new ArrayList<>(d.backdrop().size());
        for (var f : d.frames()) main.add(image(f));
        for (var f : d.backdrop()) back.add(image(f));
        return new Prepared(List.copyOf(main), List.copyOf(back), info(d));
    }

    private static Info info(WallpaperDecoder.Decoded d) {
        int[] delays = d.frames().stream().mapToInt(WallpaperDecoder.RasterFrame::delayMs).toArray();
        return new Info(d.sourceWidth(), d.sourceHeight(), delays, d.loops());
    }

    /**
     * Decoder sink that turns each frame into an image as soon as it is composed and drops its pixel array, so the
     * Java heap never holds the whole animation (only the frame being composed). Use one per decode, then
     * {@link #prepared}.
     */
    public static final class Collector implements WallpaperDecoder.Sink {
        private final List<Image> main = new ArrayList<>(), back = new ArrayList<>();

        @Override public WallpaperDecoder.RasterFrame accept(WallpaperDecoder.RasterFrame f, boolean backdrop) {
            (backdrop ? back : main).add(image(f));
            return new WallpaperDecoder.RasterFrame(f.width(), f.height(), null, f.delayMs());
        }

        public Prepared prepared(WallpaperDecoder.Decoded d) {
            return new Prepared(List.copyOf(main), List.copyOf(back), info(d));
        }
    }

    /**
     * One frame as an image whose pixels live outside the Java heap (a direct buffer shared with JavaFX, no copy):
     * released frames give their memory back to Windows, while a grown Java heap would keep it.
     */
    static Image image(WallpaperDecoder.RasterFrame f) {
        int w = f.width(), h = f.height();
        int[] src = f.argb();
        IntBuffer buf = ByteBuffer.allocateDirect(4 * w * h).order(ByteOrder.nativeOrder()).asIntBuffer();
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            int base = y * w;
            for (int x = 0; x < w; x++) {
                int p = src[base + x], a = p >>> 24;
                if (a == 255) row[x] = p;
                else if (a == 0) row[x] = 0;
                else {
                    int r = ((p >>> 16 & 0xff) * a + 127) / 255, g = ((p >>> 8 & 0xff) * a + 127) / 255, b = ((p & 0xff) * a + 127) / 255;
                    row[x] = a << 24 | r << 16 | g << 8 | b; // JavaFX pixel buffers are premultiplied
                }
            }
            buf.put(row);
        }
        buf.rewind();
        return new WritableImage(new PixelBuffer<>(w, h, buf, PixelFormat.getIntArgbPreInstance()));
    }

    /** Shows new frames (JavaFX thread). The previous frames, player and task are released first. */
    public void show(Prepared p, AppearanceSettings s, java.util.Set<WallpaperPlayer.Reason> pausedFor) {
        clear();
        current = p;
        settings = s;
        shown = -1;
        if (p.source().animated()) {
            player = WallpaperPlayer.of(p.source().delays(), p.source().loops(), s.loop(), this::request);
            for (var r : pausedFor) player.pause(r);
            if (!s.playing()) player.pause(WallpaperPlayer.Reason.USER);
            player.start();
        } else {
            display(0);
        }
        setVisible(true);
        apply(s);
    }

    /** Releases frames, the player and its scheduled task; the layer shows nothing afterwards. */
    public void clear() {
        if (player != null) player.close();
        player = null;
        current = null;
        shown = -1;
        requested.set(-1);
        main.setImage(null);
        frost.setImage(null);
        tile.setBackground(null);
        frostTile.setBackground(null);
        setVisible(false);
    }

    /**
     * Keeps only the frame on screen and releases the others and the player (their memory goes back to Windows
     * after the next collection). Used while the animation is paused because nobody can see it; the controller
     * decodes again when it may play. Returns false when there is nothing to release.
     */
    public boolean trimToShownFrame() {
        if (current == null || !current.source().animated()) return false;
        int i = Math.max(0, Math.min(shown, current.frames().size() - 1));
        Image img = current.frames().get(i);
        List<Image> back = current.backdrop().isEmpty() ? List.of()
                : List.of(current.backdrop().get(Math.min(i, current.backdrop().size() - 1)));
        if (player != null) player.close();
        player = null;
        requested.set(-1);
        Info info = current.source();
        current = new Prepared(List.of(img), back, new Info(info.sourceWidth(), info.sourceHeight(), new int[] {0}, info.loops()));
        display(0);
        return true;
    }
    public WallpaperPlayer player() { return player; }
    public boolean showing() { return current != null; }
    public Prepared prepared() { return current; }
    public int shownFrame() { return shown; }

    /** Player thread: asks for a frame; at most one update is queued, the newest index wins. */
    private void request(int index) {
        requested.set(index);
        if (posted.compareAndSet(false, true)) Platform.runLater(() -> {
            posted.set(false);
            int i = requested.get();
            if (i >= 0 && current != null) display(i);
        });
    }

    private void display(int index) {
        if (current == null || index >= current.frames().size()) return;
        shown = index;
        Image img = current.frames().get(index);
        Image back = current.backdrop().isEmpty() ? null : current.backdrop().get(Math.min(index, current.backdrop().size() - 1));
        if (settings.position() == AppearanceSettings.Position.TILE) {
            tile.setBackground(tiled(img));
            frostTile.setBackground(back == null ? null : tiled(back));
            main.setImage(null);
            frost.setImage(null);
        } else {
            main.setImage(img);
            frost.setImage(back);
            tile.setBackground(null);
            frostTile.setBackground(null);
        }
    }

    private Background tiled(Image img) {
        var size = new BackgroundSize(current.source().sourceWidth(), current.source().sourceHeight(), false, false, false, false);
        return new Background(new BackgroundImage(img, BackgroundRepeat.REPEAT, BackgroundRepeat.REPEAT, BackgroundPosition.DEFAULT, size));
    }

    /** Position, overlay and sidebar frost for new settings without decoding again. */
    public void apply(AppearanceSettings s) {
        boolean tileChanged = (s.position() == AppearanceSettings.Position.TILE) != (settings.position() == AppearanceSettings.Position.TILE);
        settings = s;
        int b = s.brightness();
        overlay.setBackground(b == 0 ? null : new Background(new BackgroundFill(
                b < 0 ? Color.rgb(0, 0, 0, -b / 100.0) : Color.rgb(255, 255, 255, b / 100.0), null, null)));
        frost.setVisible(s.sidebarBlur());
        frostTile.setVisible(s.sidebarBlur());
        if (tileChanged && shown >= 0) display(shown);
        if (player != null) player.set(WallpaperPlayer.Reason.USER, !s.playing());
        requestLayout();
    }

    /** Area of the sidebar in this layer's coordinates (the frost is drawn only there). */
    public void sidebarBounds(Bounds b) {
        sidebar = b;
        requestLayout();
    }

    @Override protected void layoutChildren() {
        double w = getWidth(), h = getHeight();
        overlay.resizeRelocate(0, 0, w, h);
        tile.resizeRelocate(0, 0, w, h);
        frostTile.resizeRelocate(0, 0, w, h);
        if (sidebar != null) {
            frostClip.setX(sidebar.getMinX()); frostClip.setY(sidebar.getMinY());
            frostClip.setWidth(sidebar.getWidth()); frostClip.setHeight(sidebar.getHeight());
            if (frostTile.getClip() instanceof Rectangle r) {
                r.setX(sidebar.getMinX()); r.setY(sidebar.getMinY()); r.setWidth(sidebar.getWidth()); r.setHeight(sidebar.getHeight());
            }
        }
        if (current == null) return;
        double[] g = WallpaperGeometry.of(settings.position(), current.source().sourceWidth(), current.source().sourceHeight(), w, h,
                settings.focusX() / 100.0, settings.focusY() / 100.0);
        for (ImageView v : List.of(main, frost)) {
            v.setPreserveRatio(false);
            v.setFitWidth(g[2]);
            v.setFitHeight(g[3]);
            v.relocate(g[0], g[1]);
        }
    }
}
