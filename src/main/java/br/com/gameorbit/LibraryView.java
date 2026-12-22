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

    // ---- Beta 6: selection, collection pages and undo ----
    /** Selected game ids (Ctrl+click, Shift+click, Ctrl+Space); the order of selection. */
    private final Set<String> selected = new LinkedHashSet<>();
    private String anchorId;
    private final Label selectionCount = label("", "setting-name");
    private final HBox selectionBar;
    private final Label undoText = label("", "muted");
    private final HBox undoBar;
    private Runnable undoAction;
    private final javafx.animation.PauseTransition undoTimer = new javafx.animation.PauseTransition(Duration.seconds(10));
    private final Button rulesButton;

    LibraryView(MainWindow app) {
        this.app = app;
        getStyleClass().add("page");
        listMode = app.flag("list", false);
        heading = label(app.i18n.t("library.title"), "page-title");
        missingArt = button(app.i18n.t("actions.art.fetchMissing"), "refresh", "quiet", app.actions::fetchMissingCovers);
        scan = tool(app.i18n.t("library.scan.tooltip"), "refresh", app::scan);
        add = button(app.i18n.t("library.add"), "add", "primary", () -> app.actions.add(null));
        rulesButton = button(app.i18n.t("collections.menu.rules"), "filter", "quiet", () -> {
            GameCollection k = currentCollection();
            if (k != null && k.smart()) SmartRulesDialog.edit(app, k);
        });
        rulesButton.setId("collection-rules");
        rulesButton.setVisible(false);
        rulesButton.setManaged(false);
        head = row(9, heading, spring(), rulesButton, missingArt, scan, add);

        Button addSelection = button(app.i18n.t("collections.addTo"), "add", "quiet", null);
        addSelection.setId("selection-add");
        addSelection.setOnAction(e -> {
            Menu m = app.collections.addMenu(List.copyOf(selected));
            ContextMenu cm = new ContextMenu(m.getItems().toArray(MenuItem[]::new));
            cm.show(addSelection, javafx.geometry.Side.BOTTOM, 0, 0);
        });
        Button removeSelection = button(app.i18n.t("collections.removeFrom"), null, "quiet", () -> removeFromCollection(List.copyOf(selected)));
        removeSelection.setId("selection-remove");
        Button clearSelection = button(app.i18n.t("collections.selection.clear"), null, "quiet", this::clearSelection);
        selectionBar = row(8, selectionCount, spring(), addSelection, removeSelection, clearSelection);
        selectionBar.getStyleClass().add("selection-bar");
        selectionBar.setId("selection-bar");
        Button undo = button(app.i18n.t("collections.undo"), null, "quiet", () -> {
            Runnable a = undoAction;
            hideUndo();
            if (a != null) a.run();
        });
        undo.setId("collection-undo");
        undoBar = row(8, undoText, spring(), undo);
        undoBar.getStyleClass().add("selection-bar");
        undoBar.setId("undo-bar");
        undoTimer.setOnFinished(e -> hideUndo());
        for (HBox bar : List.of(selectionBar, undoBar)) {
            bar.setVisible(false);
            bar.setManaged(false);
        }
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
        getChildren().addAll(head, searchRow, filters, count, selectionBar, undoBar, body);
        // Keyboard: Esc clears the selection, Ctrl+A selects every game shown (not while typing in the search box).
        addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (e.getTarget() instanceof TextInputControl) return;
            if (e.getCode() == KeyCode.ESCAPE && !selected.isEmpty()) {
                clearSelection();
                e.consume();
            } else if (e.isShortcutDown() && e.getCode() == KeyCode.A && !shown.isEmpty()) {
                shown.forEach(g -> selected.add(g.id()));
                selectionChanged();
                e.consume();
            }
        });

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
                    app.i18n.t("library.sort.recentlyAdded"),
                    app.i18n.t("library.sort.collection")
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
            case COLLECTION -> {
                GameCollection k = currentCollection();
                yield k == null ? app.i18n.t("library.title") : k.name();
            }
            default -> app.i18n.t("library.title");
        });
        GameCollection k = currentCollection();
        rulesButton.setVisible(k != null && k.smart());
        rulesButton.setManaged(rulesButton.isVisible());
    }

    private GameCollection currentCollection() {
        return section != null && section.kind() == Page.Kind.COLLECTION ? app.library.collection(section.collection()) : null;
    }

    private boolean manualCollectionPage() {
        GameCollection k = currentCollection();
        return k != null && !k.smart();
    }

    private boolean smartCollectionPage() {
        GameCollection k = currentCollection();
        return k != null && k.smart();
    }

    void open(Page page) {
        if (!page.equals(section)) {
            section = page;
            int idx = page.platform() == null ? -1 : MainWindow.PLATFORMS.indexOf(page.platform());
            boolean collection = page.kind() == Page.Kind.COLLECTION;
            selected.clear();
            anchorId = null;
            selectionChanged();
            hideUndo();
            updatingFilters = true;
            try {
                platform.getSelectionModel().select(idx >= 0 ? idx + 1 : 0);
                // A collection shows all of its games (installed or not) in its own order.
                install.getSelectionModel().select(collection ? 3 : 0);
                if (collection) sort.getSelectionModel().select(4);
                else if (sort.getSelectionModel().getSelectedIndex() == 4) sort.getSelectionModel().select(0);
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
        GameCollection collection = currentCollection();
        if (section.kind() == Page.Kind.COLLECTION && collection == null) {
            // Deleted (or never existed): back to the whole library.
            javafx.application.Platform.runLater(() -> app.navigate(Page.ALL_GAMES));
            return;
        }
        updateHeading();
        // Games that are gone and were never played are not shown anywhere (their records stay).
        // A collection shows its own games (manual members, or the rules' result) whatever their state.
        List<Game> source;
        if (collection != null) {
            source = app.library.collectionGames(collection, java.time.Instant.now(), java.time.ZoneId.systemDefault());
        } else {
            source = app.library.snapshot();
        }
        int installIdx = Math.max(0, install.getSelectionModel().getSelectedIndex());
        Map<String, Long> last = null;
        if (section.kind() == Page.Kind.RECENT || sort.getSelectionModel().getSelectedIndex() == 2) {
            last = new HashMap<>();
            for (Session s : app.library.history(null)) last.merge(s.gameId(), s.end(), Math::max);
        }

        int order = section.kind() == Page.Kind.RECENT ? 2 : sort.getSelectionModel().getSelectedIndex();
        sort.setVisible(section.kind() != Page.Kind.RECENT);
        sort.setManaged(sort.isVisible());

        Map<String, Integer> collectionOrder = null;
        if (collection != null && order == 4) {
            collectionOrder = new HashMap<>(source.size() * 2 + 1);
            for (int i = 0; i < source.size(); i++) collectionOrder.put(source.get(i).id(), i);
        }

        int platIdx = platform.getSelectionModel().getSelectedIndex();
        String canonicalPlatformFilter = platIdx > 0 && platIdx <= MainWindow.PLATFORMS.size()
                ? MainWindow.PLATFORMS.get(platIdx - 1)
                : null;
        String query = search.getText().strip().toLowerCase(Locale.ROOT);
        boolean checkTitles = !query.isEmpty() && app.library.hasEditedTitles();
        boolean favoritesOnly = section.kind() == Page.Kind.FAVORITES;
        boolean recentOnly = section.kind() == Page.Kind.RECENT;

        boolean hasAnyListed = false;
        boolean hasAnyAvailable = false;
        List<Game> result = new ArrayList<>();
        for (Game g : source) {
            if (collection == null && !app.library.listed(g)) continue;
            hasAnyListed = true;
            InstallState st = app.library.state(g);
            if (st.available()) hasAnyAvailable = true;
            boolean installOk = switch (installIdx) {
                case 0 -> st.available();
                case 1 -> st == InstallState.UNAVAILABLE;
                case 2 -> st == InstallState.NOT_INSTALLED;
                default -> true;
            };
            if (!installOk) continue;
            if (canonicalPlatformFilter != null && !g.platform().equals(canonicalPlatformFilter)) continue;
            if (favoritesOnly && !g.favorite()) continue;
            if (recentOnly && !last.containsKey(g.id())) continue;
            if (!query.isEmpty()) {
                boolean match = g.name().toLowerCase(Locale.ROOT).contains(query)
                        || (checkTitles && app.library.title(g).toLowerCase(Locale.ROOT).contains(query));
                if (!match) continue;
            }
            result.add(g);
        }

        Comparator<Game> byName = app.library.hasEditedTitles()
                ? Comparator.comparing(app.library::title, String.CASE_INSENSITIVE_ORDER)
                : Comparator.comparing(Game::name, String.CASE_INSENSITIVE_ORDER);
        final Map<String, Long> lastMap = last;
        final Map<String, Integer> orderMap = collectionOrder;
        Comparator<Game> by = switch (order) {
            case 1 -> Comparator.comparingLong(Game::seconds).reversed();
            case 2 -> Comparator.<Game>comparingLong(g -> lastMap.getOrDefault(g.id(), 0L)).reversed();
            case 3 -> Comparator.<Game>comparingLong(g -> app.library.addedAt(g.id())).reversed();
            // Collection order: manual order of a collection, rule order of a smart one (name elsewhere).
            case 4 -> collection == null ? byName : Comparator.<Game>comparingInt(g -> orderMap.getOrDefault(g.id(), Integer.MAX_VALUE));
            default -> byName;
        };
        if (result.size() > 1) result.sort(order == 0 ? byName : by.thenComparing(byName));

        var now = app.tracker.sessions().keySet();
        String countKey = result.size() == 1 ? "library.count.one" : "library.count.many";
        count.setText(app.i18n.t(countKey, app.i18n.formatInt(result.size()), platform.getValue()));

        if (result.isEmpty()) {
            String state = collection != null ? (!query.isEmpty() || hasAnyListed ? "filter" : collection.smart() ? "smart" : "collection")
                    : !hasAnyAvailable && installIdx == 0 ? "library" : query.isEmpty() ? emptyState(section) : "filter";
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
        if (order == 1 || (sessionChanged && (order == 2 || section.kind() == Page.Kind.RECENT || smartCollectionPage()))) refresh(false);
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
            case "collection" -> app.i18n.t("collections.empty.title");
            case "smart" -> app.i18n.t("collections.empty.smart.title");
            default -> app.i18n.t("library.empty.filter.title");
        };
        String desc = switch (state) {
            case "library" -> app.i18n.t("library.empty.library.desc");
            case "favorites" -> app.i18n.t("library.empty.favorites.desc");
            case "recent" -> app.i18n.t("library.empty.recent.desc");
            case "collection" -> app.i18n.t("collections.empty.desc");
            case "smart" -> app.i18n.t("collections.empty.smart.desc");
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

        String title = app.library.title(g);
        Label name = label(title, "game-title");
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
        live.accessible = title + " · " + platformText + (g.favorite() ? " · " + app.i18n.t("a11y.favorite") : "");
        tile.setUserData(live);
        tile.getStyleClass().add("game-tile");
        if (selected.contains(g.id())) tile.getStyleClass().add("selected-tile");
        tile.setFocusTraversable(true);
        tile.setAccessibleRole(javafx.scene.AccessibleRole.BUTTON);
        live.update();
        tile.setAccessibleHelp(app.i18n.t("a11y.tile.help"));
        tile.setOnKeyPressed(e -> {
            if (e.getTarget() != tile) return;
            if (e.isShortcutDown() && e.getCode() == KeyCode.SPACE) {
                toggleSelection(g.id());
                e.consume();
            } else if (e.getCode()==KeyCode.ENTER || e.getCode()==KeyCode.SPACE) {
                app.details(app.library.get(g.id()));
                e.consume();
            } else if (e.isAltDown() && manualCollectionPage() && sort.getSelectionModel().getSelectedIndex() == 4
                    && (e.getCode() == KeyCode.LEFT || e.getCode() == KeyCode.RIGHT || e.getCode() == KeyCode.UP || e.getCode() == KeyCode.DOWN)) {
                // Keyboard alternative to dragging: Alt+arrows move the game inside a manual collection.
                int step = e.getCode() == KeyCode.LEFT ? -1 : e.getCode() == KeyCode.RIGHT ? 1 : e.getCode() == KeyCode.UP ? -columns : columns;
                moveWithKeyboard(g.id(), step);
                e.consume();
            } else if (e.getCode() == KeyCode.DELETE && manualCollectionPage()) {
                removeFromCollection(selected.contains(g.id()) ? List.copyOf(selected) : List.of(g.id()));
                e.consume();
            }
        });
        tile.setOnMouseClicked(e -> {
            // After a drag the release is not a click.
            if (e.getButton() != MouseButton.PRIMARY || !e.isStillSincePress()) return;
            if (e.isShortcutDown()) {
                toggleSelection(g.id());
            } else if (e.isShiftDown()) {
                selectRange(g.id());
            } else {
                if (!selected.isEmpty()) clearSelection();
                app.details(app.library.get(g.id()));
            }
            e.consume();
        });
        tile.setOnContextMenuRequested(e -> {
            Game current = app.library.get(g.id());
            if (current == null) return;
            ContextMenu menu = selected.size() > 1 && selected.contains(g.id()) ? selectionMenu() : app.actions.menu(current);
            if (manualCollectionPage() && !(selected.size() > 1 && selected.contains(g.id()))) {
                MenuItem remove = new MenuItem(app.i18n.t("collections.removeFrom"));
                remove.setOnAction(a -> removeFromCollection(List.of(g.id())));
                menu.getItems().add(3, remove);
            }
            // Keyboard (context-menu key, Shift+F10) opens it at the tile.
            if (e.isKeyboardTrigger()) {
                var b = tile.localToScreen(tile.getBoundsInLocal());
                menu.show(tile, b.getMinX() + 20, b.getMinY() + 20);
            } else {
                menu.show(tile, e.getScreenX(), e.getScreenY());
            }
            e.consume();
        });
        // Drag a card (or the selection) onto a collection in the sidebar, or inside a manual collection to reorder.
        tile.setOnDragDetected(e -> {
            if (e.getButton() != MouseButton.PRIMARY) return;
            List<String> ids = selected.contains(g.id()) ? List.copyOf(selected) : List.of(g.id());
            Dragboard db = tile.startDragAndDrop(TransferMode.COPY_OR_MOVE);
            ClipboardContent content = new ClipboardContent();
            content.put(CollectionsUi.GAMES, String.join("\n", ids));
            content.putString(ids.stream().map(app.library::get).filter(Objects::nonNull).map(app.library::title).collect(java.util.stream.Collectors.joining("\n")));
            db.setContent(content);
            db.setDragView(frame.snapshot(null, null), 10, 10);
            e.consume();
        });
        tile.setOnDragOver(e -> {
            if (e.getGestureSource() != tile && e.getDragboard().hasContent(CollectionsUi.GAMES) && manualCollectionPage()
                    && sort.getSelectionModel().getSelectedIndex() == 4) {
                e.acceptTransferModes(TransferMode.MOVE);
                if (!tile.getStyleClass().contains("drop-before")) tile.getStyleClass().add("drop-before");
            }
            e.consume();
        });
        tile.setOnDragExited(e -> tile.getStyleClass().remove("drop-before"));
        tile.setOnDragDropped(e -> {
            boolean ok = false;
            GameCollection k = currentCollection();
            if (k != null && !k.smart() && e.getDragboard().hasContent(CollectionsUi.GAMES)) {
                List<String> ids = CollectionsUi.ids(e.getDragboard());
                // Games dragged in from elsewhere are added first, then placed before this card.
                app.library.addToCollection(k.id(), ids);
                ok = app.library.moveMembers(k.id(), ids, g.id());
                if (ok) app.collections.changed();
            }
            e.setDropCompleted(ok);
            e.consume();
        });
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
    // ---- selection (Beta 6) ---------------------------------------------------------------------------

    Set<String> selection() { return Collections.unmodifiableSet(selected); }

    void toggleSelection(String id) {
        if (!selected.remove(id)) selected.add(id);
        anchorId = id;
        selectionChanged();
    }

    /** Shift+click: everything between the last clicked card and this one, in the order shown. */
    private void selectRange(String id) {
        List<String> ids = shown.stream().map(Game::id).toList();
        int a = anchorId == null ? -1 : ids.indexOf(anchorId), b = ids.indexOf(id);
        if (a < 0 || b < 0) {
            toggleSelection(id);
            return;
        }
        for (int i = Math.min(a, b); i <= Math.max(a, b); i++) selected.add(ids.get(i));
        selectionChanged();
    }

    void clearSelection() {
        selected.clear();
        anchorId = null;
        selectionChanged();
    }

    private void selectionChanged() {
        if (!selected.isEmpty()) {
            Set<String> shownIds = new HashSet<>(shown.size() * 2 + 1);
            for (Game g : shown) shownIds.add(g.id());
            selected.retainAll(shownIds);
        }
        boolean any = !selected.isEmpty();
        selectionBar.setVisible(any);
        selectionBar.setManaged(any);
        selectionCount.setText(app.i18n.t(selected.size() == 1 ? "collections.selection.one" : "collections.selection.many", selected.size()));
        Node remove = selectionBar.lookup("#selection-remove");
        if (remove != null) {
            remove.setVisible(manualCollectionPage());
            remove.setManaged(remove.isVisible());
        }
        if (rows.getSkin() instanceof RowsSkin skin) forEachVisibleTile(skin.flow(), tile -> {
            if (!(tile.getUserData() instanceof TileStatus t)) return;
            tile.getStyleClass().remove("selected-tile");
            if (selected.contains(t.id)) tile.getStyleClass().add("selected-tile");
        });
    }

    private ContextMenu selectionMenu() {
        List<String> ids = List.copyOf(selected);
        ContextMenu m = new ContextMenu(app.collections.addMenu(ids));
        if (manualCollectionPage()) {
            MenuItem remove = new MenuItem(app.i18n.t("collections.removeFrom"));
            remove.setOnAction(e -> removeFromCollection(ids));
            m.getItems().add(remove);
        }
        MenuItem clear = new MenuItem(app.i18n.t("collections.selection.clear"));
        clear.setOnAction(e -> clearSelection());
        m.getItems().addAll(new SeparatorMenuItem(), clear);
        return m;
    }

    /** Removes games from the open manual collection; an Undo bar puts them back in their places. */
    void removeFromCollection(List<String> ids) {
        GameCollection k = currentCollection();
        if (k == null || k.smart() || ids.isEmpty()) return;
        List<String> before = k.members();
        List<String> removed = app.library.removeFromCollection(k.id(), ids);
        if (removed.isEmpty()) return;
        selected.removeAll(removed);
        app.collections.changed();
        offerUndo(k, removed, before);
    }

    /** @param before the member list before the removal (null: append the games back at the end) */
    void offerUndo(GameCollection k, List<String> removed, List<String> before) {
        undoText.setText(app.i18n.t(removed.size() == 1 ? "collections.removed.one" : "collections.removed.many", removed.size(), k.name()));
        undoAction = () -> {
            GameCollection now = app.library.collection(k.id());
            if (now == null) return;
            if (before != null) {
                // Original order, plus anything added meanwhile at the end.
                List<String> restored = new ArrayList<>(before);
                for (String m : now.members()) if (!restored.contains(m)) restored.add(m);
                app.library.setCollectionMembers(k.id(), restored);
            } else {
                app.library.addToCollection(k.id(), removed);
            }
            app.collections.changed();
        };
        undoBar.setVisible(true);
        undoBar.setManaged(true);
        undoTimer.playFromStart();
    }

    private void hideUndo() {
        undoTimer.stop();
        undoAction = null;
        undoBar.setVisible(false);
        undoBar.setManaged(false);
    }

    boolean undoVisible() { return undoBar.isVisible(); }

    private void moveWithKeyboard(String id, int step) {
        GameCollection k = currentCollection();
        if (k == null) return;
        List<String> members = k.members();
        int from = members.indexOf(id);
        int to = Math.clamp(from + step, 0, members.size() - 1);
        if (from < 0 || to == from) return;
        String before = step > 0 ? (to + 1 < members.size() ? members.get(to + 1) : null) : members.get(to);
        if (app.library.moveMembers(k.id(), List.of(id), before)) {
            app.collections.changed();
            javafx.application.Platform.runLater(() -> focusTile(id));
        }
    }

    private void focusTile(String id) {
        if (!(rows.getSkin() instanceof RowsSkin skin)) return;
        forEachVisibleTile(skin.flow(), tile -> {
            if (tile.getUserData() instanceof TileStatus t && t.id.equals(id)) tile.requestFocus();
        });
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
