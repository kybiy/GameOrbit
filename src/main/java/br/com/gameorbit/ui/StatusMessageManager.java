package br.com.gameorbit.ui;

import br.com.gameorbit.Game;
import br.com.gameorbit.service.i18n.LocalizationService;
import javafx.animation.FadeTransition;
import javafx.animation.PauseTransition;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.util.Duration;

import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Centralized manager for temporary and persistent status notifications in the footer.
 * Supports loading indicators, confirmed launches via Playtime, auto-dismiss timers,
 * language refreshes, and safe cancellation when newer notifications arrive.
 */
public final class StatusMessageManager {
    public enum Type {
        INFO,
        LOADING,
        SUCCESS,
        WARNING,
        ERROR
    }

    private static final Duration DEFAULT_FADE_IN = Duration.millis(160);
    private static final Duration DEFAULT_FADE_OUT = Duration.millis(250);
    private static final Duration DEFAULT_SUCCESS_HOLD = Duration.seconds(4);
    private static final Duration DEFAULT_INFO_HOLD = Duration.seconds(4.5);
    private static final Duration DEFAULT_WARNING_HOLD = Duration.seconds(5);
    private static final Duration DEFAULT_ERROR_HOLD = Duration.seconds(6);
    private static final Duration DEFAULT_LAUNCH_TIMEOUT = Duration.seconds(25);
    private static final Set<String> CLIENT_PLATFORMS = Set.of("Riot Games", "Loading Bay", "Xbox");
    /**
     * Partial launch: the launcher's own Play step is automatic (official URI), but the game's own
     * launcher needs the user (Windows admin prompt + its Launch button). The bar keeps that guidance
     * and reports success only when the monitor sees the game itself. See docs/DIRECT_LAUNCH.md.
     */
    private static final Map<String, String> MANUAL_FINAL_STEP = Map.of("loadingbay:31", "launcher.status.marvelRivalsManualStep");
    static final Duration MANUAL_FINAL_STEP_TIMEOUT = Duration.minutes(3);

    interface TimerHandle {
        void cancel();
    }

    interface Scheduler {
        TimerHandle schedule(Duration delay, Runnable action);
        void animateFadeIn(Node node, Duration duration, Runnable onDone);
        void animateFadeOut(Node node, Duration duration, Runnable onDone);
    }

    private static final Scheduler FX_SCHEDULER = new Scheduler() {
        @Override
        public TimerHandle schedule(Duration delay, Runnable action) {
            PauseTransition pause = new PauseTransition(delay);
            pause.setOnFinished(e -> action.run());
            pause.play();
            return pause::stop;
        }

        @Override
        public void animateFadeIn(Node node, Duration duration, Runnable onDone) {
            node.setOpacity(0.15);
            FadeTransition fade = new FadeTransition(duration, node);
            fade.setFromValue(0.15);
            fade.setToValue(1.0);
            fade.setOnFinished(e -> {
                if (onDone != null) onDone.run();
            });
            fade.play();
            // Store on properties? We cancel logically via seq; stopping via handle is even cleaner:
            node.getProperties().put("smm.fade", fade);
        }

        @Override
        public void animateFadeOut(Node node, Duration duration, Runnable onDone) {
            FadeTransition fade = new FadeTransition(duration, node);
            fade.setFromValue(node.getOpacity());
            fade.setToValue(0.0);
            fade.setOnFinished(e -> {
                if (onDone != null) onDone.run();
            });
            fade.play();
            node.getProperties().put("smm.fade", fade);
        }
    };

    private static final class PendingLaunch {
        final String gameId;
        final String gameName;
        final String platform;
        TimerHandle timeoutHandle;
        boolean clientNotified;

        PendingLaunch(String gameId, String gameName, String platform) {
            this.gameId = gameId;
            this.gameName = gameName;
            this.platform = platform;
        }
    }

    private final LocalizationService i18n;
    private final BooleanSupplier animationsEnabled;
    private final Scheduler scheduler;
    private final Duration launchTimeout;
    private final Duration successHold;
    private final Duration infoHold;
    private final Duration warningHold;
    private final Duration errorHold;
    private final Duration fadeOutDuration;

    private final HBox container;
    private final ProgressIndicator spinner;
    private final StackPane iconHolder;
    private final Label label;
    private final Tooltip tooltip;
    private final javafx.scene.control.Hyperlink action;
    private Runnable actionHandler;

    private final Map<String, PendingLaunch> pendingLaunches = new LinkedHashMap<>();
    private String latestPendingGameId;
    private long sequence;
    private TimerHandle activeHoldTimer;
    private Type currentType = Type.INFO;
    private Supplier<String> currentTextSupplier;
    private boolean disposed;

    public StatusMessageManager(LocalizationService i18n, BooleanSupplier animationsEnabled) {
        this(i18n, animationsEnabled, FX_SCHEDULER,
                DEFAULT_LAUNCH_TIMEOUT, DEFAULT_SUCCESS_HOLD, DEFAULT_INFO_HOLD,
                DEFAULT_WARNING_HOLD, DEFAULT_ERROR_HOLD, DEFAULT_FADE_OUT, true);
    }

    StatusMessageManager(LocalizationService i18n,
                         BooleanSupplier animationsEnabled,
                         Scheduler scheduler,
                         Duration launchTimeout,
                         Duration successHold,
                         Duration infoHold,
                         Duration warningHold,
                         Duration errorHold,
                         Duration fadeOutDuration,
                         boolean createFxControls) {
        this.i18n = Objects.requireNonNull(i18n);
        this.animationsEnabled = animationsEnabled == null ? () -> false : animationsEnabled;
        this.scheduler = Objects.requireNonNull(scheduler);
        this.launchTimeout = launchTimeout;
        this.successHold = successHold;
        this.infoHold = infoHold;
        this.warningHold = warningHold;
        this.errorHold = errorHold;
        this.fadeOutDuration = fadeOutDuration;

        if (createFxControls) {
            this.spinner = new ProgressIndicator();
            this.spinner.getStyleClass().add("status-spinner");
            this.spinner.setMinSize(13, 13);
            this.spinner.setPrefSize(13, 13);
            this.spinner.setMaxSize(13, 13);
            this.spinner.setVisible(false);
            this.spinner.setManaged(false);

            this.iconHolder = new StackPane();
            this.iconHolder.setVisible(false);
            this.iconHolder.setManaged(false);

            this.label = new Label("");
            this.label.getStyleClass().add("muted");
            this.label.setMaxWidth(Double.MAX_VALUE);
            this.tooltip = new Tooltip();
            this.label.setTooltip(this.tooltip);
            HBox.setHgrow(this.label, Priority.ALWAYS);

            this.action = new javafx.scene.control.Hyperlink();
            this.action.setId("status-action");
            this.action.setVisible(false);
            this.action.setManaged(false);
            this.action.setOnAction(e -> { Runnable r = actionHandler; hideAction(); if (r != null) r.run(); });

            this.container = new HBox(7, this.spinner, this.iconHolder, this.label, this.action);
            this.container.getStyleClass().add("status-msg-box");
            this.container.setAlignment(Pos.CENTER_LEFT);
            this.container.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(this.container, Priority.ALWAYS);
        } else {
            this.spinner = null;
            this.iconHolder = null;
            this.label = null;
            this.tooltip = null;
            this.action = null;
            this.container = null;
        }
    }

    public HBox node() {
        return container;
    }

    public void showInfo(String text) {
        show(Type.INFO, () -> Objects.toString(text, ""), null);
    }

    public void showInfo(Supplier<String> textSupplier) {
        show(Type.INFO, textSupplier, null);
    }

    public void showTemporaryInfo(String text) {
        show(Type.INFO, () -> Objects.toString(text, ""), infoHold);
    }

    public void showTemporaryInfo(Supplier<String> textSupplier) {
        show(Type.INFO, textSupplier, infoHold);
    }

    public void showLoading(Supplier<String> textSupplier) {
        show(Type.LOADING, textSupplier, null);
    }

    public void showSuccess(Supplier<String> textSupplier) {
        show(Type.SUCCESS, textSupplier, successHold);
    }

    public void showWarning(Supplier<String> textSupplier) {
        show(Type.WARNING, textSupplier, warningHold);
    }

    public void showError(Supplier<String> textSupplier) {
        show(Type.ERROR, textSupplier, errorHold);
    }

    /** Loading message with one action link (e.g. "Cancel"); any later message removes the link. */
    public void showLoading(Supplier<String> textSupplier, String actionLabel, Runnable onAction) {
        show(Type.LOADING, textSupplier, null);
        if (disposed) return;
        actionHandler = onAction;
        if (action != null) {
            action.setText(actionLabel);
            action.setVisible(true);
            action.setManaged(true);
        }
    }

    /** Direct launch: success comes only from the game itself (the launcher window is not "opened"). */
    public void beginDirectLaunch(Game game, Supplier<String> textSupplier, String actionLabel, Runnable onAction) {
        if (disposed || game == null) return;
        PendingLaunch prior = pendingLaunches.remove(game.id());
        if (prior != null && prior.timeoutHandle != null) prior.timeoutHandle.cancel();
        pendingLaunches.put(game.id(), new PendingLaunch(game.id(), game.name(), ""));
        latestPendingGameId = game.id();
        showLoading(textSupplier, actionLabel, onAction);
    }

    /** Ends a pending launch without a message of its own (the caller shows the outcome). */
    public boolean endLaunch(String gameId) {
        PendingLaunch removed = pendingLaunches.remove(gameId);
        if (removed != null && removed.timeoutHandle != null) removed.timeoutHandle.cancel();
        return removed != null;
    }

    private void hideAction() {
        actionHandler = null;
        if (action != null) {
            action.setVisible(false);
            action.setManaged(false);
        }
    }

    public void show(Type type, Supplier<String> textSupplier, Duration holdDuration) {
        if (disposed) return;
        long mySeq = ++sequence;
        cancelActiveTimers();
        hideAction();

        this.currentType = type == null ? Type.INFO : type;
        this.currentTextSupplier = textSupplier;
        String text = textSupplier == null ? "" : Objects.toString(textSupplier.get(), "");

        applyVisualState(this.currentType, text);

        if (text.isEmpty()) {
            if (container != null) container.setOpacity(1.0);
            return;
        }

        if (container != null) {
            if (animationsEnabled.getAsBoolean()) {
                scheduler.animateFadeIn(container, DEFAULT_FADE_IN, () -> {
                    if (mySeq == sequence && container != null) {
                        container.setOpacity(1.0);
                    }
                });
            } else {
                container.setOpacity(1.0);
            }
        }

        if (holdDuration != null && holdDuration.toMillis() > 0) {
            activeHoldTimer = scheduler.schedule(holdDuration, () -> {
                if (disposed || mySeq != sequence) return;
                if (container != null && animationsEnabled.getAsBoolean() && fadeOutDuration.toMillis() > 0) {
                    scheduler.animateFadeOut(container, fadeOutDuration, () -> {
                        if (!disposed && mySeq == sequence) resetToNeutral();
                    });
                } else {
                    resetToNeutral();
                }
            });
        }
    }

    public void beginLaunch(Game game) {
        if (disposed || game == null) return;
        String gameId = game.id();
        String gameName = game.name();
        String platform = game.platform();

        PendingLaunch prior = pendingLaunches.remove(gameId);
        if (prior != null && prior.timeoutHandle != null) prior.timeoutHandle.cancel();

        PendingLaunch pending = new PendingLaunch(gameId, gameName, platform);
        String manualStepKey = MANUAL_FINAL_STEP.get(gameId);
        Duration timeout = manualStepKey == null ? launchTimeout
                : Duration.millis(Math.max(launchTimeout.toMillis(), MANUAL_FINAL_STEP_TIMEOUT.toMillis()));
        pending.timeoutHandle = scheduler.schedule(timeout, () -> {
            if (disposed) return;
            PendingLaunch removed = pendingLaunches.remove(gameId);
            if (removed == null) return;
            if (pendingLaunches.isEmpty() || gameId.equals(latestPendingGameId)) {
                showTemporaryInfo(() -> i18n.t("launcher.status.waiting"));
            }
        });
        pendingLaunches.put(gameId, pending);
        latestPendingGameId = gameId;

        if (manualStepKey != null) showLoading(() -> i18n.t(manualStepKey, gameName));
        else showLoading(() -> i18n.t("launcher.status.launching", gameName));
    }

    public void failLaunch(String gameId, Supplier<String> errorText) {
        if (disposed) return;
        PendingLaunch removed = pendingLaunches.remove(gameId);
        if (removed != null && removed.timeoutHandle != null) {
            removed.timeoutHandle.cancel();
        }
        showError(errorText);
    }

    public void onMonitorTick(Set<String> runningGameIds, Set<String> runningLauncherPlatforms) {
        if (disposed || pendingLaunches.isEmpty()) return;
        Set<String> games = runningGameIds == null ? Set.of() : runningGameIds;
        Set<String> platforms = runningLauncherPlatforms == null ? Set.of() : runningLauncherPlatforms;

        for (PendingLaunch p : List.copyOf(pendingLaunches.values())) {
            if (games.contains(p.gameId)) {
                pendingLaunches.remove(p.gameId);
                if (p.timeoutHandle != null) p.timeoutHandle.cancel();
                showSuccess(() -> i18n.t("launcher.status.opened", p.gameName));
            } else if (!p.clientNotified && !MANUAL_FINAL_STEP.containsKey(p.gameId)
                    && CLIENT_PLATFORMS.contains(p.platform) && platforms.contains(p.platform)) {
                p.clientNotified = true;
                pendingLaunches.remove(p.gameId);
                if (p.timeoutHandle != null) p.timeoutHandle.cancel();
                String key = "riot:league_of_legends".equals(p.gameId) || "riot:teamfighttactics".equals(p.gameId)
                        ? "launcher.status.lolRiotClient"
                        : "launcher.status.clientOpened";
                showSuccess(() -> i18n.t(key, p.gameName));
            }
        }
    }

    public void refreshLanguage() {
        if (disposed || currentTextSupplier == null) return;
        String updated = Objects.toString(currentTextSupplier.get(), "");
        lastRenderedText = updated;
        if (label != null && !label.getText().isEmpty()) {
            label.setText(updated);
            if (tooltip != null) tooltip.setText(updated);
        }
    }

    public void clear() {
        sequence++;
        cancelActiveTimers();
        resetToNeutral();
    }

    public void dispose() {
        disposed = true;
        sequence++;
        cancelActiveTimers();
        for (PendingLaunch p : pendingLaunches.values()) {
            if (p.timeoutHandle != null) p.timeoutHandle.cancel();
        }
        pendingLaunches.clear();
    }

    private String lastRenderedText = "";
    private boolean lastVisible;

    String currentText() {
        return label != null ? label.getText() : lastRenderedText;
    }

    Type currentType() {
        return currentType;
    }

    boolean isVisible() {
        return lastVisible;
    }

    int pendingLaunchCount() {
        return pendingLaunches.size();
    }

    private void cancelActiveTimers() {
        if (activeHoldTimer != null) {
            activeHoldTimer.cancel();
            activeHoldTimer = null;
        }
        if (container != null) {
            Object fadeObj = container.getProperties().remove("smm.fade");
            if (fadeObj instanceof FadeTransition ft) {
                ft.stop();
            }
        }
    }

    private void resetToNeutral() {
        activeHoldTimer = null;
        hideAction();
        currentType = Type.INFO;
        currentTextSupplier = null;
        lastRenderedText = "";
        lastVisible = false;
        if (container != null) container.setOpacity(1.0);
        if (spinner != null) {
            spinner.setVisible(false);
            spinner.setManaged(false);
        }
        if (iconHolder != null) {
            iconHolder.getChildren().clear();
            iconHolder.setVisible(false);
            iconHolder.setManaged(false);
        }
        if (label != null) {
            label.setText("");
            label.getStyleClass().setAll("label", "muted");
            if (tooltip != null) tooltip.setText("");
        }
    }

    private void applyVisualState(Type type, String text) {
        lastRenderedText = text;
        lastVisible = !text.isEmpty();

        if (label != null) {
            label.setText(text);
            if (tooltip != null) tooltip.setText(text);
            String styleClass = switch (type) {
                case SUCCESS -> "status-text-green";
                case WARNING -> "status-text-yellow";
                case ERROR -> "status-text-red";
                case INFO, LOADING -> "muted";
            };
            label.getStyleClass().setAll("label", styleClass);
        }

        if (spinner != null) {
            boolean loading = type == Type.LOADING && !text.isEmpty();
            spinner.setVisible(loading);
            spinner.setManaged(loading);
        }

        if (iconHolder != null) {
            iconHolder.getChildren().clear();
            iconHolder.getStyleClass().removeAll("status-icon-success", "status-icon-warning", "status-icon-error");
            if (!text.isEmpty() && (type == Type.SUCCESS || type == Type.WARNING || type == Type.ERROR)) {
                Node glyph = Ui.icon(type == Type.SUCCESS ? "check" : "warning");
                glyph.setScaleX(0.8);
                glyph.setScaleY(0.8);
                iconHolder.getChildren().add(glyph);
                iconHolder.getStyleClass().add(switch (type) {
                    case SUCCESS -> "status-icon-success";
                    case WARNING -> "status-icon-warning";
                    default -> "status-icon-error";
                });
                iconHolder.setVisible(true);
                iconHolder.setManaged(true);
            } else {
                iconHolder.setVisible(false);
                iconHolder.setManaged(false);
            }
        }
    }
}
