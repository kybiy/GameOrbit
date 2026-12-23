package br.com.gameorbit;

import br.com.gameorbit.ui.*;
import javafx.animation.FadeTransition;
import javafx.geometry.*;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.Duration;
import java.time.*;
import java.util.*;
import static br.com.gameorbit.ui.Ui.*;

/**
 * Statistics page (no game) or a game's details. The Statistics page shows one {@link StatsPeriod}
 * at a time (persisted in the {@value StatsPeriod#SETTING} setting) computed by {@link PlayStats}.
 * Its containers are built once; an update only replaces their contents, reuses the game cards (and
 * their loaded images) and is skipped when nothing visible changed.
 */
final class ActivityView extends ScrollPane {
    private final MainWindow app;
    private final String id;
    private final ZoneId zone;
    private final VBox content = new VBox(18), data = new VBox(17);
    private final Label state = label("", "muted");
    private Button play;
    private Label liveDuration;
    private long updatedMinute;

    // Statistics page
    private StatsPeriod period;
    private final Map<StatsPeriod, ToggleButton> periodButtons = new EnumMap<>(StatsPeriod.class);
    private final FlowPane metrics = new FlowPane(10, 10);
    private final VBox charts = new VBox(17);
    private final VBox ranking = new VBox(10);
    private final VBox platforms = new VBox(12);
    private final Map<String, ActivityCard> cards = new HashMap<>();
    private PlayStats stats;
    private String rendered = "";

    ActivityView(MainWindow app, Game selected) {
        this.app = app;
        this.id = selected == null ? null : selected.id();
        this.zone = app.clock.getZone();
        setFitToWidth(true);
        setHbarPolicy(ScrollBarPolicy.NEVER);
        getStyleClass().add("activity-scroll");
        content.getStyleClass().add("page");
        setContent(content);

        if (selected != null) {
            Button back = button(app.i18n.t("activity.back"), "back", "quiet", app::back);
            content.getChildren().add(back);
            Poster banner = new Poster(selected, Artwork.Kind.BANNER, app.library.setting("banner." + id, ""), app.art);
            banner.setPrefHeight(210);
            banner.setMinHeight(140);
            banner.setMaxWidth(Double.MAX_VALUE);
            Label name = label(app.library.title(selected), "page-title");
            name.setWrapText(true);
            name.setId("details-title");
            var fav = tool(app.i18n.t(selected.favorite() ? "activity.fav.remove" : "activity.fav.add"), "heart", () -> app.actions.favorite(selected));
            if (selected.favorite()) fav.getStyleClass().add("selected");
            var options = new MenuButton("");
            options.setGraphic(icon("more"));
            options.setAccessibleText(app.i18n.t("activity.options.accessible"));
            options.getItems().setAll(app.actions.menu(selected).getItems());
            play = button(app.i18n.t("activity.play"), "play", "primary", () -> app.actions.launch(selected));
            content.getChildren().addAll(banner, name, row(8, state, spring(), fav, options, play));
            // Beta 6: details the user typed (genre, developer, publisher, year, description) and the collections.
            GameMetadata meta = app.library.metadata(selected.id());
            List<String> facts = new ArrayList<>();
            if (!app.library.title(selected).equals(selected.name())) facts.add(app.i18n.t("details.detectedAs", selected.name()));
            if (!meta.genre().isEmpty()) facts.add(meta.genre());
            if (!meta.developer().isEmpty()) facts.add(meta.developer());
            if (!meta.publisher().isEmpty() && !meta.publisher().equals(meta.developer())) facts.add(meta.publisher());
            if (meta.releaseYear() > 0) facts.add(Integer.toString(meta.releaseYear()));
            List<String> in = app.library.collectionsOf(selected.id()).stream().map(app.library::collection)
                    .filter(java.util.Objects::nonNull).map(GameCollection::name).toList();
            if (!in.isEmpty()) facts.add(app.i18n.t("details.inCollections", String.join(", ", in)));
            if (!facts.isEmpty()) {
                Label line = label(String.join("  ·  ", facts), "muted");
                line.setWrapText(true);
                line.setId("details-facts");
                content.getChildren().add(line);
            }
            if (!meta.description().isEmpty()) {
                Label desc = label(meta.description(), "game-description");
                desc.setWrapText(true);
                content.getChildren().add(desc);
            }
            content.getChildren().add(data);
        } else {
            period = StatsPeriod.fromCode(app.library.setting(StatsPeriod.SETTING, StatsPeriod.ALL_TIME.code));
            content.getChildren().addAll(label(app.i18n.t("activity.title"), "page-title"), periodSelector());
            VBox rankingPanel = panel(app.i18n.t("activity.ranking.title"));
            rankingPanel.getChildren().add(ranking);
            VBox platformPanel = panel(app.i18n.t("activity.platforms.title"));
            platformPanel.getChildren().add(platforms);
            data.getChildren().addAll(metrics, rankingPanel, charts, platformPanel);
            content.getChildren().add(data);
        }
        update();
    }

    private Instant start(LocalDate day) {
        return day.atStartOfDay(zone).toInstant();
    }

    StatsPeriod period() {
        return period;
    }

    /** Segmented selector; one option is always selected, keyboard: Tab to a button, Space/Enter to choose. */
    private Node periodSelector() {
        ToggleGroup group = new ToggleGroup();
        HBox segments = new HBox();
        segments.getStyleClass().add("segmented");
        for (StatsPeriod p : StatsPeriod.values()) {
            ToggleButton b = new ToggleButton(app.i18n.t(p.labelKey()));
            b.setToggleGroup(group);
            b.getStyleClass().add("segment");
            b.setUserData(p);
            b.setMinWidth(Region.USE_PREF_SIZE);
            b.setAccessibleText(app.i18n.t("stats.period.accessible", app.i18n.t(p.labelKey())));
            periodButtons.put(p, b);
            segments.getChildren().add(b);
        }
        periodButtons.get(period).setSelected(true);
        group.selectedToggleProperty().addListener((o, old, now) -> {
            if (now == null) {
                old.setSelected(true); // clicking the selected option keeps it selected
                return;
            }
            selectPeriod((StatsPeriod) now.getUserData());
        });
        ScrollPane strip = new ScrollPane(segments);
        strip.getStyleClass().add("segmented-strip");
        strip.setFitToHeight(true);
        strip.setVbarPolicy(ScrollBarPolicy.NEVER);
        strip.setHbarPolicy(ScrollBarPolicy.AS_NEEDED);
        strip.setFocusTraversable(false);
        strip.setMinHeight(Region.USE_PREF_SIZE);
        return strip;
    }

    /** Changes the period: persists it (kept across pages and restarts) and refreshes the page. */
    void selectPeriod(StatsPeriod next) {
        if (next == null || next == period) return;
        period = next;
        ToggleButton b = periodButtons.get(next);
        if (b != null && !b.isSelected()) b.setSelected(true);
        app.prefer(StatsPeriod.SETTING, next.code);
        update();
        if (app.flag("animations", true)) {
            FadeTransition fade = new FadeTransition(Duration.millis(160), data);
            fade.setFromValue(0.55);
            fade.setToValue(1);
            fade.play();
        }
    }

    void tick(boolean changed) {
        if (changed || System.currentTimeMillis() / 60_000 != updatedMinute) {
            update();
            return;
        }
        if (liveDuration != null) {
            Long seconds = app.tracker.sessions().get(id);
            liveDuration.setText(seconds == null ? "—" : app.i18n.formatDurationClock(seconds));
        }
    }

    void update() {
        updatedMinute = System.currentTimeMillis() / 60_000;
        if (id == null) updateStatistics();
        else updateDetails();
    }

    PlayStats stats() {
        return stats;
    }

    Collection<ActivityCard> visibleCards() {
        return ranking.getChildren().stream().filter(n -> n instanceof ActivityCard).map(n -> (ActivityCard) n).toList();
    }

    // ---------------------------------------------------------------- Statistics page

    private void updateStatistics() {
        List<Game> catalog = app.library.snapshot();
        stats = PlayStats.compute(period, app.library.history(null), catalog, ZonedDateTime.now(app.clock));
        String signature = signature(stats, catalog);
        if (signature.equals(rendered)) return; // minute tick without visible change
        rendered = signature;
        double pos = getVvalue();

        boolean all = period == StatsPeriod.ALL_TIME;
        metrics.getChildren().setAll(
                metric(app.i18n.t("stats.metric.playtime"), app.i18n.formatDurationShort(stats.total)),
                metric(app.i18n.t("stats.metric.gamesPlayed"), app.i18n.formatInt(stats.games.size())),
                metric(app.i18n.t("activity.metric.sessions"), app.i18n.formatInt(stats.sessions)),
                metric(app.i18n.t("activity.metric.longestSession"), app.i18n.formatDurationShort(stats.longestSession)),
                metric(app.i18n.t("activity.metric.installed"), app.i18n.formatInt(catalog.stream().filter(g -> app.library.state(g).available()).count()))
        );

        List<Node> rows = new ArrayList<>();
        List<PlayStats.GameStat> top = stats.games.stream().limit(10).toList();
        long max = top.isEmpty() ? 0 : top.getFirst().seconds();
        for (PlayStats.GameStat s : top) {
            ActivityCard card = cards.computeIfAbsent(s.game().id(), k -> new ActivityCard(app, s.game()));
            card.update(s, max, period);
            rows.add(card);
        }
        if (rows.isEmpty()) rows.add(label(app.i18n.t(all ? "activity.noPlaytime" : "stats.empty"), "muted"));
        ranking.getChildren().setAll(rows);

        List<Node> chartNodes = new ArrayList<>();
        if (all) {
            chartNodes.add(chart(app.i18n.t("activity.chart.last7"), bucketLabels(), bucketTips(), bucketValues()));
            chartNodes.add(label(app.i18n.t("activity.chart.overlapNote"), "muted"));
            LocalDate today = stats.now.toLocalDate();
            long[] months = new long[6];
            String[] names = new String[6];
            for (int i = 0; i < 6; i++) {
                LocalDate m = today.withDayOfMonth(1).minusMonths(5 - i);
                months[i] = stats.between(m, m.plusMonths(1));
                names[i] = app.i18n.formatMonthShort(m);
            }
            chartNodes.add(chart(app.i18n.t("activity.chart.monthly"), names, names, months));
            chartNodes.add(calendar(today));
            if (stats.undated > 0)
                chartNodes.add(label(app.i18n.t("stats.undated", app.i18n.formatDurationShort(stats.undated)), "muted"));
        } else {
            chartNodes.add(chart(app.i18n.t("stats.chart.period", app.i18n.t(period.labelKey())), bucketLabels(), bucketTips(), bucketValues()));
            chartNodes.add(label(app.i18n.t("activity.chart.overlapNote"), "muted"));
        }
        for (Node n : chartNodes) if (n instanceof Label l) l.setWrapText(true);
        charts.getChildren().setAll(chartNodes);

        List<Node> platformRows = new ArrayList<>();
        Map<String, Long> byName = new TreeMap<>();
        stats.platforms.forEach((p, n) -> byName.merge(app.i18n.platformName(p), n, Long::sum));
        byName.forEach((p, n) -> platformRows.add(row(8, label(p, "game-title"), spring(), label(app.i18n.formatDurationShort(n), "muted"))));
        if (platformRows.isEmpty()) platformRows.add(label(app.i18n.t(all ? "activity.noPlaytime" : "stats.empty"), "muted"));
        platforms.getChildren().setAll(platformRows);
        setVvalue(pos);
    }

    /** Everything the page shows, so a minute tick that changes nothing does not touch the scene graph. */
    private String signature(PlayStats s, List<Game> catalog) {
        StringBuilder b = new StringBuilder(256).append(s.period).append('|').append(s.now.toLocalDate()).append('|')
                .append(s.total / 60).append('|').append(s.sessions).append('|').append(s.longestSession / 60).append('|')
                .append(catalog.stream().filter(g -> app.library.state(g).available()).count()).append('|').append(app.i18n.preference());
        for (PlayStats.GameStat g : s.games.stream().limit(10).toList())
            b.append('|').append(g.game().id()).append(':').append(g.seconds() / 60).append(':').append(g.game().seconds() / 60)
                    .append(':').append(g.lastActivity() / 86_400).append(':').append(g.game().name());
        for (PlayStats.Bucket k : s.buckets) b.append('|').append(k.seconds() / 60);
        if (s.period == StatsPeriod.ALL_TIME) b.append('|').append(s.between(s.now.toLocalDate().minusMonths(6), s.now.toLocalDate().plusDays(1)) / 60);
        return b.toString();
    }

    private long[] bucketValues() {
        return stats.buckets.stream().mapToLong(PlayStats.Bucket::seconds).toArray();
    }

    /** Bar labels: 3-hour blocks for today, weekdays up to a week, day numbers beyond (every 5th day in a month). */
    private String[] bucketLabels() {
        List<PlayStats.Bucket> b = stats.buckets;
        String[] labels = new String[b.size()];
        for (int i = 0; i < labels.length; i++) {
            LocalDateTime start = b.get(i).start();
            if (period == StatsPeriod.TODAY) labels[i] = String.format("%02dh", start.getHour());
            else if (b.size() <= 7) labels[i] = app.i18n.formatWeekdayShort(start.toLocalDate());
            else if (b.size() <= 14 || start.getDayOfMonth() == 1 || start.getDayOfMonth() % 5 == 0 || i == labels.length - 1)
                labels[i] = Integer.toString(start.getDayOfMonth());
            else labels[i] = " ";
        }
        return labels;
    }

    private String[] bucketTips() {
        List<PlayStats.Bucket> b = stats.buckets;
        String[] tips = new String[b.size()];
        for (int i = 0; i < tips.length; i++) {
            PlayStats.Bucket k = b.get(i);
            tips[i] = period == StatsPeriod.TODAY
                    ? app.i18n.formatTime(k.from()) + " – " + app.i18n.formatTime(k.to())
                    : app.i18n.formatDate(k.from());
        }
        return tips;
    }

    private VBox calendar(LocalDate today) {
        VBox box = panel(app.i18n.t("activity.calendar.title"));
        GridPane grid = new GridPane();
        grid.setHgap(4);
        grid.setVgap(4);
        LocalDate first = today.with(DayOfWeek.MONDAY).minusWeeks(15);
        long seconds = 0;
        int days = 0;
        for (LocalDate d = first; !d.isAfter(today); d = d.plusDays(1)) {
            long n = stats.between(d, d.plusDays(1));
            seconds += n;
            Region square = new Region();
            square.setPrefSize(13, 13);
            square.getStyleClass().add(n == 0 ? "calendar-off" : "calendar-on");
            if (n > 0) square.setOpacity(Math.min(1, 0.45 + n / 14400.0));
            Tooltip.install(square, new Tooltip(app.i18n.formatDate(start(d)) + " · " + app.i18n.formatDurationClock(n)));
            grid.add(square, days / 7, days % 7);
            days++;
        }
        box.getChildren().addAll(grid, label(app.i18n.t("activity.calendar.dailyAvg", app.i18n.formatDurationShort(seconds / days)), "muted"));
        return box;
    }

    // ---------------------------------------------------------------- Game details

    private void updateDetails() {
        double pos = getVvalue();
        data.getChildren().clear();
        LocalDate today = LocalDate.now(app.clock);
        List<Session> sessions = app.library.history(id);
        Instant tomorrow = start(today.plusDays(1));
        Activity activity = new Activity(sessions, false);
        FlowPane metrics = new FlowPane(10, 10);

        Game g = app.library.get(id);
        if (g == null) return;
        var active = app.tracker.sessions();
        boolean live = active.containsKey(id);
        InstallState install = app.library.state(g);
        String stateText = app.i18n.t(live ? "library.tile.running" : switch (install) {
            case INSTALLED -> "library.tile.installed";
            case UNAVAILABLE -> "library.tile.unavailable";
            case UNKNOWN -> "library.tile.unverified";
            case NOT_INSTALLED -> "library.tile.notInstalled";
        });
        state.setText(app.i18n.platformName(g.platform()) + "   ·   " + stateText);
        state.getStyleClass().setAll("label", live ? "live" : "muted");
        play.setText(app.i18n.t(live ? "activity.playingNow" : "activity.play"));
        play.setDisable(live || !install.available());
        liveDuration = label(live ? app.i18n.formatDurationClock(active.get(id)) : "—", "metric-value");
        metrics.getChildren().addAll(
                metric(app.i18n.t("activity.metric.totalTime"), app.i18n.formatDurationShort(g.seconds())),
                metric(app.i18n.t("activity.metric.currentSession"), liveDuration),
                metric(app.i18n.t("activity.metric.last7"), app.i18n.formatDurationShort(activity.between(start(today.minusDays(6)), tomorrow))),
                metric(app.i18n.t("activity.metric.last30"), app.i18n.formatDurationShort(activity.between(start(today.minusDays(29)), tomorrow))),
                metric(app.i18n.t("activity.metric.lastSession"), sessions.isEmpty() ? "—" : app.i18n.formatDate(Instant.ofEpochSecond(sessions.getFirst().start()))),
                metric(app.i18n.t("activity.metric.sessions"), app.i18n.formatInt(sessions.size()))
        );
        data.getChildren().add(metrics);

        long[] values = new long[7];
        String[] labels = new String[7];
        for (int i = 0; i < 7; i++) {
            LocalDate day = today.minusDays(6 - i);
            labels[i] = app.i18n.formatWeekdayShort(day);
            values[i] = activity.between(start(day), start(day.plusDays(1)));
        }
        data.getChildren().add(chart(app.i18n.t("activity.chart.last7"), labels, labels, values));

        VBox history = panel(app.i18n.t("activity.history.title"));
        if (sessions.isEmpty()) {
            history.getChildren().add(label(app.i18n.t("activity.history.empty"), "muted"));
        } else {
            var historyRows = new ListView<Session>();
            historyRows.getItems().setAll(sessions);
            historyRows.setFixedCellSize(36);
            historyRows.setPrefHeight(Math.min(7, sessions.size()) * 36 + 4);
            historyRows.setCellFactory(v -> new ListCell<>() {
                @Override
                protected void updateItem(Session s, boolean empty) {
                    super.updateItem(s, empty);
                    if (empty || s == null) {
                        setText(null);
                        return;
                    }
                    Instant a = Instant.ofEpochSecond(s.start()), b = Instant.ofEpochSecond(s.end());
                    boolean current = s == sessions.getFirst() && app.tracker.sessions().containsKey(id);
                    String end = current ? app.i18n.t("common.now")
                            : (LocalDate.ofInstant(a, zone).equals(LocalDate.ofInstant(b, zone)) ? "" : app.i18n.formatDate(b) + " ")
                                    + app.i18n.formatTime(b);
                    setText(app.i18n.formatDate(a) + "     " + app.i18n.formatTime(a) + " – " + end
                            + "     ·     " + app.i18n.formatDurationShort(s.seconds()));
                }
            });
            history.getChildren().add(historyRows);
        }
        data.getChildren().add(history);
        setVvalue(pos);
    }

    // ---------------------------------------------------------------- Shared pieces

    private static VBox panel(String title) {
        VBox box = new VBox(12, label(title, "section-title"));
        box.getStyleClass().add("panel");
        return box;
    }

    private static Node metric(String name, String value) {
        return metric(name, label(value, "metric-value"));
    }

    private static Node metric(String name, Label value) {
        VBox box = new VBox(6, label(name, "muted"), value);
        box.getStyleClass().add("metric");
        return box;
    }

    private Node chart(String title, String[] labels, String[] tips, long[] values) {
        VBox box = panel(title);
        HBox bars = new HBox(values.length > 14 ? 3 : 8);
        bars.setAlignment(Pos.BOTTOM_CENTER);
        long max = Arrays.stream(values).max().orElse(0);
        for (int i = 0; i < values.length; i++) {
            Region bar = new Region();
            bar.getStyleClass().add(i == values.length - 1 ? "bar-last" : "bar");
            bar.setMaxWidth(44);
            bar.setPrefHeight(values[i] == 0 ? 2 : Math.max(3, 94.0 * values[i] / max));
            VBox col = new VBox(6, bar, label(labels[i], "muted"));
            col.setPrefWidth(1);
            col.setPrefHeight(119);
            col.setAlignment(Pos.BOTTOM_CENTER);
            HBox.setHgrow(col, Priority.ALWAYS);
            Tooltip.install(col, new Tooltip(tips[i] + " · " + app.i18n.formatDurationClock(values[i])));
            bars.getChildren().add(col);
        }
        box.getChildren().add(bars);
        return box;
    }
}
