package br.com.gameorbit;

import br.com.gameorbit.ui.ActivityArt;
import javafx.geometry.Pos;
import javafx.scene.AccessibleRole;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.*;
import java.time.Instant;
import static br.com.gameorbit.ui.Ui.label;

/**
 * Horizontal "recent activity" card of the Statistics page: horizontal image, name, platform,
 * time in the period, accumulated total, last activity and a bar relative to the most played game
 * of the period. Cards are reused across period changes and minute updates; only their texts change.
 */
final class ActivityCard extends HBox {
    static final double ART_WIDTH = 184, ART_HEIGHT = 86;

    final String gameId;
    final ActivityArt art;
    private final MainWindow app;
    private final Label name = label("", "game-title");
    private final Label meta = label("", "muted");
    private final Label period = label("", "activity-card-time");
    private final Label total = label("", "muted");
    private final ProgressBar share = new ProgressBar(0);

    ActivityCard(MainWindow app, Game game) {
        super(14);
        this.app = app;
        this.gameId = game.id();
        getStyleClass().add("activity-card");
        setAlignment(Pos.CENTER_LEFT);
        art = new ActivityArt(game, app.library.setting("banner." + game.id(), ""),
                app.library.setting("cover." + game.id(), ""), app.art);
        art.setPrefSize(ART_WIDTH, ART_HEIGHT);
        art.setMinSize(112, ART_HEIGHT * 112 / ART_WIDTH);
        art.setMaxSize(ART_WIDTH, ART_HEIGHT);
        HBox.setHgrow(art, Priority.SOMETIMES);

        name.setMinWidth(0);
        meta.setMinWidth(0);
        share.getStyleClass().add("activity-share");
        share.setMaxWidth(Double.MAX_VALUE);
        share.setFocusTraversable(false);
        VBox info = new VBox(5, name, meta, share);
        info.setAlignment(Pos.CENTER_LEFT);
        info.setMinWidth(0);
        HBox.setHgrow(info, Priority.ALWAYS);

        period.setMinWidth(Region.USE_PREF_SIZE);
        total.setMinWidth(Region.USE_PREF_SIZE);
        total.managedProperty().bind(total.visibleProperty());
        VBox times = new VBox(4, period, total);
        times.setAlignment(Pos.CENTER_RIGHT);
        times.setMinWidth(Region.USE_PREF_SIZE);
        getChildren().addAll(art, info, times);

        setFocusTraversable(true);
        setAccessibleRole(AccessibleRole.BUTTON);
        setAccessibleHelp(app.i18n.t("stats.card.help"));
        setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY) open();
        });
        setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER || e.getCode() == KeyCode.SPACE) {
                e.consume();
                open();
            }
        });
    }

    private void open() {
        Game g = app.library.get(gameId);
        if (g != null) app.details(g);
    }

    void update(PlayStats.GameStat stat, long max, StatsPeriod selected) {
        Game g = stat.game();
        String platform = app.i18n.platformName(g.platform());
        String last = stat.lastActivity() > 0
                ? app.i18n.t("stats.card.lastActivity", app.i18n.formatDate(Instant.ofEpochSecond(stat.lastActivity())))
                : app.i18n.t("stats.card.noDate");
        String periodTime = app.i18n.formatDurationShort(stat.seconds());
        name.setText(g.name());
        meta.setText(platform + "  ·  " + last);
        period.setText(periodTime);
        boolean all = selected == StatsPeriod.ALL_TIME;
        // The accumulated total is secondary information; in the full history it equals the main value.
        total.setText(app.i18n.t("stats.card.total", app.i18n.formatDurationShort(g.seconds())));
        total.setVisible(!all);
        share.setProgress(max <= 0 ? 0 : Math.min(1, (double) stat.seconds() / max));
        setAccessibleText(g.name() + " · " + platform + " · "
                + app.i18n.t(all ? "stats.card.onRecord" : "stats.card.inPeriod", periodTime));
    }

    String periodText() {
        return period.getText();
    }

    double shareValue() {
        return share.getProgress();
    }
}
