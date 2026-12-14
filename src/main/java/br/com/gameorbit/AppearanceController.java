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
    private AppearanceSettings saved = AppearanceSettings.DEFAULT, shown = AppearanceSettings.DEFAULT;
    private boolean previewing;
    private String decodedKey;
    private String error; // i18n key of the last wallpaper failure, null when fine
    private boolean decoding;
    // Raw conditions; the settings decide which of them pause the animation.
    private boolean minimized, hidden, gameRunning;
    private volatile boolean locked;
    private volatile boolean animating;
    /** Called on the JavaFX thread after a wallpaper finished loading or failed (Settings refreshes its status). */
    Consumer<AppearanceController> onLoaded = c -> {};

    AppearanceController(MainWindow app, BorderPane root, Path dataDir) {
        this.app = app;
        this.root = root;
        this.store = new WallpaperStore(dataDir);
        shell.getChildren().addAll(layer, root);
        shell.getStyleClass().add("app-shell");
        trimTimer.setOnFinished(e -> trimIfStillAway());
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
        saved = s;
        previewing = false;
        show(s);
        Set<String> keep = s.hasWallpaper() ? Set.of(s.wallpaper()) : Set.of();
        app.work(() -> store.prune(keep));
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
            decoding = false;
            pendingKey = null;
            layer.clear();
            decodedKey = null;
            error = null;
            animating = false;
            trimmed = false;
        } else {
            String key = decodeKey(s);
            if (key.equals(decodedKey) && (layer.showing() || error != null)) {
                if (layer.showing()) layer.apply(s);
            } else if (!key.equals(pendingKey)) {
                decode(s, key);
            }
        }
        refreshTokens();
        syncPauses();
        if (before.light() != s.light() || !before.accent().equals(s.accent())) app.themeChanged();
    }

    private String pendingKey;

    /** What requires decoding again: the file, the baked blur, the frosted copy and the profile's limits. */
    private static String decodeKey(AppearanceSettings s) {
        return s.wallpaper() + '|' + s.blur() + '|' + s.sidebarBlur() + '|' + s.profile();
    }

    private void decode(AppearanceSettings s, String key) {
        long gen = generation.incrementAndGet();
        Path file = store.resolve(s.wallpaper());
        WallpaperDecoder.Target target = target();
        decoding = true;
        pendingKey = key;
        decoder.submit(() -> {
            try {
                if (file == null) throw new WallpaperStore.WallpaperException("appearance.error.missing", "not a managed wallpaper");
                var probe = WallpaperStore.probe(file);
                // Frames become images as they are composed: the heap holds one frame at a time, not the animation.
                var collector = new WallpaperLayer.Collector();
                var decoded = WallpaperDecoder.decode(file, probe, target, s.profile(), s.blur(), s.sidebarBlur(), () -> generation.get() != gen, collector);
                var prepared = collector.prepared(decoded);
                // Only these few values outlive this task: the decoded pixel arrays become garbage here.
                String summary = probe.format() + " " + probe.width() + "x" + probe.height() + ", " + decoded.frames().size() + "/"
                        + decoded.sourceFrames() + " frames, " + (decoded.bytes() >> 20) + " MB";
                Platform.runLater(() -> {
                    if (generation.get() != gen) return;
                    finished(key, null);
                    layer.show(prepared, shown, effectivePauses());
                    animating = prepared.source().animated();
                    trimmed = false;
                    refreshTokens();
                    syncPauses(); // still away: the release timer starts again
                    app.logger.info("Appearance", "Wallpaper shown: " + summary);
                    onLoaded.accept(this);
                });
            } catch (WallpaperStore.WallpaperException e) {
                if ("appearance.error.cancelled".equals(e.key)) return;
                failed(gen, key, e.key, e.getMessage());
            } catch (OutOfMemoryError e) {
                failed(gen, key, "appearance.error.tooLarge", "out of memory");
            } catch (RuntimeException e) {
                failed(gen, key, "appearance.error.corrupt", e.getClass().getSimpleName());
            }
        });
    }

    private void finished(String key, String errorKey) {
        decoding = false;
        pendingKey = null;
        decodedKey = key;
        error = errorKey;
    }

    private void failed(long gen, String key, String errorKey, String detail) {
        Platform.runLater(() -> {
            if (generation.get() != gen) return;
            finished(key, errorKey);
            layer.clear();
            animating = false;
            refreshTokens();
            app.logger.warn("Appearance", "Wallpaper not shown (" + errorKey + "): " + detail);
            app.statusManager.showWarning(() -> app.i18n.t(errorKey));
            onLoaded.accept(this);
        });
    }

    /** Largest screen in device pixels: frames are decoded once for any window size on any monitor. */
    private static WallpaperDecoder.Target target() {
        double w = 1280, h = 720;
        for (Screen screen : Screen.getScreens()) {
            w = Math.max(w, screen.getBounds().getWidth() * screen.getOutputScaleX());
            h = Math.max(h, screen.getBounds().getHeight() * screen.getOutputScaleY());
        }
        return new WallpaperDecoder.Target((int) Math.min(w, 7680), (int) Math.min(h, 4320));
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
        this.minimized = minimized;
        this.hidden = hidden;
        syncPauses();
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
                decode(shown, decodeKey(shown)); // the still frame stays on screen until the animation is back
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
        layer.clear();
        animating = false;
    }
}
