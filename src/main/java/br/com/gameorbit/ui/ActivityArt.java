package br.com.gameorbit.ui;

import br.com.gameorbit.Game;
import javafx.beans.InvalidationListener;
import javafx.beans.WeakInvalidationListener;
import javafx.geometry.Rectangle2D;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.Region;
import javafx.scene.shape.Rectangle;

/**
 * Horizontal image of a Statistics card, loaded asynchronously from the shared {@link Artwork}
 * providers and cache (no extra source, no extra download):
 * <ol>
 *   <li>the banner — official Steam horizontal art first, SteamGridDB heroes when a key is set — cropped to fill;</li>
 *   <li>without a banner, the vertical cover shown whole (never stretched) over a dimmed fill of itself;</li>
 *   <li>without either, the generated placeholder used everywhere else.</li>
 * </ol>
 * Once resolved, the result is kept for the card's lifetime, so switching periods never reloads it.
 */
public final class ActivityArt extends Region {
    public enum Mode { LOADING, BANNER, COVER, PLACEHOLDER }

    private final Game game;
    private final Artwork service;
    private final String banner;
    private final String cover;
    private final Poster placeholder;
    private final ImageView fill = new ImageView();
    private final ImageView main = new ImageView();
    private final Rectangle clip = new Rectangle();
    private Mode mode = Mode.LOADING;
    private boolean requested;
    private boolean coverRequested;
    private Runnable cancel;
    private final InvalidationListener visibility;

    public ActivityArt(Game game, String bannerLocal, String coverLocal, Artwork service) {
        this.game = game;
        this.service = service;
        this.banner = bannerLocal == null ? "" : bannerLocal;
        this.cover = coverLocal == null ? "" : coverLocal;
        this.placeholder = new Poster(game.id().hashCode());
        getStyleClass().add("activity-art");
        fill.setOpacity(0.30);
        fill.setMouseTransparent(true);
        main.setMouseTransparent(true);
        main.setPreserveRatio(false);
        clip.setArcWidth(14);
        clip.setArcHeight(14);
        setClip(clip);
        getChildren().addAll(placeholder, fill, main);
        setMinSize(0, 0);
        visibility = o -> {
            if (service.backgroundProperty().get()) stopPending();
            else requestLayout();
        };
        var weak = new WeakInvalidationListener(visibility);
        sceneProperty().addListener((o, old, scene) -> {
            if (old != null) service.backgroundProperty().removeListener(weak);
            if (scene == null) stopPending();
            else service.backgroundProperty().addListener(weak);
            requestLayout();
        });
    }

    public Mode mode() {
        return mode;
    }

    private void stopPending() {
        if (cancel != null) cancel.run();
        cancel = null;
        if (mode == Mode.LOADING) requested = false;
    }

    private int bucket(double pixels, int max) {
        double scale = getScene() != null && getScene().getWindow() != null ? getScene().getWindow().getOutputScaleX() : 1;
        return Math.max(64, Math.min(max, 64 * (int) Math.ceil(pixels * scale / 64)));
    }

    private void request(double w, double h) {
        requested = true;
        coverRequested = false;
        Runnable c = service.load(game, Artwork.Kind.BANNER, banner, bucket(Math.max(w, h / .375), 1280), img -> {
            cancel = null;
            show(Mode.BANNER, img);
        }, () -> requestCover(h));
        // A cached hit or miss answers synchronously; keep only the cancel of what is still pending.
        if (mode == Mode.LOADING && !coverRequested) cancel = c;
    }

    private void requestCover(double h) {
        coverRequested = true;
        Runnable c = service.load(game, Artwork.Kind.COVER, cover, bucket(h, 384), img -> {
            cancel = null;
            show(Mode.COVER, img);
        }, () -> {
            cancel = null;
            show(Mode.PLACEHOLDER, null);
        });
        cancel = mode == Mode.LOADING ? c : null;
    }

    private void show(Mode next, Image image) {
        mode = next;
        main.setImage(image);
        fill.setImage(next == Mode.COVER ? image : null);
        requestLayout();
    }

    @Override
    protected void layoutChildren() {
        double w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (!requested && mode == Mode.LOADING && getScene() != null && getScene().getWindow() != null
                && !service.backgroundProperty().get()) {
            request(w, h);
        }
        clip.setWidth(w);
        clip.setHeight(h);
        placeholder.resizeRelocate(0, 0, w, h);
        placeholder.setVisible(main.getImage() == null);
        Image src = main.getImage();
        if (src == null) return;
        if (mode == Mode.COVER) {
            cover(fill, src, w, h);
            double fw = Math.min(w, h * src.getWidth() / src.getHeight());
            main.setViewport(null);
            main.setFitWidth(fw);
            main.setFitHeight(fw * src.getHeight() / src.getWidth());
            main.relocate((w - fw) / 2, (h - main.getFitHeight()) / 2);
        } else {
            cover(main, src, w, h);
        }
    }

    /** Crops the image to fill w×h without distortion (centered). */
    private static void cover(ImageView view, Image src, double w, double h) {
        double scale = Math.max(w / src.getWidth(), h / src.getHeight());
        double sw = w / scale, sh = h / scale;
        view.setViewport(new Rectangle2D((src.getWidth() - sw) / 2, (src.getHeight() - sh) / 2, sw, sh));
        view.setFitWidth(w);
        view.setFitHeight(h);
        view.relocate(0, 0);
    }
}
