package br.com.gameorbit;

import br.com.gameorbit.appearance.*;
import br.com.gameorbit.appearance.WallpaperPlayer.Reason;
import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.geometry.Bounds;
import javafx.scene.Node;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.StackPane;
import javafx.stage.Screen;

import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Applies the appearance settings to the main window (Beta 6): theme class, accent, translucent backgrounds
 * and the wallpaper behind the whole window. Settings opens a live preview that is only stored on Apply;
 * leaving Settings without applying returns to the stored look.
 *
 * <p>The scene's root is {@link #shell}: the wallpaper layer with the original window ({@code root}) above it.
 * Decoding runs on one background thread; only the newest request is shown (older ones are cancelled).
 */
final class AppearanceController implements AutoCloseable {
    final StackPane shell = new StackPane();
    final WallpaperLayer layer = new WallpaperLayer();
    final WallpaperStore store;

    private final MainWindow app;
    private final BorderPane root;
    private final ExecutorService decoder = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("gameorbit-wallpaper-decode").priority(Thread.NORM_PRIORITY - 1).factory());
    private final AtomicLong generation = new AtomicLong();
    private final AtomicLong pruneGen = new AtomicLong();
    private volatile AppearanceSettings saved = AppearanceSettings.DEFAULT, shown = AppearanceSettings.DEFAULT;
    private volatile boolean previewing;
    private String decodedKey;
    private WallpaperDecoder.Target decodedTarget;
    private String error; // i18n key of the last wallpaper failure, null when fine
    private boolean decoding;
    // Raw conditions; the settings decide which of them pause the animation.
    private boolean minimized, hidden, gameRunning;
    private volatile boolean locked;
    private volatile boolean animating;
    /** Called on the JavaFX thread after a wallpaper finished loading or failed (Settings refreshes its status). */
    Consumer<AppearanceController> onLoaded = c -> {};
    /** The open Settings panel, null outside Settings: only it may start a preview. */
    AppearancePanel editor;
    private final javafx.animation.PauseTransition resizeTimer = new javafx.animation.PauseTransition(javafx.util.Duration.millis(400));

    AppearanceController(MainWindow app, BorderPane root, Path dataDir) {
        this.app = app;
        this.root = root;
        this.store = new WallpaperStore(dataDir);
        shell.getChildren().addAll(layer, root);
        shell.getStyleClass().add("app-shell");
        trimTimer.setOnFinished(e -> trimIfStillAway());
        resizeTimer.setOnFinished(e -> checkResizeTarget());
        if (app.stage != null) {
            ChangeListener<Number> resized = (o, a, b) -> {
                if (shown.hasWallpaper() && layer.showing() && !minimized && !hidden) resizeTimer.playFromStart();
            };
            app.stage.widthProperty().addListener(resized);
            app.stage.heightProperty().addListener(resized);
        }
        ChangeListener<Bounds> sidebarMoved = (o, a, b) -> layer.sidebarBounds(b);
        root.leftProperty().addListener((o, old, side) -> {
            if (old != null) old.boundsInParentProperty().removeListener(sidebarMoved);
            if (side != null) {
                side.boundsInParentProperty().addListener(sidebarMoved);
                layer.sidebarBounds(side.getBoundsInParent());
            }
        });
    }

    AppearanceSettings saved() { return saved; }
    AppearanceSettings shown() { return shown; }
    boolean previewing() { return previewing; }
    String error() { return error; }
    boolean decoding() { return decoding; }
    boolean wallpaperShown() { return layer.showing(); }

    /** Reads the stored settings and shows them (startup, theme changes made elsewhere, cancel). */
    void applySaved() {
        saved = AppearanceSettings.load(app.library::setting);
        previewing = false;
        show(saved);
    }

    /** Shows unsaved settings (Settings' live preview). */
    void preview(AppearanceSettings s) {
        previewing = true;
        show(s);
    }

    /** Settings was left: its panel is released and a look that was not applied is discarded. */
    void leaveSettings() {
        editor = null;
        onLoaded = c -> {};
        revert();
    }

    /** Leaves the preview: the stored look comes back. */
    void revert() {
        if (!previewing) return;
        previewing = false;
        show(saved);
    }

    /** Stores the settings and keeps them on screen; wallpapers no longer used are deleted from the data folder. */
    void commit(AppearanceSettings s) {
        for (Map.Entry<String, String> e : s.toSettings().entrySet()) app.library.settingValue(e.getKey(), e.getValue());
        app.save();
        AppearanceSettings beforeSaved = saved;
        boolean wasPreviewing = previewing;
        saved = s;
        previewing = false;
        show(s);
        if (!beforeSaved.wallpaper().equals(s.wallpaper()) || wasPreviewing) {
            long pg = pruneGen.incrementAndGet();
            app.work(() -> {
                if (pruneGen.get() != pg) return;
                AppearanceSettings curSaved = saved, curShown = shown;
                Set<String> keep = new java.util.HashSet<>(2);
                if (curSaved.hasWallpaper()) keep.add(curSaved.wallpaper());
                if (previewing && curShown.hasWallpaper()) keep.add(curShown.wallpaper());
                store.prune(keep);
            });
        }
    }

    private void show(AppearanceSettings s) {
        AppearanceSettings before = shown;
        shown = s;
        for (Node n : new Node[] {shell, root}) {
            n.getStyleClass().remove("light");
            if (s.light()) n.getStyleClass().add("light");
        }
        root.setStyle(ThemeTokens.accentStyle(s.accent()));
        if (!s.hasWallpaper()) {
            generation.incrementAndGet();
            resizeTimer.stop();
            decoding = false;
            pendingKey = null;
            layer.clear();
            decodedKey = null;
            decodedTarget = null;
            error = null;
            animating = false;
            trimmed = false;
        } else {
            WallpaperDecoder.Target t = target();
            String key = decodeKey(s, t);
            if (key.equals(decodedKey) && (layer.showing() || error != null)) {
                if (layer.showing()) layer.apply(s);
            } else if (!key.equals(pendingKey)) {
                decode(s, t, key);
            }
        }
        refreshTokens();
        syncPauses();
        if (before.light() != s.light() || !before.accent().equals(s.accent())) app.themeChanged();
    }

    private String pendingKey;

    /** What requires decoding again: the file, the baked blur, the frosted copy, profile limits and target bucket. */
    private static String decodeKey(AppearanceSettings s, WallpaperDecoder.Target t) {
        return s.wallpaper() + '|' + s.blur() + '|' + s.sidebarBlur() + '|' + s.profile() + '|' + t.width() + 'x' + t.height();
    }

    private void decode(AppearanceSettings s, WallpaperDecoder.Target target, String key) {
        long gen = generation.incrementAndGet();
        Path file = store.resolve(s.wallpaper());
        decoding = true;
        pendingKey = key;
        decoder.submit(() -> {
            try {
                if (file == null) throw new WallpaperStore.WallpaperException("appearance.error.missing", "not a managed wallpaper");
                var probe = WallpaperStore.probe(file);
                // Frames become off-heap buffers as they are composed: the heap holds one frame at a time.
                var collector = new WallpaperLayer.Collector();
                var decoded = WallpaperDecoder.decode(file, probe, target, s.profile(), s.blur(), s.sidebarBlur(), () -> generation.get() != gen, collector);
                var prepared = collector.prepared(decoded);
                // Only these few values outlive this task: the decoded pixel arrays become garbage here.
                String summary = probe.format() + " " + probe.width() + "x" + probe.height() + ", " + decoded.frames().size() + "/"
                        + decoded.sourceFrames() + " frames, " + (decoded.bytes() >> 20) + " MB";
                Platform.runLater(() -> {
                    if (generation.get() != gen) return;
                    finished(key, target, null);
                    layer.show(prepared, shown, effectivePauses());
                    animating = prepared.source().animated();
                    trimmed = false;
                    refreshTokens();
                    syncPauses(); // still away: the release timer starts again
                    checkResizeTarget(); // the window may have changed size while decoding
                    app.logger.info("Appearance", "Wallpaper shown: " + summary);
                    onLoaded.accept(this);
                });
            } catch (WallpaperStore.WallpaperException e) {
                if ("appearance.error.cancelled".equals(e.key)) return;
                failed(gen, key, target, e.key, e.getMessage());
            } catch (OutOfMemoryError e) {
                failed(gen, key, target, "appearance.error.tooLarge", "out of memory");
            } catch (RuntimeException e) {
                failed(gen, key, target, "appearance.error.corrupt", e.getClass().getSimpleName());
            }
        });
    }

    private void finished(String key, WallpaperDecoder.Target target, String errorKey) {
        decoding = false;
        pendingKey = null;
        decodedKey = key;
        decodedTarget = target;
        error = errorKey;
    }

    private void failed(long gen, String key, WallpaperDecoder.Target target, String errorKey, String detail) {
        Platform.runLater(() -> {
            if (generation.get() != gen) return;
            finished(key, target, errorKey);
            layer.clear();
            animating = false;
            refreshTokens();
            app.logger.warn("Appearance", "Wallpaper not shown (" + errorKey + "): " + detail);
            app.statusManager.showWarning(() -> app.i18n.t(errorKey));
            onLoaded.accept(this);
        });
    }

    private void checkResizeTarget() {
        if (!shown.hasWallpaper() || !layer.showing() || minimized || hidden || decodedTarget == null) return;
        WallpaperDecoder.Target next = target();
        boolean grew = next.width() > decodedTarget.width() || next.height() > decodedTarget.height();
        long curArea = (long) decodedTarget.width() * decodedTarget.height();
        long nextArea = (long) next.width() * next.height();
        boolean shrankMuch = animating && nextArea * 10L < curArea * 7L;
        if (grew || shrankMuch) {
            String key = decodeKey(shown, next);
            if (!key.equals(pendingKey)) decode(shown, next, key);
        }
    }

    /** Window size in device pixels (rounded up to 128 px, capped at screen bounds) so frames match actual display size. */
    WallpaperDecoder.Target target() {
        Screen scr = Screen.getPrimary();
        if (app.stage != null && app.stage.getWidth() >= 320 && app.stage.getHeight() >= 240) {
            scr = Screen.getScreensForRectangle(app.stage.getX(), app.stage.getY(),
                            app.stage.getWidth(), app.stage.getHeight())
                    .stream().findFirst().orElse(scr);
        }
        double sx = scr.getOutputScaleX(), sy = scr.getOutputScaleY();
        double maxW = Math.min(7680, scr.getBounds().getWidth() * sx);
        double maxH = Math.min(4320, scr.getBounds().getHeight() * sy);
        double winW = app.stage != null && app.stage.getWidth() >= 320 ? app.stage.getWidth() * sx : Math.min(1280 * sx, maxW);
        double winH = app.stage != null && app.stage.getHeight() >= 240 ? app.stage.getHeight() * sy : Math.min(820 * sy, maxH);
        int bw = Math.min((int) Math.ceil(maxW), ((int) Math.ceil(winW) + 127) & ~127);
        int bh = Math.min((int) Math.ceil(maxH), ((int) Math.ceil(winH) + 127) & ~127);
        return new WallpaperDecoder.Target(Math.max(320, bw), Math.max(240, bh));
    }

    private void refreshTokens() {
        boolean wallpaper = layer.showing();
        shell.setStyle(ThemeTokens.glassStyle(shown, wallpaper));
        setClass("wallpaper", wallpaper);
        setClass("contrast-shadow", ThemeTokens.needsContrastShadow(shown, wallpaper));
    }

    private void setClass(String name, boolean on) {
        shell.getStyleClass().remove(name);
        if (on) shell.getStyleClass().add(name);
    }

    // ---- automatic pauses -------------------------------------------------------------------------------

    void windowState(boolean minimized, boolean hidden) {
        boolean wasAway = this.minimized || this.hidden;
        this.minimized = minimized;
        this.hidden = hidden;
        syncPauses();
        // Size changes are ignored while nobody sees the window: compare once when it is back.
        if (wasAway && !minimized && !hidden && shown.hasWallpaper()) resizeTimer.playFromStart();
    }

    void gameRunning(boolean running) {
        gameRunning = running;
        syncPauses();
    }

    /** Monitor thread, every 2 s: asks Windows only while an animation could play and the option is on. */
    void pollLock() {
        if (!animating || !shown.pauseLocked()) {
            if (locked) { locked = false; Platform.runLater(this::syncPauses); }
            return;
        }
        boolean now = SessionLock.locked();
        if (now != locked) {
            locked = now;
            Platform.runLater(this::syncPauses);
        }
    }

    EnumSet<Reason> effectivePauses() {
        EnumSet<Reason> r = EnumSet.noneOf(Reason.class);
        if (minimized && shown.pauseMinimized()) r.add(Reason.MINIMIZED);
        if (hidden && shown.pauseTray()) r.add(Reason.TRAY);
        if (gameRunning && shown.pauseGame()) r.add(Reason.GAME);
        if (locked && shown.pauseLocked()) r.add(Reason.LOCKED);
        if (!shown.playing()) r.add(Reason.USER);
        return r;
    }

    private void syncPauses() {
        EnumSet<Reason> want = effectivePauses();
        WallpaperPlayer p = layer.player();
        if (p != null) for (Reason r : Reason.values()) p.set(r, want.contains(r));
        // Memory while nobody can see the animation: after TRIM_AFTER only the frame on screen is kept.
        if (animating && away(want)) {
            if (!trimmed && trimTimer.getStatus() != javafx.animation.Animation.Status.RUNNING) trimTimer.playFromStart();
        } else {
            trimTimer.stop();
            if (trimmed && animating && shown.hasWallpaper()) {
                trimmed = false;
                WallpaperDecoder.Target t = target();
                decode(shown, t, decodeKey(shown, t)); // the still frame stays on screen until the animation is back
            }
        }
    }

    /** How long an animation stays paused for an "away" reason before its frames are released. */
    static final javafx.util.Duration TRIM_AFTER = javafx.util.Duration.seconds(20);
    private final javafx.animation.PauseTransition trimTimer = new javafx.animation.PauseTransition(TRIM_AFTER);
    private boolean trimmed;

    private static boolean away(EnumSet<Reason> r) {
        return r.contains(Reason.MINIMIZED) || r.contains(Reason.TRAY) || r.contains(Reason.GAME) || r.contains(Reason.LOCKED);
    }

    private void trimIfStillAway() {
        if (!animating || decoding || !away(effectivePauses())) return;
        if (layer.trimToShownFrame()) {
            trimmed = true;
            app.logger.info("Appearance", "Animated wallpaper paused: frames released until it can play again");
            decoder.submit(System::gc); // frame buffers are freed by the collector; one collection returns them now
        }
    }

    boolean trimmed() { return trimmed; }
    void trimAfter(javafx.util.Duration d) { trimTimer.setDuration(d); }

    @Override public void close() {
        generation.incrementAndGet();
        decoder.shutdownNow();
        trimTimer.stop();
        resizeTimer.stop();
        layer.clear();
        animating = false;
    }

    /** After {@link #close()}: waits for a decode in progress to end and release the wallpaper file (tests delete it). */
    boolean awaitClosed() throws InterruptedException { return decoder.awaitTermination(30, java.util.concurrent.TimeUnit.SECONDS); }
}
