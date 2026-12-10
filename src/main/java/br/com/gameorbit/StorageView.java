package br.com.gameorbit;

import br.com.gameorbit.service.i18n.LocalizationService;
import br.com.gameorbit.storage.*;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.AccessibleRole;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.util.Duration;

import java.net.URI;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

import static br.com.gameorbit.ui.Ui.*;

/**
 * Storage page: every installed game on every local drive, whatever the launcher.
 *
 * <p>Top: drive selector ("All drives" or one volume) and, per volume, a stacked bar with one segment
 * per platform, "other files" (striped) and free space, plus a text legend (the non-colour cue). Bottom:
 * a virtualized list with search, platform filter, informational filters and sort. Sizes use binary units
 * with IEC symbols (GiB = 2^30 bytes), the same numbers Windows Explorer shows as "GB".
 *
 * <p>Only safe actions exist: open the folder, open the game's page in its platform (Steam library page,
 * Microsoft Store page), details, measure again. Nothing deletes, uninstalls or moves games.
 * Measurements run on {@link StorageService}'s threads and are paused while the window is hidden.
 */
final class StorageView extends BorderPane {
    enum Show { ALL, UNPLAYED_30, UNPLAYED_90, NEVER, UNKNOWN, NOT_MEASURED }

    enum Sort { SIZE, NAME, LAST_PLAYED, PLATFORM, DRIVE }

    record Row(Game game, StorageMeasurement measurement, StorageInsights.Insight insight, String group,
               boolean busy, String sharedWith) {}

    private static final Pattern STEAM_ID = Pattern.compile("steam:(\\d{1,10})");
    private static final Pattern STORE_PFN = Pattern.compile("shell:AppsFolder\\\\([A-Za-z0-9._-]{3,}_[a-z0-9]{13})!.+");

    private final MainWindow app;
    private final StorageService service;
    private final LocalizationService i18n;
    private final Runnable listener = this::scheduleRender;
    private final VBox top = new VBox(12);
    private final HBox drives = new HBox();
    private final VBox bars = new VBox(14);
    private final Label state = label("", "muted");
    private final Label recSummary = label("", "muted");
    private final Label count = label("", "muted");
    private final TextField search = new TextField();
    private final ComboBox<String> platform = new ComboBox<>();
    private final ComboBox<Show> show = new ComboBox<>();
    private final ComboBox<Sort> sort = new ComboBox<>();
    private final ListView<Row> list = new ListView<>();
    private final ObservableList<Row> rows = FXCollections.observableArrayList();
    private final ToggleGroup driveGroup = new ToggleGroup();
    private final Button refresh, remeasureAll;
    private final ScrollPane barScroll;
    private final ScrollPane pageScroll = new ScrollPane();
    private final GraphicsCachePanel caches;
    private final StorageDetailPanel detail;
    private String selectedVolume = ""; // "" = all drives
    private boolean renderQueued, disposed;
    private String renderedDrives = "";

    StorageView(MainWindow app, StorageService service, String volume) {
        this.app = app;
        this.service = service;
        this.i18n = app.i18n;
        this.selectedVolume = volume == null ? "" : volume;
        getStyleClass().add("storage-page");

        Label title = label(i18n.t("storage.title"), "page-title");
        Label subtitle = label(i18n.t("storage.subtitle"), "muted");
        subtitle.setWrapText(true);
        refresh = button(i18n.t("storage.refresh"), "refresh", "quiet", () -> refresh(false));
        refresh.setTooltip(new Tooltip(i18n.t("storage.refresh.tip")));
        remeasureAll = button(i18n.t("storage.remeasureAll"), "diagnostics", "quiet", () -> refresh(true));
        remeasureAll.setTooltip(new Tooltip(i18n.t("storage.remeasureAll.tip")));
        HBox actions = row(8, state, spring(), refresh, remeasureAll);
        state.setWrapText(true);
        state.setMinWidth(0);
        HBox.setHgrow(state, Priority.ALWAYS);

        drives.getStyleClass().add("segmented");
        ScrollPane strip = new ScrollPane(drives);
        strip.getStyleClass().add("segmented-strip");
        strip.setFitToHeight(true);
        strip.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        strip.setHbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        strip.setFocusTraversable(false);
        strip.setMinHeight(Region.USE_PREF_SIZE);
        driveGroup.selectedToggleProperty().addListener((o, old, now) -> {
            if (now == null) {
                if (old != null) old.setSelected(true);
                return;
            }
            selectedVolume = (String) now.getUserData();
            render();
        });

        Label units = label(i18n.t("storage.units.note"), "muted");
        units.setWrapText(true);
        units.getStyleClass().add("storage-note");
        units.setMinHeight(Region.USE_PREF_SIZE);
        Label note = label(i18n.t("storage.rec.note"), "muted");
        note.setWrapText(true);
        note.getStyleClass().add("storage-note");
        recSummary.setWrapText(true);

        barScroll = new ScrollPane(bars);
        barScroll.setFitToWidth(true);
        barScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        barScroll.getStyleClass().add("storage-bars-scroll");
        // Grows with its content (bars + legends) up to 300 px, then scrolls (many drives, small windows).
        barScroll.viewportBoundsProperty().addListener((o, a, b) -> { if (a == null || a.getWidth() != b.getWidth()) fitBars(); });
        barScroll.setMinHeight(Region.USE_PREF_SIZE); // the list gives way first; bars stay readable
        barScroll.setFocusTraversable(false);
        VBox barPanel = new VBox(10, strip, barScroll, units);
        barPanel.getStyleClass().add("panel");

        caches = new GraphicsCachePanel(app, service);
        detail = new StorageDetailPanel(app, service, this::detailVolume, this::detailUsage, this::countedRoots);
        top.getChildren().addAll(title, subtitle, actions, barPanel, caches, detail);

        // List controls
        search.setPromptText(i18n.t("storage.search.prompt"));
        search.setAccessibleText(i18n.t("storage.search.prompt"));
        HBox searchBox = new HBox(6, icon("search"), search);
        searchBox.setAlignment(Pos.CENTER_LEFT);
        searchBox.getStyleClass().add("search-box");
        HBox.setHgrow(search, Priority.ALWAYS);
        HBox.setHgrow(searchBox, Priority.ALWAYS);
        searchBox.setMinWidth(160);
        searchBox.setMaxWidth(360);
        search.textProperty().addListener((o, a, b) -> render());

        platform.setAccessibleText(i18n.t("storage.filter.platform"));
        platform.setTooltip(new Tooltip(i18n.t("storage.filter.platform")));
        platform.setConverter(new javafx.util.StringConverter<>() {
            @Override public String toString(String s) {
                return s == null || s.isEmpty() ? i18n.t("storage.filter.platform.all") : groupName(s);
            }

            @Override public String fromString(String s) {
                return s;
            }
        });
        platform.getItems().setAll("");
        platform.setValue("");
        platform.valueProperty().addListener((o, a, b) -> render());

        show.getItems().setAll(Show.values());
        show.setValue(Show.ALL);
        show.setAccessibleText(i18n.t("storage.filter.show"));
        show.setTooltip(new Tooltip(i18n.t("storage.filter.show")));
        show.setConverter(converter(s -> keyed("storage.show.", s.name().toLowerCase(Locale.ROOT))));
        show.valueProperty().addListener((o, a, b) -> render());

        sort.getItems().setAll(Sort.values());
        sort.setValue(Sort.SIZE);
        sort.setAccessibleText(i18n.t("storage.sort"));
        sort.setTooltip(new Tooltip(i18n.t("storage.sort")));
        sort.setConverter(converter(s -> keyed("storage.sort.", s.name().toLowerCase(Locale.ROOT))));
        sort.valueProperty().addListener((o, a, b) -> render());

        FlowPane controls = new FlowPane(8, 8, searchBox, platform, show, sort);
        controls.setAlignment(Pos.CENTER_LEFT);

        list.setItems(rows);
        list.getStyleClass().add("storage-list");
        list.setCellFactory(v -> new RowCell());
        list.setPlaceholder(label(i18n.t("storage.empty"), "muted"));
        list.setAccessibleText(i18n.t("storage.list.accessible"));
        list.setAccessibleHelp(i18n.t("storage.list.keys"));
        list.setTooltip(new Tooltip(i18n.t("storage.list.keys")));
        list.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            Row r = list.getSelectionModel().getSelectedItem();
            if (r == null) return;
            if (e.getCode() == KeyCode.ENTER && e.isControlDown()) openFolder(r);
            else if (e.getCode() == KeyCode.ENTER) app.details(r.game());
            else if (e.getCode() == KeyCode.F5) remeasure(r);
            else return;
            e.consume();
        });
        VBox.setVgrow(list, Priority.ALWAYS);
        list.setMinHeight(140);

        Label listTitle = label(i18n.t("storage.list.title"), "section-title");
        VBox listPanel = new VBox(10, row(10, listTitle, spring(), count), recSummary, note, controls, list);
        listPanel.getStyleClass().add("panel");
        VBox.setVgrow(listPanel, Priority.ALWAYS);

        VBox content = new VBox(16, top, listPanel);
        content.getStyleClass().add("page");
        // The page scrolls as a whole: with the cache and analysis sections expanded it is taller than the window, and a
        // bare VBox in the BorderPane centre simply clips what does not fit. The games list stays a virtualized ListView
        // with a bounded height (it fills the viewport when the page is short), so large libraries never create all cells.
        pageScroll.setContent(content);
        pageScroll.setFitToWidth(true);
        pageScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        pageScroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        pageScroll.getStyleClass().add("storage-page-scroll");
        pageScroll.setPannable(false);
        pageScroll.setFocusTraversable(false);
        list.prefHeightProperty().bind(javafx.beans.binding.Bindings.max(320, pageScroll.heightProperty().subtract(150)));
        pageScroll.addEventFilter(KeyEvent.KEY_PRESSED, this::pageKeys);
        // A click on the page background (not on a control) takes the keyboard focus, so the page keys work afterwards.
        content.addEventHandler(javafx.scene.input.MouseEvent.MOUSE_PRESSED, e -> {
            for (Object t = e.getTarget(); t instanceof javafx.scene.Node n && n != content; t = n.getParent()) {
                if (n instanceof Control) return;
            }
            pageScroll.requestFocus();
        });
        pageScroll.addEventFilter(javafx.scene.input.ScrollEvent.SCROLL, this::pageWheel);
        setCenter(pageScroll);

        service.addListener(listener);
        state.setText(i18n.t("storage.state.loading"));
        render();
        refresh(false);
    }

    private static <T> javafx.util.StringConverter<T> converter(java.util.function.Function<T, String> f) {
        return new javafx.util.StringConverter<>() {
            @Override public String toString(T value) {
                return value == null ? "" : f.apply(value);
            }

            @Override public T fromString(String s) {
                return null;
            }
        };
    }

    /** Stops listening to the service (measurements keep running and stay cached). */
    void dispose() {
        disposed = true;
        service.removeListener(listener);
    }

    /**
     * Library games as Storage sees them: an installation on a drive that is not mounted (or confirmed
     * removed) is not counted, so Storage and the library agree. Nothing is changed in the library.
     */
    private List<Game> availableGames() {
        return app.library.availabilityView();
    }

    /** Reads volumes and manifests off the JavaFX thread; no overlapping refresh while measuring. */
    void refresh(boolean force) {
        if (force && service.busy()) return;
        List<Game> games = availableGames();
        refresh.setDisable(true);
        remeasureAll.setDisable(true);
        app.work(() -> {
            try {
                service.refresh(games, force);
                service.refreshCaches(force);
            } finally {
                Platform.runLater(this::render);
            }
        });
    }

    private void remeasure(Row r) {
        Game g = r.game();
        app.work(() -> service.remeasure(g));
    }

    private void scheduleRender() {
        synchronized (this) {
            if (renderQueued || disposed) return;
            renderQueued = true;
        }
        // Coalesce bursts of finished folders into one redraw (at most ~4 per second).
        javafx.animation.PauseTransition wait = new javafx.animation.PauseTransition(Duration.millis(250));
        Platform.runLater(() -> {
            wait.setOnFinished(e -> {
                synchronized (this) {
                    renderQueued = false;
                }
                if (!disposed) render();
            });
            wait.play();
        });
    }

    /** Pixels per wheel notch on this page (JavaFX moves 40 px per notch, which is too slow for a page of this length). */
    static final double WHEEL_FACTOR = 2.5;

    /**
     * Wheel over the page: scrolls it about 100 px per notch. Over the games list or the folder tree the event is left
     * to them (they scroll their own rows, and pass it on once they reach an end), so there is never a dead zone.
     */
    private void pageWheel(javafx.scene.input.ScrollEvent e) {
        if (e.isConsumed() || e.isControlDown() || e.getDeltaY() == 0) return;
        for (Object t = e.getTarget(); t instanceof javafx.scene.Node n && n != pageScroll; t = n.getParent()) {
            // A list or tree keeps the wheel only while it can still scroll that way; at its ends (or when it has no scroll
            // bar at all) the page takes over. Left alone, an empty or finished list swallowed the event: a dead zone.
            if ((n instanceof ListView<?> || n instanceof TreeView<?>) && canScrollInside(n, e.getDeltaY())) return;
        }
        double max = pageScroll.getContent().getLayoutBounds().getHeight() - pageScroll.getViewportBounds().getHeight();
        if (max <= 0) return;
        double v = pageScroll.getVvalue() - e.getDeltaY() * WHEEL_FACTOR / max;
        pageScroll.setVvalue(Math.max(0, Math.min(1, v)));
        e.consume();
    }

    /** True when this list or tree has a visible vertical scroll bar that can still move in the wheel's direction. */
    static boolean canScrollInside(javafx.scene.Node list, double deltaY) {
        for (javafx.scene.Node n : list.lookupAll(".scroll-bar")) {
            if (n instanceof ScrollBar bar && bar.getOrientation() == javafx.geometry.Orientation.VERTICAL && bar.isVisible() && bar.getMax() > bar.getMin()) {
                return deltaY > 0 ? bar.getValue() > bar.getMin() + 1e-6 : bar.getValue() < bar.getMax() - 1e-6;
            }
        }
        return false;
    }

    /** Page Up, Page Down, Home and End scroll the page unless a text field, list or tree is using the key. */
    private void pageKeys(KeyEvent e) {
        if (e.isConsumed() || e.isControlDown() || e.isAltDown()) return;
        Object target = e.getTarget();
        // Text fields use Home/End for the caret, lists and trees page their own rows, and an open drop-down pages its items;
        // a closed combo box, a button or the page itself does not use these keys, so they scroll the page.
        if (target instanceof TextInputControl || target instanceof ListView<?> || target instanceof TreeView<?>) return;
        if (target instanceof ComboBoxBase<?> c && c.isShowing()) return;
        if (target instanceof javafx.scene.Node n && n != pageScroll && n.getParent() instanceof ListView<?>) return;
        double h = pageScroll.getContent().getLayoutBounds().getHeight() - pageScroll.getViewportBounds().getHeight();
        if (h <= 0) return;
        double page = pageScroll.getViewportBounds().getHeight() * 0.9 / h;
        switch (e.getCode()) {
            case PAGE_DOWN -> pageScroll.setVvalue(Math.min(1, pageScroll.getVvalue() + page));
            case PAGE_UP -> pageScroll.setVvalue(Math.max(0, pageScroll.getVvalue() - page));
            case HOME -> pageScroll.setVvalue(0);
            case END -> pageScroll.setVvalue(1);
            default -> { return; }
        }
        e.consume();
    }

    /** Runs a re-render and puts the page back at the same pixel offset: rebuilt sections change its height, so the fraction would drift. */
    private void keepingScroll(Runnable render) {
        double max = pageScroll.getContent() == null ? 0 : pageScroll.getContent().getLayoutBounds().getHeight() - pageScroll.getViewportBounds().getHeight();
        double offset = max > 0 ? pageScroll.getVvalue() * max : 0;
        render.run();
        if (offset <= 0) return;
        pageScroll.applyCss();
        pageScroll.layout();
        double after = pageScroll.getContent().getLayoutBounds().getHeight() - pageScroll.getViewportBounds().getHeight();
        if (after > 0) pageScroll.setVvalue(Math.min(1, offset / after));
        Platform.runLater(() -> {
            double m = pageScroll.getContent().getLayoutBounds().getHeight() - pageScroll.getViewportBounds().getHeight();
            if (m > 0) pageScroll.setVvalue(Math.min(1, offset / m));
        });
    }

    void render() {
        keepingScroll(this::renderPage);
    }

    private void renderPage() {
        Map<String, StorageMeasurement> ms = service.measurements();
        List<StorageVolume> vols = service.volumes();
        Map<String, Game> games = new HashMap<>();
        for (Game g : availableGames()) games.put(g.id(), g);
        renderDrives(vols);
        renderBars(vols, games, ms);
        caches.render(games);
        detail.render();
        renderRows(games, ms);
        renderState(ms);
    }

    private void renderState(Map<String, StorageMeasurement> ms) {
        boolean busy = service.busy();
        refresh.setDisable(false);
        remeasureAll.setDisable(busy);
        if (service.lastRefresh() == null) {
            state.setText(i18n.t("storage.state.loading"));
        } else if (busy && service.paused()) {
            state.setText(i18n.t("storage.state.paused"));
        } else if (busy) {
            state.setText(i18n.plural("storage.state.measuring", service.busyGames().size(), service.busyGames().size()));
        } else {
            state.setText(i18n.t("storage.state.updated", i18n.formatTime(service.lastRefresh())));
        }
    }

    // ---- drives -------------------------------------------------------------------------------

    private void renderDrives(List<StorageVolume> vols) {
        StringBuilder sig = new StringBuilder(i18n.locale().toString());
        for (StorageVolume v : vols) sig.append('|').append(v.id());
        if (sig.toString().equals(renderedDrives)) return;
        renderedDrives = sig.toString();
        drives.getChildren().clear();
        driveGroup.getToggles().clear();
        drives.getChildren().add(driveToggle("", i18n.t("storage.allDrives"), i18n.t("storage.allDrives")));
        for (StorageVolume v : vols) {
            String text = v.shortName() + (v.label().isBlank() ? "" : " " + v.label());
            drives.getChildren().add(driveToggle(v.id(), text, i18n.t("storage.drive.accessible", text, mediaText(v))));
        }
        boolean found = selectedVolume.isEmpty() || vols.stream().anyMatch(v -> v.id().equals(selectedVolume));
        if (!found) selectedVolume = "";
        for (Toggle t : driveGroup.getToggles()) if (selectedVolume.equals(t.getUserData())) t.setSelected(true);
    }

    private ToggleButton driveToggle(String id, String text, String accessible) {
        ToggleButton b = new ToggleButton(text);
        b.setToggleGroup(driveGroup);
        b.getStyleClass().add("segment");
        b.setUserData(id);
        b.setMinWidth(Region.USE_PREF_SIZE);
        b.setAccessibleText(accessible);
        return b;
    }

    String mediaText(StorageVolume v) {
        String media = switch (v.media()) {
            case SSD -> "SSD";
            case HDD -> "HDD";
            case UNKNOWN -> i18n.t("storage.media.unknown");
        };
        String bus = switch (v.bus()) {
            case NVME -> "NVMe ";
            case SATA -> "SATA ";
            case USB -> "USB ";
            default -> "";
        };
        String text = v.media() == StorageVolume.Media.UNKNOWN ? media : bus + media;
        if (v.removable()) text += " · " + i18n.t("storage.removable");
        if (!v.fileSystem().isBlank()) text += " · " + v.fileSystem();
        return text;
    }

    // ---- bars ---------------------------------------------------------------------------------

    private void renderBars(List<StorageVolume> vols, Map<String, Game> games, Map<String, StorageMeasurement> ms) {
        bars.getChildren().clear();
        if (vols.isEmpty()) {
            bars.getChildren().add(label(i18n.t(service.lastRefresh() == null ? "storage.state.loading" : "storage.noVolumes"), "muted"));
            return;
        }
        for (StorageVolume v : vols) {
            if (!selectedVolume.isEmpty() && !v.id().equals(selectedVolume)) continue;
            bars.getChildren().add(volumeCard(StorageAggregator.volume(v, games, ms, cacheUsage())));
        }
        fitBars();
    }

    /** Volume the detailed analysis works on: the selected drive, or the first one when all are shown. */
    private StorageVolume detailVolume() {
        List<StorageVolume> vols = service.volumes();
        for (StorageVolume v : vols) if (v.id().equals(selectedVolume)) return v;
        return vols.isEmpty() ? null : vols.get(0);
    }

    private StorageAggregator.VolumeUsage detailUsage() {
        StorageVolume v = detailVolume();
        if (v == null) return null;
        Map<String, Game> games = new HashMap<>();
        for (Game g : availableGames()) games.put(g.id(), g);
        return StorageAggregator.volume(v, games, service.measurements(), cacheUsage());
    }

    /** Folders already counted as games or graphics caches, so the breakdown can leave them out. */
    private List<StorageBreakdown.Counted> countedRoots() {
        List<StorageBreakdown.Counted> out = new ArrayList<>();
        Map<String, Game> games = new HashMap<>();
        for (Game g : availableGames()) games.put(g.id(), g);
        for (StorageMeasurement m : service.measurements().values()) {
            Game g = games.get(m.gameId());
            if (g == null || !g.installed() || !m.hasSize() || m.installDir().isBlank()) continue;
            out.add(new StorageBreakdown.Counted(Path.of(m.installDir()), m.diskBytes(), m.accuracy() == StorageMeasurement.Accuracy.EXACT && m.allocatedExact()));
        }
        for (StorageMeasurement m : service.cacheMeasurements().values()) {
            if (!m.hasSize() || m.installDir().isBlank()) continue;
            out.add(new StorageBreakdown.Counted(Path.of(m.installDir()), m.diskBytes(), m.accuracy() == StorageMeasurement.Accuracy.EXACT && m.allocatedExact()));
        }
        return out;
    }

    private List<StorageAggregator.CacheUsage> cacheUsage() {
        Map<String, StorageMeasurement> cm = service.cacheMeasurements();
        List<StorageAggregator.CacheUsage> out = new ArrayList<>();
        for (GraphicsCache c : service.graphicsCaches()) out.add(new StorageAggregator.CacheUsage(c, cm.get(c.id())));
        return out;
    }

    /** Shows every bar and legend up to 300 px, then scrolls (many drives, small windows). */
    private void fitBars() {
        double width = barScroll.getViewportBounds() == null || barScroll.getViewportBounds().getWidth() <= 0
                ? 600 : barScroll.getViewportBounds().getWidth();
        barScroll.setPrefViewportHeight(Math.min(300, bars.prefHeight(width)));
    }

    private Node volumeCard(StorageAggregator.VolumeUsage u) {
        StorageVolume v = u.volume();
        Label name = label(v.shortName() + (v.label().isBlank() ? "" : " · " + v.label()), "storage-drive-name");
        Label media = label(mediaText(v), "muted");
        Label summary = label(i18n.t("storage.summary", bytes(v.usedBytes()), bytes(v.totalBytes()), bytes(v.freeBytes())), "muted");
        summary.setWrapText(true);
        FlowPane head = new FlowPane(10, 4, name, media, summary);
        head.setAlignment(Pos.CENTER_LEFT);

        HBox bar = new HBox(1);
        bar.getStyleClass().add("storage-bar");
        bar.setMinHeight(26);
        bar.setPrefHeight(26);
        bar.setMaxWidth(Double.MAX_VALUE);
        FlowPane legend = new FlowPane(14, 6);
        legend.getStyleClass().add("storage-legend");
        StringBuilder spoken = new StringBuilder();
        for (StorageAggregator.Segment s : u.segments()) {
            String text = i18n.t("storage.segment.tooltip", groupName(s.group()), bytes(s.bytes()), percent(s.bytes(), v.totalBytes()), s.games());
            addSegment(bar, s.fraction(), "storage-seg-" + groupKey(s.group()), code(s.group()), text);
            legend.getChildren().add(legendItem("storage-seg-" + groupKey(s.group()), code(s.group()),
                    i18n.t("storage.legend.item", groupName(s.group()), bytes(s.bytes()), percent(s.bytes(), v.totalBytes()))));
            spoken.append(text).append(". ");
        }
        for (StorageAggregator.Segment s : u.cacheSegments()) {
            String cacheName = i18n.t("storage.cache.segmentName", keyed("storage.cache.vendor.", s.group()));
            String style = "storage-seg-cache-" + s.group().toLowerCase(Locale.ROOT);
            String text = i18n.t("storage.cache.segment.tooltip", cacheName, bytes(s.bytes()), percent(s.bytes(), v.totalBytes()), s.games());
            addSegment(bar, s.fraction(), style, "", text);
            legend.getChildren().add(legendItem(style, "", i18n.t("storage.legend.item", cacheName, bytes(s.bytes()), percent(s.bytes(), v.totalBytes()))));
            spoken.append(text).append(". ");
        }
        String otherName = i18n.t("storage.other") + (u.estimate() ? " (" + i18n.t("storage.estimate") + ")" : "");
        String otherText = i18n.t("storage.segment.simple", otherName, bytes(u.otherBytes()), percent(u.otherBytes(), v.totalBytes()));
        addSegment(bar, u.otherFraction(), "storage-seg-other", "", otherText);
        legend.getChildren().add(legendItem("storage-seg-other", "", i18n.t("storage.legend.item", otherName, bytes(u.otherBytes()), percent(u.otherBytes(), v.totalBytes()))));
        String freeText = i18n.t("storage.segment.simple", i18n.t("storage.free"), bytes(u.freeBytes()), percent(u.freeBytes(), v.totalBytes()));
        addSegment(bar, u.freeFraction(), "storage-seg-free", "", freeText);
        legend.getChildren().add(legendItem("storage-seg-free", "", i18n.t("storage.legend.item", i18n.t("storage.free"), bytes(u.freeBytes()), percent(u.freeBytes(), v.totalBytes()))));
        spoken.append(otherText).append(". ").append(freeText);
        bar.setAccessibleRole(AccessibleRole.TEXT);
        bar.setAccessibleText(i18n.t("storage.bar.accessible", v.shortName(), spoken.toString()));
        bar.setFocusTraversable(false);

        VBox card = new VBox(8, head, bar, legend);
        if (u.overflow()) card.getChildren().add(wrapped(i18n.t("storage.overflow")));
        if (u.unmeasuredGames() > 0) card.getChildren().add(wrapped(i18n.plural("storage.unmeasured", u.unmeasuredGames(), u.unmeasuredGames())));
        if (u.unmeasuredCaches() > 0) card.getChildren().add(wrapped(i18n.plural("storage.cache.unmeasured", u.unmeasuredCaches(), u.unmeasuredCaches())));
        card.getStyleClass().add("storage-volume");
        return card;
    }

    private static Label wrapped(String text) {
        Label l = label(text, "muted");
        l.setWrapText(true);
        return l;
    }

    private void addSegment(HBox bar, double fraction, String style, String code, String tooltip) {
        if (fraction <= 0) return;
        StackPane seg = new StackPane();
        seg.getStyleClass().addAll("storage-seg", style);
        seg.setMinWidth(fraction >= 0.002 ? 2 : 0);
        seg.prefWidthProperty().bind(bar.widthProperty().subtract(bar.getSpacing() * 8).multiply(fraction));
        seg.setMaxHeight(Double.MAX_VALUE);
        if (!code.isEmpty()) {
            Label mark = label(code, "storage-seg-code");
            mark.visibleProperty().bind(seg.widthProperty().greaterThan(30));
            seg.getChildren().add(mark);
        }
        Tooltip tip = new Tooltip(tooltip);
        tip.setShowDelay(Duration.millis(150));
        Tooltip.install(seg, tip);
        bar.getChildren().add(seg);
    }

    private Node legendItem(String style, String code, String text) {
        StackPane swatch = new StackPane();
        swatch.getStyleClass().addAll("storage-swatch", "storage-seg", style);
        if (!code.isEmpty()) swatch.getChildren().add(label(code, "storage-seg-code"));
        Label l = label(text, "storage-legend-text");
        HBox item = row(6, swatch, l);
        item.setAccessibleText(text);
        return item;
    }

    // ---- list ---------------------------------------------------------------------------------

    private void renderRows(Map<String, Game> games, Map<String, StorageMeasurement> ms) {
        Instant now = app.clock.instant();
        Set<String> busy = service.busyGames();
        Set<String> groups = new TreeSet<>();
        List<Row> all = new ArrayList<>();
        for (StorageMeasurement m : ms.values()) {
            Game g = games.get(m.gameId());
            if (g == null || !g.installed()) continue;
            if (!selectedVolume.isEmpty() && !m.volumeId().equalsIgnoreCase(selectedVolume)) continue;
            String group = StorageAggregator.group(g);
            groups.add(group);
            var insight = StorageInsights.of(g, app.library.history(g.id()), now);
            String shared = StorageAggregator.coveredBy(g.id(), ms).map(id -> games.containsKey(id) ? games.get(id).name() : id).orElse("");
            all.add(new Row(g, m, insight, group, busy.contains(g.id()), shared));
        }
        // Platform filter options follow what is installed on the selected drive(s).
        List<String> options = new ArrayList<>();
        options.add("");
        options.addAll(groups);
        if (!options.equals(platform.getItems())) {
            String keep = platform.getValue();
            platform.getItems().setAll(options);
            platform.setValue(options.contains(keep) ? keep : "");
        }
        long u90 = 0, u90Bytes = 0;
        for (Row r : all) {
            if (r.insight().unplayed90()) {
                u90++;
                u90Bytes += Math.max(0, r.measurement().logicalBytes());
            }
        }
        recSummary.setText(i18n.t("storage.rec.summary", u90, bytes(u90Bytes)));

        String q = search.getText() == null ? "" : search.getText().strip().toLowerCase(Locale.ROOT);
        String p = platform.getValue() == null ? "" : platform.getValue();
        Show s = show.getValue() == null ? Show.ALL : show.getValue();
        List<Row> visible = new ArrayList<>();
        long total = 0;
        for (Row r : all) {
            if (!q.isEmpty() && !r.game().name().toLowerCase(Locale.ROOT).contains(q)
                    && !r.measurement().installDir().toLowerCase(Locale.ROOT).contains(q)) continue;
            if (!p.isEmpty() && !p.equals(r.group())) continue;
            if (!matches(s, r)) continue;
            visible.add(r);
            if (r.measurement().hasSize() && r.sharedWith().isEmpty()) total += r.measurement().logicalBytes();
        }
        visible.sort(comparator(sort.getValue() == null ? Sort.SIZE : sort.getValue()));
        Row selected = list.getSelectionModel().getSelectedItem();
        rows.setAll(visible);
        if (selected != null) {
            for (int i = 0; i < visible.size(); i++) {
                if (visible.get(i).game().id().equals(selected.game().id())) {
                    list.getSelectionModel().select(i);
                    break;
                }
            }
        }
        count.setText(i18n.plural("storage.count", visible.size(), visible.size(), bytes(total)));
    }

    static boolean matches(Show s, Row r) {
        return switch (s) {
            case ALL -> true;
            case UNPLAYED_30 -> r.insight().unplayed30() || r.insight().unplayed90();
            case UNPLAYED_90 -> r.insight().unplayed90();
            case NEVER -> r.insight().lastPlay() == StorageInsights.LastPlay.NEVER;
            case UNKNOWN -> r.insight().lastPlay() == StorageInsights.LastPlay.UNKNOWN;
            case NOT_MEASURED -> !r.measurement().hasSize();
        };
    }

    static Comparator<Row> comparator(Sort s) {
        Comparator<Row> byName = Comparator.comparing(r -> r.game().name(), String.CASE_INSENSITIVE_ORDER);
        return switch (s) {
            case SIZE -> Comparator.comparingLong((Row r) -> r.measurement().hasSize() ? r.measurement().logicalBytes() : -1L)
                    .reversed().thenComparing(byName);
            case NAME -> byName;
            case LAST_PLAYED -> Comparator.comparingLong((Row r) -> lastPlayedKey(r.insight())).thenComparing(byName);
            case PLATFORM -> Comparator.comparing(Row::group, String.CASE_INSENSITIVE_ORDER).thenComparing(byName);
            case DRIVE -> Comparator.comparing((Row r) -> r.measurement().volumeId(), String.CASE_INSENSITIVE_ORDER).thenComparing(byName);
        };
    }

    /** Oldest first: never played, then known dates ascending, then unknown dates last. */
    private static long lastPlayedKey(StorageInsights.Insight i) {
        return switch (i.lastPlay()) {
            case NEVER -> Long.MIN_VALUE;
            case KNOWN -> i.lastPlayed().getEpochSecond();
            case UNKNOWN -> Long.MAX_VALUE;
        };
    }

    private final class RowCell extends ListCell<Row> {
        private final Label mark = label("", "storage-row-mark");
        private final Label name = label("", "storage-row-name");
        private final Label path = label("", "muted");
        private final Label size = label("", "storage-row-size");
        private final Label source = label("", "muted");
        private final Label played = label("", "muted");
        private final FlowPane chips = new FlowPane(6, 4);
        private final Button folder = tool(i18n.t("storage.action.openFolder"), "folder", () -> act(StorageView.this::openFolder));
        private final Button store = tool(i18n.t("storage.action.openPlatform"), "external", () -> act(StorageView.this::openPlatform));
        private final Button details = tool(i18n.t("storage.action.details"), "info", () -> act(r -> app.details(r.game())));
        private final Button again = tool(i18n.t("storage.action.remeasure"), "refresh", () -> act(StorageView.this::remeasure));
        private final HBox box;

        RowCell() {
            name.setMinWidth(0);
            path.setMinWidth(0);
            path.setTextOverrun(OverrunStyle.LEADING_ELLIPSIS);
            VBox text = new VBox(2, name, path, played, chips);
            text.setMinWidth(0);
            HBox.setHgrow(text, Priority.ALWAYS);
            VBox amount = new VBox(2, size, source);
            amount.setAlignment(Pos.CENTER_RIGHT);
            amount.setMinWidth(Region.USE_PREF_SIZE);
            size.setMaxWidth(Double.MAX_VALUE);
            size.setAlignment(Pos.CENTER_RIGHT);
            HBox buttons = row(2, folder, store, details, again);
            buttons.setMinWidth(Region.USE_PREF_SIZE);
            for (Button b : List.of(folder, store, details, again)) b.setFocusTraversable(false);
            box = row(12, mark, text, amount, buttons);
            box.setPadding(new Insets(6, 4, 6, 4));
            setGraphic(null);
            setText(null);
            setPrefWidth(0);
        }

        private void act(java.util.function.Consumer<Row> action) {
            Row r = getItem();
            if (r != null) action.accept(r);
        }

        @Override protected void updateItem(Row r, boolean empty) {
            super.updateItem(r, empty);
            if (empty || r == null) {
                setGraphic(null);
                setContextMenu(null);
                setAccessibleText(null);
                return;
            }
            mark.setText(code(r.group()));
            mark.getStyleClass().removeIf(c -> c.startsWith("storage-seg-"));
            mark.getStyleClass().add("storage-seg-" + groupKey(r.group()));
            name.setText(r.game().name());
            StorageMeasurement m = r.measurement();
            String vol = m.volumeId().isBlank() ? "" : volumeShort(m.volumeId()) + " · ";
            path.setText(vol + (m.installDir().isBlank() ? i18n.t("storage.status.NO_PATH") : m.installDir()));
            path.setTooltip(m.installDir().isBlank() ? null : new Tooltip(m.installDir()));
            size.setText(sizeText(r));
            source.setText(sourceText(r));
            played.setText(playedText(r.insight()));
            chips.getChildren().clear();
            if (r.busy()) chips.getChildren().add(chip(i18n.t("storage.chip.measuring"), "storage-chip-info"));
            if (r.insight().unplayed90()) chips.getChildren().add(chip(i18n.t("storage.rec.unplayed90"), "storage-chip"));
            else if (r.insight().unplayed30()) chips.getChildren().add(chip(i18n.t("storage.rec.unplayed30"), "storage-chip"));
            if (StorageInsights.holdsUserData(r.game())) chips.getChildren().add(chip(i18n.t("storage.userData"), "storage-chip-info"));
            if (!r.sharedWith().isEmpty()) chips.getChildren().add(chip(i18n.t("storage.shared", r.sharedWith()), "storage-chip-info"));
            chips.setManaged(!chips.getChildren().isEmpty());
            chips.setVisible(!chips.getChildren().isEmpty());
            boolean hasDir = !m.installDir().isBlank() && m.status() != StorageMeasurement.Status.NOT_FOUND;
            folder.setDisable(!hasDir);
            Optional<URI> page = platformPage(r.game());
            store.setDisable(page.isEmpty());
            store.getTooltip().setText(page.isPresent() ? i18n.t("storage.action.openPlatform") : i18n.t("storage.action.openPlatform.unavailable"));
            again.setDisable(!hasDir || r.busy());
            setGraphic(box);
            setAccessibleText(i18n.t("storage.row.accessible", r.game().name(), groupName(r.group()), sizeText(r), sourceText(r), playedText(r.insight())));
            ContextMenu menu = new ContextMenu();
            MenuItem openFolder = new MenuItem(i18n.t("storage.action.openFolder"));
            openFolder.setOnAction(e -> openFolder(r));
            openFolder.setDisable(!hasDir);
            MenuItem openStore = new MenuItem(i18n.t("storage.action.openPlatform"));
            openStore.setOnAction(e -> openPlatform(r));
            openStore.setDisable(page.isEmpty());
            MenuItem det = new MenuItem(i18n.t("storage.action.details"));
            det.setOnAction(e -> app.details(r.game()));
            MenuItem measure = new MenuItem(i18n.t("storage.action.remeasure"));
            measure.setOnAction(e -> remeasure(r));
            measure.setDisable(!hasDir || r.busy());
            menu.getItems().addAll(openFolder, openStore, det, measure);
            setContextMenu(menu);
        }
    }

    private static Label chip(String text, String style) {
        Label l = label(text, style);
        l.setMinWidth(Region.USE_PREF_SIZE);
        return l;
    }

    private String volumeShort(String id) {
        return id.endsWith("\\") && id.length() <= 3 ? id.substring(0, id.length() - 1) : id;
    }

    String sizeText(Row r) {
        StorageMeasurement m = r.measurement();
        if (m.hasSize()) {
            String text = bytes(m.logicalBytes());
            return m.status() == StorageMeasurement.Status.PARTIAL ? i18n.t("storage.size.atLeast", text) : text;
        }
        if (r.busy() && m.status() == StorageMeasurement.Status.PENDING) return i18n.t("storage.status.MEASURING");
        return keyed("storage.status.", m.status().name());
    }

    String sourceText(Row r) {
        StorageMeasurement m = r.measurement();
        if (!m.hasSize()) return keyed("storage.status.help.", m.status().name());
        String src = keyed("storage.source.", m.source().name());
        if (m.accuracy() == StorageMeasurement.Accuracy.ESTIMATE) src += " · " + i18n.t("storage.estimate");
        if (m.accuracy() == StorageMeasurement.Accuracy.PARTIAL) src += " · " + i18n.t("storage.partial");
        if (m.allocatedBytes() >= 0 && m.source() == StorageMeasurement.Source.DISK_WALK) {
            src += " · " + i18n.t(m.allocatedExact() ? "storage.allocated" : "storage.allocated.estimate", bytes(m.allocatedBytes()));
        }
        return src;
    }

    String playedText(StorageInsights.Insight i) {
        return playedText(i18n, i);
    }

    /** "Last played …": today, 1 day ago, N days ago (singular and plural from the bundles). */
    static String playedText(br.com.gameorbit.service.i18n.LocalizationService i18n, StorageInsights.Insight i) {
        return switch (i.lastPlay()) {
            case NEVER -> i18n.t("storage.lastPlay.never");
            case UNKNOWN -> i18n.t("storage.lastPlay.unknown");
            case KNOWN -> i.daysSince() == 0 ? i18n.t("storage.lastPlay.today")
                    : i18n.plural("storage.lastPlay.known", i.daysSince(), i18n.formatDate(i.lastPlayed()), i.daysSince());
        };
    }

    private void openFolder(Row r) {
        String dir = r.measurement().installDir();
        if (dir.isBlank()) return;
        app.work(() -> java.awt.Desktop.getDesktop().open(Path.of(dir).toFile()));
    }

    private void openPlatform(Row r) {
        platformPage(r.game()).ifPresent(uri -> app.work(() -> java.awt.Desktop.getDesktop().browse(uri)));
    }

    /**
     * A page of the game in its platform that never starts the game: Steam's library page
     * ({@code steam://nav/games/details/<appid>}) or the Microsoft Store page
     * ({@code ms-windows-store://pdp/?PFN=...}). Other platforms have no such documented page.
     */
    static Optional<URI> platformPage(Game g) {
        var steam = STEAM_ID.matcher(g.id());
        if (steam.matches()) return Optional.of(URI.create("steam://nav/games/details/" + steam.group(1)));
        if ("Xbox".equals(g.platform()) && g.launchUri() != null) {
            var pfn = STORE_PFN.matcher(g.launchUri());
            if (pfn.matches()) return Optional.of(URI.create("ms-windows-store://pdp/?PFN=" + pfn.group(1)));
        }
        return Optional.empty();
    }

    // ---- formatting ---------------------------------------------------------------------------

    /** Text of an enum-based key; every value is checked in StorageViewLogicTest. */
    private String keyed(String prefix, String name) {
        return i18n.t(prefix + name);
    }

    /** Binary units with IEC symbols: 1 KiB = 1024 B, 1 GiB = 1024^3 B. */
    String bytes(long value) {
        return formatBytes(i18n, value);
    }

    static String formatBytes(LocalizationService i18n, long value) {
        if (value < 0) return i18n.t("common.unavailable");
        if (value < 1024) return i18n.formatInt(value) + " B";
        String[] units = {"KiB", "MiB", "GiB", "TiB", "PiB"};
        double v = value;
        int u = -1;
        do {
            v /= 1024.0;
            u++;
        } while (v >= 1024.0 && u < units.length - 1);
        return i18n.formatDecimal(v, v >= 100 ? 0 : 1) + " " + units[u];
    }

    private String percent(long part, long whole) {
        return formatPercent(i18n, part, whole);
    }

    static String formatPercent(LocalizationService i18n, long part, long whole) {
        if (whole <= 0) return "—";
        double p = Math.max(0, Math.min(100, part * 100.0 / whole));
        return i18n.formatDecimal(p, p < 10 ? 1 : 0) + " %";
    }

    String groupName(String group) {
        return i18n.platformName(group);
    }

    static String groupKey(String group) {
        String k = group.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return switch (k) {
            case "steam", "epicgames", "riotgames", "loadingbay", "xbox", "roblox", "local", "gog", "ubisoftconnect",
                 "eaapp", "battlenet", "rockstargames" -> k;
            default -> "unknown";
        };
    }

    static String code(String group) {
        return switch (group) {
            case "Steam" -> "ST";
            case "Epic Games" -> "EP";
            case "Riot Games" -> "RI";
            case "Loading Bay" -> "LB";
            case "Xbox" -> "XB";
            case "Roblox" -> "RB";
            case "Local" -> "LO";
            case "GOG" -> "GO";
            case "Ubisoft Connect" -> "UB";
            case "EA App" -> "EA";
            case "Battle.net" -> "BN";
            case "Rockstar Games" -> "R★";
            default -> "··";
        };
    }

    ListView<Row> listView() {
        return list;
    }

    String selectedVolume() {
        return selectedVolume;
    }
}
