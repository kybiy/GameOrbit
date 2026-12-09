package br.com.gameorbit;

import br.com.gameorbit.ui.*;
import javafx.animation.TranslateTransition;
import javafx.geometry.*;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.control.skin.ListViewSkin;
import javafx.scene.control.skin.VirtualFlow;
import javafx.scene.layout.*;
import javafx.util.Duration;
import java.io.File;
import java.util.*;
import static br.com.gameorbit.ui.Ui.*;

final class LibraryView extends VBox {
    private final MainWindow app;
    private final Label heading, count = label("", "muted");
    private final TextField search = new TextField();
    private final Button missingArt, scan, grid, list, add;
    private final ComboBox<String> platform = new ComboBox<>();
    private final ComboBox<String> sort = new ComboBox<>();
    /** Installed (default), unavailable, uninstalled or any: the library keeps every game it has seen. */
    private final ComboBox<String> install = new ComboBox<>();
    private final ListView<List<Game>> rows = new ListView<>() {
        @Override protected Skin<?> createDefaultSkin() { return new RowsSkin(this); }
    };

    private static final class RowsSkin extends ListViewSkin<List<Game>> {
        RowsSkin(ListView<List<Game>> rows) { super(rows); }
        VirtualFlow<ListCell<List<Game>>> flow() { return getVirtualFlow(); }
    }
    private final StackPane body = new StackPane();

    private Page section = null;
    private String lastEmpty = "";
    private List<Game> shown = List.of();
    private List<String> lastAnimatedIds = List.of();
    private Set<String> active = Set.of();

    private boolean dealAfterLayout;
    private long tileVersion;
    private long builtVersion = -1;
    private long waveId;
    private double waveLeadDelayMs;
    private boolean pendingWave = true;

    private boolean listMode, updatingFilters;
    private HBox head;
    /** Width of the two text buttons with their labels, measured while they show them (-1: not yet). */
    private double fullButtonsWidth = -1;
    private int columns;
    private double cardWidth;

    LibraryView(MainWindow app) {
        this.app = app;
        getStyleClass().add("page");
        listMode = app.flag("list", false);
        heading = label(app.i18n.t("library.title"), "page-title");
        missingArt = button(app.i18n.t("actions.art.fetchMissing"), "refresh", "quiet", app.actions::fetchMissingCovers);
        scan = tool(app.i18n.t("library.scan.tooltip"), "refresh", app::scan);
        add = button(app.i18n.t("library.add"), "add", "primary", () -> app.actions.add(null));
        head = row(9, heading, spring(), missingArt, scan, add);
        // Narrow windows (or longer translations): the two text buttons become icons before the title is cut.
        head.widthProperty().addListener((o, a, b) -> fitHeader());

        search.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(search, Priority.ALWAYS);
        HBox input = row(6, icon("search"), search);
        input.getStyleClass().add("search-box");
        HBox.setHgrow(input, Priority.ALWAYS);

        grid = tool(app.i18n.t("library.view.grid"), "grid", () -> mode(false));
        list = tool(app.i18n.t("library.view.list"), "list", () -> mode(true));
        HBox switcher = row(1, grid, list);
        switcher.getStyleClass().add("switcher");
        HBox searchRow = row(12, input, switcher);

        populateFilters(0, 0, 0);
        FlowPane filters = new FlowPane(8, 6, platform, install, sort);
        filters.setAlignment(Pos.CENTER_LEFT);

        search.textProperty().addListener((o, a, b) -> {
            if (!updatingFilters && !Objects.equals(a, b)) refresh();
        });
        for (var f : List.of(platform, install, sort)) {
            f.setOnAction(e -> {
                if (!updatingFilters) {
                    pendingWave = true;
                    refresh();
                }
            });
        }

        rows.getStyleClass().add("game-list");
        rows.setFocusTraversable(false);
        rows.setCellFactory(v -> new GameRow());
        body.widthProperty().addListener((o, a, b) -> layoutRows());
        VBox.setVgrow(body, Priority.ALWAYS);
        getChildren().addAll(head, searchRow, filters, count, body);

        setOnDragOver(e -> {
            if (e.getDragboard().hasFiles()) e.acceptTransferModes(TransferMode.COPY);
            e.consume();
        });
        setOnDragDropped(e -> {
            List<File> files = e.getDragboard().getFiles();
            e.setDropCompleted(!files.isEmpty());
            e.consume();
            for (File f : files) app.actions.add(f.toPath());
        });

        applyStaticTexts();
        updateModeButtons();
    }

    private void populateFilters(int platIdx, int installIdx, int sortIdx) {
        updatingFilters = true;
        try {
            platform.getItems().clear();
            platform.getItems().add(app.i18n.t("library.filter.platform.all"));
            for (String p : MainWindow.PLATFORMS) platform.getItems().add(app.i18n.platformName(p));
            platform.getSelectionModel().select(Math.clamp(platIdx, 0, platform.getItems().size() - 1));

            install.getItems().setAll(
                    app.i18n.t("library.filter.install.installed"),
                    app.i18n.t("library.filter.install.unavailable"),
                    app.i18n.t("library.filter.install.notInstalled"),
                    app.i18n.t("library.filter.install.all")
            );
            install.getSelectionModel().select(Math.clamp(installIdx, 0, install.getItems().size() - 1));

            sort.getItems().setAll(
                    app.i18n.t("library.sort.name"),
                    app.i18n.t("library.sort.mostPlayed"),
                    app.i18n.t("library.sort.lastSession"),
                    app.i18n.t("library.sort.recentlyAdded")
            );
            sort.getSelectionModel().select(Math.clamp(sortIdx, 0, sort.getItems().size() - 1));
        } finally {
            updatingFilters = false;
        }
    }

    /** Icon-only header buttons when the title and both labels do not fit; labels again when they do. */
    void fitHeader() {
        if (head == null || head.getWidth() <= 0) return;
        boolean compact = add.getContentDisplay() == ContentDisplay.GRAPHIC_ONLY;
        if (!compact) {
            double measured = missingArt.prefWidth(-1) + add.prefWidth(-1);
            if (measured <= 0) return; // not skinned yet
            fullButtonsWidth = measured;
        }
        if (fullButtonsWidth < 0) return;
        Insets in = head.getInsets();
        double need = heading.prefWidth(-1) + fullButtonsWidth + scan.prefWidth(-1) + head.getSpacing() * 4 + in.getLeft() + in.getRight();
        boolean shouldCompact = need > head.getWidth();
        if (shouldCompact != compact) {
            ContentDisplay d = shouldCompact ? ContentDisplay.GRAPHIC_ONLY : ContentDisplay.LEFT;
            missingArt.setContentDisplay(d);
            add.setContentDisplay(d);
        }
    }

    boolean compactHeader() {
        return add.getContentDisplay() == ContentDisplay.GRAPHIC_ONLY;
    }

    private void applyStaticTexts() {
        search.setPromptText(app.i18n.t("library.search.placeholder"));
        search.setAccessibleText(app.i18n.t("library.search.accessible"));
        // New labels: measure them again with text shown (the language may be longer or shorter).
        missingArt.setContentDisplay(ContentDisplay.LEFT);
        add.setContentDisplay(ContentDisplay.LEFT);
        fullButtonsWidth = -1;
        missingArt.setTooltip(new Tooltip(app.i18n.t("actions.art.fetchMissing")));
        add.setTooltip(new Tooltip(app.i18n.t("library.add")));
        if (head != null) javafx.application.Platform.runLater(() -> {
            head.applyCss();
            fitHeader();
        });
        missingArt.setText(app.i18n.t("actions.art.fetchMissing"));
        scan.setTooltip(new Tooltip(app.i18n.t("library.scan.tooltip")));
        scan.setAccessibleText(app.i18n.t("library.scan.tooltip"));
        add.setText(app.i18n.t("library.add"));
        grid.setTooltip(new Tooltip(app.i18n.t("library.view.grid")));
        grid.setAccessibleText(app.i18n.t("library.view.grid"));
        list.setTooltip(new Tooltip(app.i18n.t("library.view.list")));
        list.setAccessibleText(app.i18n.t("library.view.list"));
        platform.setAccessibleText(app.i18n.t("library.filter.platform.accessible"));
        sort.setAccessibleText(app.i18n.t("library.sort.accessible"));
        install.setAccessibleText(app.i18n.t("library.filter.install.accessible"));
    }

    int shownCount() {
        return shown.size();
    }

    int filterControlCount() {
        return 3; // platform, installation, sort
    }

    long currentWaveId() {
        return waveId;
    }

    void replayEntranceWave(double leadDelayMs) {
        if (shown.isEmpty()) {
            pendingWave = true;
            waveLeadDelayMs = Math.max(0.0, leadDelayMs);
            return;
        }
        startWave(leadDelayMs);
    }

    private void startWave(double leadDelayMs) {
        waveId++;
        waveLeadDelayMs = Math.max(0, leadDelayMs);
        dealAfterLayout = app.flag("animations", true);
        pendingWave = false;
        if (rows.getSkin() instanceof RowsSkin skin) {
            if (!dealAfterLayout) forEachVisibleTile(skin.flow(), CardAnimator::reset);
            skin.flow().requestLayout();
        }
        requestLayout();
    }

    private static void forEachVisibleTile(VirtualFlow<ListCell<List<Game>>> flow,
                                           java.util.function.Consumer<Node> action) {
        var first = flow.getFirstVisibleCell();
        var last = flow.getLastVisibleCell();
        if (first == null || last == null) return;
        for (int i = first.getIndex(); i <= last.getIndex(); i++) {
            var cell = flow.getVisibleCell(i);
            if (cell != null && !cell.isEmpty() && cell.getGraphic() instanceof HBox line)
                line.getChildren().forEach(action);
        }
    }

    @Override protected void layoutChildren() {
        super.layoutChildren();
        if (!dealAfterLayout || rows.getScene() == null || !(rows.getSkin() instanceof RowsSkin skin)) return;
        // A VirtualFlow may lay itself out more than once while its parent is resized.
        // Capture the viewport only after the list has its final size for this layout.
        body.layout();
        rows.layout();
        var flow = skin.flow();
        flow.layout();
        if (flow.getHeight() <= 0) return;
        List<Node> tiles = new ArrayList<>();
        forEachVisibleTile(flow, tiles::add);
        if (tiles.isEmpty()) return;
        dealAfterLayout = false;
        for (int i = 0; i < tiles.size(); i++)
            CardAnimator.animateDeal(tiles.get(i), i, tiles.size(), listMode, -waveLeadDelayMs);
        waveLeadDelayMs = 0;
    }

    void refreshLanguage() {
        int platIdx = platform.getSelectionModel().getSelectedIndex();
        int installIdx = install.getSelectionModel().getSelectedIndex();
        int sortIdx = sort.getSelectionModel().getSelectedIndex();
        populateFilters(platIdx, installIdx, sortIdx);
        applyStaticTexts();
        updateHeading();
        lastEmpty = "";
        tileVersion++;
        shown = List.of();
        refresh();
    }

    private void updateHeading() {
        if (section == null) return;
        heading.setText(switch (section.kind()) {
            case FAVORITES -> app.i18n.t("nav.favorites");
            case RECENT -> app.i18n.t("nav.recent");
            case PLATFORM -> app.i18n.platformName(section.platform());
            default -> app.i18n.t("library.title");
        });
    }

    void open(Page page) {
        if (!page.equals(section)) {
            section = page;
            int idx = page.platform() == null ? -1 : MainWindow.PLATFORMS.indexOf(page.platform());
            updatingFilters = true;
            try {
                platform.getSelectionModel().select(idx >= 0 ? idx + 1 : 0);
                install.getSelectionModel().select(0);
                search.clear();
            } finally {
                updatingFilters = false;
            }
            platform.setDisable(idx >= 0);
        }
        pendingWave = true;
        waveLeadDelayMs = 0.0;
        updateHeading();
        computeColumnMetrics();
        refresh();
    }

    void scanning(boolean value) {
        scan.setDisable(value);
    }

    private void mode(boolean listView) {
        if (listMode == listView) return;
        listMode = listView;
        app.prefer("list", Boolean.toString(listMode));
        updateModeButtons();
        startWave(0);
        computeColumnMetrics();
        rebuild();
    }

    private void updateModeButtons() {
        grid.getStyleClass().remove("selected");
        list.getStyleClass().remove("selected");
        (listMode ? list : grid).getStyleClass().add("selected");
    }

    void refresh() { refresh(true); }

    private void refresh(boolean allowWave) {
        if (section == null) return;
        // Games that are gone and were never played are not shown anywhere (their records stay).
        List<Game> all = app.library.snapshot().stream().filter(app.library::listed).toList();
        List<Game> installedAll = all.stream().filter(g -> app.library.state(g).available()).toList();
        int installIdx = Math.max(0, install.getSelectionModel().getSelectedIndex());
        List<Game> pool = installIdx == 0 ? installedAll : all.stream().filter(g -> switch (installIdx) {
            case 1 -> app.library.state(g) == InstallState.UNAVAILABLE;
            case 2 -> app.library.state(g) == InstallState.NOT_INSTALLED;
            default -> true;
        }).toList();
        Map<String, Long> last = new HashMap<>();
        if (section.kind() == Page.Kind.RECENT || sort.getSelectionModel().getSelectedIndex() == 2)
            app.library.history(null).forEach(s -> last.merge(s.gameId(), s.end(), Math::max));

        int order = section.kind() == Page.Kind.RECENT ? 2 : sort.getSelectionModel().getSelectedIndex();
        sort.setVisible(section.kind() != Page.Kind.RECENT);
        sort.setManaged(sort.isVisible());

        Comparator<Game> byName = Comparator.comparing(Game::name, String.CASE_INSENSITIVE_ORDER);
        Comparator<Game> by = switch (order) {
            case 1 -> Comparator.comparingLong(Game::seconds).reversed();
            case 2 -> Comparator.<Game>comparingLong(g -> last.getOrDefault(g.id(), 0L)).reversed();
            case 3 -> Comparator.<Game>comparingLong(g -> Long.parseLong(app.library.setting("added." + g.id(), "0"))).reversed();
            default -> byName;
        };

        int platIdx = platform.getSelectionModel().getSelectedIndex();
        String canonicalPlatformFilter = platIdx > 0 && platIdx <= MainWindow.PLATFORMS.size()
                ? MainWindow.PLATFORMS.get(platIdx - 1)
                : null;
        String query = search.getText().strip().toLowerCase(Locale.ROOT);

        List<Game> result = pool.stream()
                .filter(g -> g.name().toLowerCase(Locale.ROOT).contains(query))
                .filter(g -> canonicalPlatformFilter == null || g.platform().equals(canonicalPlatformFilter))
                .filter(g -> section.kind() != Page.Kind.FAVORITES || g.favorite())
                .filter(g -> section.kind() != Page.Kind.RECENT || last.containsKey(g.id()))
                .sorted(by.thenComparing(byName))
                .toList();

        var now = app.tracker.sessions().keySet();
        String countKey = result.size() == 1 ? "library.count.one" : "library.count.many";
        count.setText(app.i18n.t(countKey, app.i18n.formatInt(result.size()), platform.getValue()));

        if (result.isEmpty()) {
            String state = installedAll.isEmpty() && installIdx == 0 ? "library" : query.isEmpty() ? emptyState(section) : "filter";
            if (!lastEmpty.equals(state)) {
                body.getChildren().setAll(empty(state));
                lastEmpty = state;
            }
            shown = List.of();
            lastAnimatedIds = List.of();
            dealAfterLayout = false;
            pendingWave = false;
            rows.getItems().clear();
        } else {
            List<String> nextIds = result.stream().map(Game::id).toList();
            boolean idsChanged = !nextIds.equals(lastAnimatedIds);
            boolean same = builtVersion == tileVersion && !idsChanged && shown.size() == result.size();
            for (int i = 0; same && i < shown.size(); i++) {
                Game a = shown.get(i), b = result.get(i);
                same = a == b || a.withSeconds(b.seconds()).equals(b);
            }
            if (pendingWave || (allowWave && idsChanged)) startWave(waveLeadDelayMs);
            lastAnimatedIds = nextIds;
            shown = result;
            active = Set.copyOf(now);
            if (!lastEmpty.isEmpty() || !body.getChildren().contains(rows)) {
                body.getChildren().setAll(rows);
                same = false;
            }
            lastEmpty = "";
            if (!same) rebuild();
            updateVisibleTiles();
        }
    }

    void monitorTick(Set<String> running) {
        boolean sessionChanged = !running.equals(active);
        active = running;
        int order = sort.getSelectionModel().getSelectedIndex();
        if (order == 1 || (sessionChanged && (order == 2 || section.kind() == Page.Kind.RECENT))) refresh(false);
        else updateVisibleTiles();
    }

    private void updateVisibleTiles() {
        if (!(rows.getSkin() instanceof RowsSkin skin)) return;
        forEachVisibleTile(skin.flow(), tile -> ((TileStatus) tile.getUserData()).update());
    }

    void invalidate() {
        tileVersion++;
        builtVersion = tileVersion;
        rows.refresh();
    }

    private boolean computeColumnMetrics() {
        double available = Math.max(180, body.getWidth() - 22);
        int target = Integer.parseInt(app.library.setting("coverSize", "176"));
        int nextColumns = listMode ? 1 : Math.max(1, (int) ((available + 16) / (target + 16)));
        double nextWidth = listMode ? available : Math.min(target, available);
        boolean changed = nextColumns != columns || Math.abs(nextWidth - cardWidth) > 0.5;
        columns = nextColumns;
        cardWidth = nextWidth;
        if (changed) tileVersion++;
        rows.setFixedCellSize(listMode ? 91 : Math.ceil(cardWidth * 1.5) + 66);
        return changed;
    }

    private void layoutRows() {
        if (computeColumnMetrics()) {
            rebuild();
        }
    }

    private void rebuild() {
        if (columns < 1) computeColumnMetrics();
        if (columns < 1 || shown.isEmpty()) return;
        builtVersion = tileVersion;
        List<List<Game>> chunks = new ArrayList<>();
        for (int i = 0; i < shown.size(); i += columns)
            chunks.add(shown.subList(i, Math.min(i + columns, shown.size())));
        rows.getItems().setAll(chunks);
    }

    /** Internal id of the empty-state illustration; never shown to the user. */
    private static String emptyState(Page page) {
        return switch (page.kind()) {
            case FAVORITES -> "favorites";
            case RECENT -> "recent";
            default -> "filter";
        };
    }

    private Node empty(String state) {
        boolean lib = state.equals("library");
        String title = switch (state) {
            case "library" -> app.i18n.t("library.empty.library.title");
            case "favorites" -> app.i18n.t("library.empty.favorites.title");
            case "recent" -> app.i18n.t("library.empty.recent.title");
            default -> app.i18n.t("library.empty.filter.title");
        };
        String desc = switch (state) {
            case "library" -> app.i18n.t("library.empty.library.desc");
            case "favorites" -> app.i18n.t("library.empty.favorites.desc");
            case "recent" -> app.i18n.t("library.empty.recent.desc");
            default -> app.i18n.t("library.empty.filter.desc");
        };
        StackPane illustration = new StackPane();
        for (int i = -1; i <= 1; i++) {
            Poster p = new Poster(i + 1);
            p.setMinSize(66, 92);
            p.setMaxSize(66, 92);
            p.setRotate(i * 14);
            p.setTranslateX(i * 40);
            p.setTranslateY(i == 0 ? -8 : 0);
            illustration.getChildren().add(p);
        }
        illustration.getChildren().get(1).toFront();
        illustration.setPrefHeight(114);
        Label sub = label(desc, "muted");
        sub.setWrapText(true);
        sub.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);
        VBox panel = new VBox(10, illustration, label(title, "section-title"), sub);
        panel.setAlignment(Pos.CENTER);
        panel.getStyleClass().add("empty-panel");
        if (lib) panel.getChildren().add(button(app.i18n.t("library.add"), "add", "primary", () -> app.actions.add(null)));
        return panel;
    }

    private final class GameRow extends ListCell<List<Game>> {
        private long version = -1;
        @Override protected boolean isItemChanged(List<Game> oldItem, List<Game> newItem) {
            return version != tileVersion || super.isItemChanged(oldItem, newItem);
        }
        @Override
        protected void updateItem(List<Game> games, boolean empty) {
            var previous = getItem();
            super.updateItem(games, empty);
            if (!empty && getGraphic() != null && version == tileVersion && Objects.equals(previous, games)) {
                for (Node tile : ((HBox) getGraphic()).getChildren()) ((TileStatus) tile.getUserData()).update();
                return;
            }
            if (getGraphic() instanceof HBox old) old.getChildren().forEach(CardAnimator::cancel);
            version = tileVersion;
            setText(null);
            if (empty || games == null) {
                setGraphic(null);
                return;
            }
            HBox line = row(16);
            line.setPadding(new Insets(3, 0, 12, 0));

            for (Game game : games) line.getChildren().add(entry(game));
            setGraphic(line);
        }
    }

    private Node entry(Game g) {
        Poster art = new Poster(g, Artwork.Kind.COVER, app.library.setting("cover." + g.id(), ""), app.art);
        StackPane frame = new StackPane(art);
        double w = listMode ? 46 : cardWidth, h = listMode ? 62 : w * 1.5;
        frame.setMinSize(w, h);
        frame.setPrefSize(w, h);
        frame.setMaxSize(w, h);

        Label name = label(g.name(), "game-title");
        name.setMaxWidth(listMode ? Double.MAX_VALUE : w);
        String platformText = app.i18n.platformName(g.platform());
        Label meta = label("", "muted");
        VBox caption = new VBox(3, name, meta);

        Label status = label("", listMode ? "muted" : "running-badge");
        if (g.favorite() && !listMode) {
            Label heart = label("♥", "cover-heart");
            heart.setAccessibleText(app.i18n.t("a11y.favorite"));
            StackPane.setAlignment(heart, Pos.TOP_RIGHT);
            StackPane.setMargin(heart, new Insets(8));
            frame.getChildren().add(heart);
        }
        if (!listMode) {
            Label badge = status;
            StackPane.setAlignment(badge, Pos.BOTTOM_LEFT);
            StackPane.setMargin(badge, new Insets(8));
            frame.getChildren().add(badge);
        }
        Button play = button(app.i18n.t("library.tile.play"), "play", "cover-play", () -> app.actions.launch(g));
        play.setVisible(false);
        play.setManaged(false);


        Region tile;
        if (listMode) {
            HBox r = row(14, frame, caption, spring(), status);
            if (g.favorite()) {
                Label heart = label("♥", "accent-text");
                heart.setAccessibleText(app.i18n.t("a11y.favorite"));
                r.getChildren().add(heart);
            }
            r.setPrefWidth(cardWidth);
            r.getStyleClass().add("game-row");
            tile = r;
        } else {
            frame.getChildren().add(play);
            play.setManaged(true);
            VBox v = new VBox(8, frame, caption);
            v.setPrefWidth(w);
            v.setMaxWidth(w);
            tile = v;
        }

        TileStatus live = new TileStatus(g.id(), meta, status, play, listMode, platformText);
        live.frame = frame;
        live.tile = tile;
        live.accessible = g.name() + " · " + platformText + (g.favorite() ? " · " + app.i18n.t("a11y.favorite") : "");
        tile.setUserData(live);
        tile.getStyleClass().add("game-tile");
        tile.setFocusTraversable(true);
        tile.setAccessibleRole(javafx.scene.AccessibleRole.BUTTON);
        live.update();
        tile.setAccessibleHelp(app.i18n.t("a11y.tile.help"));
        tile.setOnKeyPressed(e -> {
            if (e.getTarget()==tile && (e.getCode()==KeyCode.ENTER || e.getCode()==KeyCode.SPACE)) {
                app.details(app.library.get(g.id()));
                e.consume();
            }
        });
        tile.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY) {
                app.details(app.library.get(g.id()));
                e.consume();
            }
        });
        tile.setOnContextMenuRequested(e -> app.actions.menu(app.library.get(g.id())).show(tile, e.getScreenX(), e.getScreenY()));
        TranslateTransition hover = new TranslateTransition(Duration.millis(170), frame);
        play.visibleProperty().bind(tile.hoverProperty().or(tile.focusedProperty()).or(play.focusedProperty()).and(play.disabledProperty().not()).and(new javafx.beans.property.SimpleBooleanProperty(!listMode)));
        tile.hoverProperty().addListener((o, old, on) -> {
            if (!listMode && app.flag("animations", true)) {
                hover.stop();
                hover.setToY(on ? -3 : 0);
                hover.play();
            }
        });
        return tile;
    }
    private final class TileStatus {
        final String id, platform;
        final Label time, status;
        final Button play;
        final boolean list;
        long minute = -1;
        Boolean running;
        InstallState shownState;
        Node frame, tile;
        String accessible = "";

        TileStatus(String id, Label time, Label status, Button play, boolean list, String platform) {
            this.id = id;
            this.time = time;
            this.status = status;
            this.play = play;
            this.list = list;
            this.platform = platform;
        }

        void update() {
            Game game = app.library.get(id);
            if (game == null) return;
            long currentMinute = game.seconds() / 60;
            if (currentMinute != minute) {
                minute = currentMinute;
                time.setText(platform + (minute == 0 ? "" : "   ·   " + app.i18n.formatDurationShort(game.seconds())));
            }
            boolean now = active.contains(id);
            InstallState state = app.library.state(game);
            if (running != null && now == running && state == shownState) return;
            running = now;
            shownState = state;
            // A confirmed unavailable or removed installation is never offered as playable.
            play.setDisable(now || !state.available());
            if (frame != null) frame.setOpacity(state.available() || now ? 1.0 : 0.55);
            String stateKey = switch (state) {
                case UNAVAILABLE -> "library.tile.unavailable";
                case NOT_INSTALLED -> "library.tile.notInstalled";
                case UNKNOWN -> "library.tile.unverified";
                case INSTALLED -> "library.tile.installed";
            };
            String tip = switch (state) {
                case UNAVAILABLE -> app.i18n.t("library.tile.unavailable.tip");
                case UNKNOWN -> app.i18n.t("library.tile.unverified.tip");
                default -> null;
            };
            status.setTooltip(now || tip == null ? null : new Tooltip(tip));
            if (list) {
                status.setText(app.i18n.t(now ? "library.tile.running" : stateKey));
                status.getStyleClass().setAll("label", now ? "live" : "muted");
            } else {
                boolean badge = now || state != InstallState.INSTALLED;
                status.setText(app.i18n.t(now ? "library.tile.playing" : stateKey));
                status.getStyleClass().setAll("label", now || !badge ? "running-badge" : "state-badge");
                status.setManaged(badge);
                status.setVisible(badge);
            }
            if (tile != null) tile.setAccessibleText(accessible
                    + (state == InstallState.INSTALLED || now ? "" : " · " + app.i18n.t(stateKey)));
        }
    }
}
