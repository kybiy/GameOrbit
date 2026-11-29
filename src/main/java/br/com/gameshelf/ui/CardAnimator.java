package br.com.gameshelf.ui;

import javafx.animation.Animation;
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.ParallelTransition;
import javafx.animation.RotateTransition;
import javafx.animation.ScaleTransition;
import javafx.animation.TranslateTransition;
import javafx.scene.Node;
import javafx.util.Duration;

/**
 * Animates library cards with a sequential "dealt into grid" cascade
 * (diagonal slide, subtle scale, slight card tilt, staggered delay, and smooth deceleration).
 * Uses render-only transforms so grid column/row layout and alignment are never disturbed.
 */
public final class CardAnimator {
    private static final String ANIM_KEY = "gameorbit.card.entrance";

    // Snappy-yet-silky cubic-bezier settle curve
    private static final Interpolator DEAL_EASE = Interpolator.SPLINE(0.16, 1.0, 0.30, 1.0);

    private static final double MAX_GRID_DELAY_MS = 448;
    private static final double MAX_LIST_DELAY_MS = 364;

    public static final double GRID_DURATION_MS = 300.0;
    public static final double GRID_FADE_MS = 225.0;
    public static final double GRID_STAGGER_MS = 32.0;
    public static final double GRID_OFFSET_X = -28.0;
    public static final double GRID_OFFSET_Y = 16.0;
    public static final double GRID_INITIAL_SCALE = 0.945;
    public static final double GRID_INITIAL_ROTATE_DEG = -2.2;

    public static final double LIST_DURATION_MS = 250.0;
    public static final double LIST_FADE_MS = 190.0;
    public static final double LIST_STAGGER_MS = 26.0;
    public static final double LIST_OFFSET_X = -20.0;
    public static final double LIST_OFFSET_Y = 10.0;
    public static final double LIST_INITIAL_SCALE = 0.985;

    private CardAnimator() {}

    public static void animateDeal(Node node, int slot, boolean listMode, double elapsedWaveMs) {
        animateDeal(node, slot, slot + 1, listMode, elapsedWaveMs);
    }

    public static void animateDeal(Node node, int slot, int count, boolean listMode, double elapsedWaveMs) {
        if (node == null) return;
        cancel(node);
        double stagger = listMode ? LIST_STAGGER_MS : GRID_STAGGER_MS;
        double delayBudget = listMode ? MAX_LIST_DELAY_MS : MAX_GRID_DELAY_MS;
        double targetDelayMs = slot * Math.min(stagger, delayBudget / Math.max(1, count - 1));
        double moveDurationMs = listMode ? LIST_DURATION_MS : GRID_DURATION_MS;
        double fadeDurationMs = listMode ? LIST_FADE_MS : GRID_FADE_MS;
        if (elapsedWaveMs >= targetDelayMs + moveDurationMs - 16.0) {
            reset(node);
            return;
        }

        double offsetX = listMode ? LIST_OFFSET_X : GRID_OFFSET_X;
        double offsetY = listMode ? LIST_OFFSET_Y : GRID_OFFSET_Y;
        double initScale = listMode ? LIST_INITIAL_SCALE : GRID_INITIAL_SCALE;
        double initRotate = listMode ? 0.0 : GRID_INITIAL_ROTATE_DEG;

        node.setOpacity(0.0);
        node.setTranslateX(offsetX);
        node.setTranslateY(offsetY);
        node.setScaleX(initScale);
        node.setScaleY(initScale);
        node.setRotate(initRotate);

        FadeTransition fade = new FadeTransition(Duration.millis(fadeDurationMs), node);
        fade.setFromValue(0.0);
        fade.setToValue(1.0);
        fade.setInterpolator(Interpolator.EASE_OUT);

        Duration moveDuration = Duration.millis(moveDurationMs);

        TranslateTransition slide = new TranslateTransition(moveDuration, node);
        slide.setFromX(offsetX);
        slide.setToX(0.0);
        slide.setFromY(offsetY);
        slide.setToY(0.0);
        slide.setInterpolator(DEAL_EASE);

        ScaleTransition scale = new ScaleTransition(moveDuration, node);
        scale.setFromX(initScale);
        scale.setFromY(initScale);
        scale.setToX(1.0);
        scale.setToY(1.0);
        scale.setInterpolator(DEAL_EASE);

        ParallelTransition entrance;
        if (initRotate != 0.0) {
            RotateTransition tilt = new RotateTransition(moveDuration, node);
            tilt.setFromAngle(initRotate);
            tilt.setToAngle(0.0);
            tilt.setInterpolator(DEAL_EASE);
            entrance = new ParallelTransition(fade, slide, scale, tilt);
        } else {
            entrance = new ParallelTransition(fade, slide, scale);
        }

        double remainingDelayMs = targetDelayMs - elapsedWaveMs;
        if (remainingDelayMs > 0.0) {
            entrance.setDelay(Duration.millis(remainingDelayMs));
        }

        entrance.setOnFinished(e -> {
            node.getProperties().remove(ANIM_KEY);
            applyRestState(node);
        });
        node.getProperties().put(ANIM_KEY, entrance);
        entrance.play();
        if (remainingDelayMs < 0.0) {
            entrance.jumpTo(Duration.millis(-remainingDelayMs));
        }
    }

    public static boolean isAnimating(Node node) {
        if (node == null) return false;
        Object existing = node.getProperties().get(ANIM_KEY);
        return existing instanceof Animation anim && anim.getStatus() == Animation.Status.RUNNING;
    }

    public static void reset(Node node) {
        if (node == null) return;
        cancel(node);
        applyRestState(node);
    }

    public static void cancel(Node node) {
        if (node == null) return;
        Object existing = node.getProperties().remove(ANIM_KEY);
        if (existing instanceof Animation anim) {
            anim.stop();
        }
    }

    private static void applyRestState(Node node) {
        node.setOpacity(1.0);
        node.setTranslateX(0.0);
        node.setTranslateY(0.0);
        node.setScaleX(1.0);
        node.setScaleY(1.0);
        node.setRotate(0.0);
    }
}
