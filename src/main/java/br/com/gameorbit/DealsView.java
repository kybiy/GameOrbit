package br.com.gameorbit;

import br.com.gameorbit.deals.DealsFeed;
import br.com.gameorbit.deals.DealsFeed.Giveaway;
import br.com.gameorbit.deals.DealsFeed.PriceDeal;
import br.com.gameorbit.deals.DealsQuery;
import br.com.gameorbit.deals.DealsQuery.*;
import br.com.gameorbit.deals.DealsService;
import br.com.gameorbit.deals.FeedSource;
import br.com.gameorbit.service.i18n.LocalizationService;
import br.com.gameorbit.ui.Artwork;
import br.com.gameorbit.ui.DealImages;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.scene.shape.Rectangle;
import javafx.stage.FileChooser;

import java.net.URI;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

import static br.com.gameorbit.ui.Ui.*;

/**
 * Deals page (Beta 4, experimental and local): official BRL prices of catalog games and temporarily free
 * PC games, read from a GameOrbit Deals feed configured by the user.
 *
 * <p>What it never shows: store names, original prices or discount percentages (the feed has none),
 * keyshop prices (ignored by the parser). A historical low of zero is labelled as "was free once", never as
 * "free now". Free-to-keep giveaways, temporary trials and permanently free-to-play games have different
 * labels. Every price and offer row names its source, and the page footer links to both providers.
 *
 * <p>Cost: built when the page opens; the list is a virtualized {@link ListView}, cells are reused and images
 * load only for visible rows (Steam images through {@link Artwork}, GamerPower thumbnails through
 * {@link DealImages}). The feed loads in the background ({@link DealsService}); nothing refreshes on a timer.
 */
final class DealsView extends BorderPane {
    static final double THUMB_W = 120, THUMB_H = 56;

    private final MainWindow app;
    private final DealsService service;
    private final DealImages images;
    private final LocalizationService i18n;
    private final Runnable listener = this::render;
    /** Seconds between two checks of a local feed file while this page is open and the window is visible. */
    static final int POLL_SECONDS = 20;
    private final javafx.animation.Timeline poll;
    private final Label state = label("", "muted");
    private final Label staleNote = label("", "deals-stale");
    private final Label count = label("", "muted");
    private final TextField search = new TextField();
    private final ComboBox<Show> show = new ComboBox<>();
    private final ComboBox<PriceRange> range = new ComboBox<>();
    private final ComboBox<Sort> sort = new ComboBox<>();
    private final ListView<Item> list = new ListView<>();
    private final ObservableList<Item> rows = FXCollections.observableArrayList();
    private final VBox sourcePanel = new VBox(8);
    private final TextField sourceField = new TextField();
    private final Label sourceProblem = label("", "deals-problem");
    private final Button refresh;
    private final Label emptyText = label("", "muted");
    private final FlowPane attribution = new FlowPane(6, 4);
    private final Label attributionNote = label("", "muted");
    private boolean disposed;
    private String renderedAttribution = "";

    DealsView(MainWindow app, DealsService service, DealImages images, Criteria criteria) {
        this.app = app;
        this.service = service;
        this.images = images;
        this.i18n = app.i18n;
        getStyleClass().add("deals-page");

        Label title = label(i18n.t("deals.title"), "page-title");
        Label badge = label(i18n.t("deals.experimental"), "badge-beta");
        badge.getStyleClass().add("deals-badge");
        Label subtitle = label(i18n.t("deals.subtitle"), "muted");
        subtitle.setWrapText(true);
        subtitle.setMinHeight(Region.USE_PREF_SIZE);
        refresh = button(i18n.t("deals.refresh"), "refresh", "quiet", () -> service.load(true));
        refresh.setTooltip(new Tooltip(i18n.t("deals.refresh.tip")));
        Button source = button(i18n.t("deals.source"), "settings", "quiet", () -> showSourcePanel(!sourcePanel.isVisible()));
        source.setTooltip(new Tooltip(i18n.t("deals.source.tip")));
        state.setWrapText(true);
        state.setMinWidth(0);
        HBox.setHgrow(state, Priority.ALWAYS);
        FlowPane buttons = new FlowPane(6, 6, refresh, source);
        buttons.setAlignment(Pos.CENTER_RIGHT);
        buttons.setMinWidth(Region.USE_PREF_SIZE);
        HBox actions = row(8, state, buttons);
        staleNote.setWrapText(true);
        staleNote.setGraphic(icon("warning"));
        staleNote.setMinHeight(Region.USE_PREF_SIZE);
        hide(staleNote);

        buildSourcePanel();

        search.setPromptText(i18n.t("deals.search.prompt"));
        search.setAccessibleText(i18n.t("deals.search.prompt"));
        search.setText(criteria.text());
        HBox searchBox = new HBox(6, icon("search"), search);
        searchBox.setAlignment(Pos.CENTER_LEFT);
        searchBox.getStyleClass().add("search-box");
        HBox.setHgrow(search, Priority.ALWAYS);
        searchBox.setMinWidth(160);
        searchBox.setPrefWidth(260);
        searchBox.setMaxWidth(360);
        search.textProperty().addListener((o, a, b) -> render());
        combo(show, Show.values(), criteria.show(), "deals.filter.show", "deals.show");
        combo(range, PriceRange.values(), criteria.range(), "deals.filter.range", "deals.range");
        combo(sort, Sort.values(), criteria.sort(), "deals.sort", "deals.sort");
        FlowPane controls = new FlowPane(8, 8, searchBox, show, range, sort);
        controls.setAlignment(Pos.CENTER_LEFT);

        list.setItems(rows);
        list.getStyleClass().addAll("storage-list", "deals-list");
        list.setCellFactory(v -> new DealCell());
        emptyText.setWrapText(true);
        emptyText.setMaxWidth(420);
        emptyText.setAlignment(Pos.CENTER);
        list.setPlaceholder(emptyText);
        list.setAccessibleText(i18n.t("deals.list.accessible"));
        list.setAccessibleHelp(i18n.t("deals.list.keys"));
        list.addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            Item it = list.getSelectionModel().getSelectedItem();
            if (it != null && e.getCode() == KeyCode.ENTER) {
                link(it).ifPresent(this::open);
                e.consume();
            }
        });
        VBox.setVgrow(list, Priority.ALWAYS);
        list.setMinHeight(140);
        list.setPrefHeight(200);

        Label listTitle = label(i18n.t("deals.list.title"), "section-title");
        Label scope = label(i18n.t("deals.scope.note"), "muted");
        scope.setWrapText(true);
        scope.getStyleClass().add("storage-note");
        scope.setMinHeight(Region.USE_PREF_SIZE);
        VBox listPanel = new VBox(10, row(10, listTitle, spring(), count), scope, controls, list);
        listPanel.getStyleClass().add("panel");
        VBox.setVgrow(listPanel, Priority.ALWAYS);

        attribution.getStyleClass().add("deals-attribution");
        attribution.setAlignment(Pos.CENTER_LEFT);
        attribution.setMinWidth(0);
        attributionNote.setWrapText(true);
        attributionNote.setMinWidth(0);
        attributionNote.setMinHeight(Region.USE_PREF_SIZE);
        attributionNote.getStyleClass().add("storage-note");
        hide(attributionNote);
        VBox credits = new VBox(4, attribution, attributionNote);

        VBox content = new VBox(12, row(10, title, badge), subtitle, actions, staleNote, sourcePanel, listPanel, credits);
        content.getStyleClass().add("page");
        setCenter(content);

        poll = new javafx.animation.Timeline(new javafx.animation.KeyFrame(javafx.util.Duration.seconds(POLL_SECONDS), e -> pollLocalFeed()));
        poll.setCycleCount(javafx.animation.Animation.INDEFINITE);
        service.addListener(listener);
        render();
        service.load(false); // no-op while the data is younger than 15 min
        poll.play();
    }

    private <T extends Enum<T>> void combo(ComboBox<T> box, T[] values, T selected, String nameKey, String prefix) {
        box.getItems().setAll(values);
        box.setValue(selected);
        box.setAccessibleText(i18n.t(nameKey));
        box.setTooltip(new Tooltip(i18n.t(nameKey)));
        box.setConverter(new javafx.util.StringConverter<>() {
            @Override public String toString(T v) {
                if (v == null) return "";
                // Price ranges show their limits through the BRL formatter: "Até R$ 25,00".
                return v instanceof DealsQuery.PriceRange r ? i18n.t(enumKey(prefix, v), r.labelArguments()) : i18n.t(enumKey(prefix, v));
            }

            @Override public T fromString(String s) {
                return null;
            }
        });
        box.valueProperty().addListener((o, a, b) -> render());
    }

    private void buildSourcePanel() {
        sourcePanel.getStyleClass().addAll("panel", "deals-source");
        Label heading = label(i18n.t("deals.source.title"), "section-title");
        Label help = label(i18n.t("deals.source.help"), "muted");
        help.setWrapText(true);
        help.setMinHeight(Region.USE_PREF_SIZE);
        sourceField.setPromptText(i18n.t("deals.source.prompt"));
        sourceField.setAccessibleText(i18n.t("deals.source.title"));
        HBox.setHgrow(sourceField, Priority.ALWAYS);
        Button choose = button(i18n.t("deals.source.choose"), "folder", "quiet", this::chooseFile);
        Button save = button(i18n.t("deals.source.save"), "check", "primary", this::saveSource);
        FlowPane fieldRow = new FlowPane(8, 8, sourceField, choose, save);
        sourceField.setPrefColumnCount(34);
        String override = MainWindow.dealsFeedOverride();
        if (override != null) {
            sourceField.setText(override);
            sourceField.setDisable(true);
            choose.setDisable(true);
            save.setDisable(true);
            Label note = label(i18n.t("deals.source.override"), "muted");
            note.setWrapText(true);
            sourcePanel.getChildren().setAll(heading, help, fieldRow, note);
        } else {
            sourceField.setText(app.library.setting(MainWindow.DEALS_FEED, ""));
            sourcePanel.getChildren().setAll(heading, help, fieldRow, sourceProblem);
        }
        sourceProblem.setWrapText(true);
        hide(sourceProblem);
        showSourcePanel(false);
    }

    private void showSourcePanel(boolean visible) {
        sourcePanel.setVisible(visible);
        sourcePanel.setManaged(visible);
    }

    private void chooseFile() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(i18n.t("deals.source.choose"));
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON", "*.json"));
        var file = chooser.showOpenDialog(getScene() == null ? null : getScene().getWindow());
        if (file != null) sourceField.setText(file.getAbsolutePath());
    }

    void saveSource() {
        String value = sourceField.getText() == null ? "" : sourceField.getText().strip();
        if (!value.isEmpty() && FeedSource.of(value).isEmpty()) {
            sourceProblem.setText(i18n.t("deals.source.invalid"));
            show(sourceProblem);
            return;
        }
        hide(sourceProblem);
        app.prefer(MainWindow.DEALS_FEED, value);
        showSourcePanel(value.isEmpty());
        service.load(true);
    }

    Criteria criteria() {
        return new Criteria(search.getText(), show.getValue(), range.getValue(), sort.getValue());
    }

    void dispose() {
        disposed = true;
        poll.stop();
        service.removeListener(listener);
    }

    ListView<Item> listView() {
        return list;
    }

    TextField sourceField() {
        return sourceField;
    }

    TextField searchField() {
        return search;
    }

    ComboBox<Show> showBox() {
        return show;
    }

    ComboBox<PriceRange> rangeBox() {
        return range;
    }

    ComboBox<Sort> sortBox() {
        return sort;
    }

    /** One check of the local feed file; does nothing while hidden, minimized, offline from the file or for remote feeds. */
    void pollLocalFeed() {
        if (disposed || !app.stage.isShowing() || app.stage.isIconified() || !service.watchesLocalFile()) return;
        service.background(service::reloadIfLocalChanged);
    }

    void render() {
        if (disposed) return;
        DealsService.State s = service.state();
        Instant now = Instant.now();
        refresh.setDisable(s.loading() || app.dealsFeedSource().isBlank());
        state.setText(stateText(s));
        boolean stale = s.stale(now);
        staleNote.setText(stale ? staleText(s, now) : "");
        if (stale) show(staleNote); else hide(staleNote);
        if (s.status() == DealsService.Status.NOT_CONFIGURED && !s.loading()) showSourcePanel(true);

        List<Item> items = DealsQuery.apply(s.feed(), criteria(), now);
        applyRows(items);
        count.setText(i18n.plural("deals.count", items.size(), items.size()));
        emptyText.setText(emptyText(s));
        renderAttribution(s.feed());
    }

    /** Updates the list in place, so a reload keeps the scroll position and the selected row instead of jumping to the top. */
    private void applyRows(List<Item> items) {
        if (items.equals(rows)) return;
        int common = Math.min(rows.size(), items.size());
        for (int i = 0; i < common; i++) if (!items.get(i).equals(rows.get(i))) rows.set(i, items.get(i));
        if (rows.size() > items.size()) rows.remove(items.size(), rows.size());
        else if (items.size() > rows.size()) rows.addAll(items.subList(rows.size(), items.size()));
    }

    private String stateText(DealsService.State s) {
        if (s.loading() && s.feed() == null) return i18n.t("deals.state.loading");
        String base = switch (s.status()) {
            case NOT_CONFIGURED -> i18n.t("deals.state.notConfigured");
            case LOADING -> i18n.t("deals.state.loading");
            case OK -> i18n.t("deals.state.updated", i18n.formatDateTime(s.lastSuccess()), generated(s)) + validity(s);
            case CACHED -> i18n.t("deals.state.cached", i18n.formatDateTime(s.lastSuccess()), generated(s), problemText(s.problem())) + validity(s);
            case ERROR -> i18n.t("deals.state.error", problemText(s.problem()));
        };
        return s.loading() ? base + " · " + i18n.t("deals.state.refreshing") : base;
    }

    /** When the producer generated the feed (not when GameOrbit loaded it). */
    private String generated(DealsService.State s) {
        return s.feed() == null ? "—" : i18n.formatDateTime(s.feed().generatedAt());
    }

    /** Freshness of the feed by its own validity window: valid until a time, already expired, or none stated. */
    private String validity(DealsService.State s) {
        if (s.feed() == null) return "";
        Instant until = s.feed().staleAfter();
        if (until == null) return " · " + i18n.t("deals.state.noExpiry");
        return " · " + i18n.t(s.feed().expiredAt(Instant.now()) ? "deals.state.expiredAt" : "deals.state.validUntil", i18n.formatDateTime(until));
    }

    private String staleText(DealsService.State s, Instant now) {
        if (s.status() == DealsService.Status.CACHED) return i18n.t("deals.stale.cached");
        return i18n.t("deals.stale.expired", i18n.formatDateTime(s.feed().generatedAt()));
    }

    String problemText(DealsService.Problem p) {
        return i18n.t(enumKey("deals.problem", p));
    }

    private String emptyText(DealsService.State s) {
        if (s.feed() == null) {
            return switch (s.status()) {
                case NOT_CONFIGURED -> i18n.t("deals.empty.notConfigured");
                case ERROR -> i18n.t("deals.empty.error");
                default -> i18n.t("deals.state.loading");
            };
        }
        return i18n.t("deals.empty.filtered");
    }

    /** "Prices provided by GG.deals · Free games provided by GamerPower.com", with the providers' links. */
    private void renderAttribution(DealsFeed feed) {
        String sig = i18n.locale() + "|" + (feed == null ? "" : feed.sources().toString());
        if (sig.equals(renderedAttribution)) return;
        renderedAttribution = sig;
        attribution.getChildren().clear();
        attributionNote.setText(feed == null ? "" : i18n.t("deals.attribution.note"));
        if (feed == null) { hide(attributionNote); return; }
        show(attributionNote);
        for (DealsFeed.Source src : feed.sources()) {
            String key = switch (src.id()) {
                case "ggdeals" -> "deals.attribution.ggdeals";
                case "gamerpower" -> "deals.attribution.gamerpower";
                default -> null;
            };
            if (key == null) continue;
            Hyperlink link = new Hyperlink(i18n.t(key));
            link.getStyleClass().add("deals-attribution-link");
            if (src.url() != null) {
                URI u = src.url();
                link.setOnAction(e -> open(u));
                link.setTooltip(new Tooltip(u.toString()));
            } else {
                link.setDisable(true);
            }
            attribution.getChildren().add(link);
        }
    }

    static Optional<URI> link(Item item) {
        return switch (item) {
            case PriceItem p -> Optional.ofNullable(p.deal().link());
            case GiveawayItem g -> Optional.ofNullable(g.giveaway().link()).or(() -> Optional.ofNullable(g.giveaway().sourcePage()));
        };
    }

    private void open(URI uri) {
        app.work(() -> java.awt.Desktop.getDesktop().browse(uri));
    }

    // ---- texts (package-private for tests) ------------------------------------------------------

    /** Message key for an enum value: {@code prefix.lowercase_name} (checked by DealsI18nTest). */
    static String enumKey(String prefix, Enum<?> value) {
        return prefix + "." + value.name().toLowerCase(Locale.ROOT);
    }

    String kindText(DealsFeed.Kind kind) {
        return i18n.t(enumKey("deals.kind", kind));
    }

    String historicalText(PriceDeal p) {
        if (p.historicalLow() == null) return i18n.t("deals.low.unknown");
        if (p.historicalLowWasFree()) return i18n.t("deals.low.wasFree", DealsQuery.brl(p.historicalLow()));
        return i18n.t("deals.low.value", DealsQuery.brl(p.historicalLow()));
    }

    String endText(Giveaway g) {
        if (g.endsAt() == null) return i18n.t("deals.ends.unknown");
        return i18n.t("deals.ends.at", i18n.formatDateTime(g.endsAt()));
    }

    String sourceName(String attribution) {
        return switch (attribution) {
            case "gamerpower" -> "GamerPower";
            default -> "GG.deals";
        };
    }

    private static void hide(Node n) {
        n.setVisible(false);
        n.setManaged(false);
    }

    private static void show(Node n) {
        n.setVisible(true);
        n.setManaged(true);
    }

    // ---- rows -------------------------------------------------------------------------------------

    private final class DealCell extends ListCell<Item> {
        private final ImageView image = new ImageView();
        private final StackPane thumb = new StackPane();
        private final Label placeholder = new Label();
        private final Label name = label("", "storage-row-name");
        private final FlowPane chips = new FlowPane(6, 4);
        private final Label detail = label("", "muted");
        private final Label price = label("", "deals-price");
        private final Label source = label("", "muted");
        private final Button openButton = tool(i18n.t("deals.action.open"), "external", () -> {
            Item it = getItem();
            if (it != null) link(it).ifPresent(DealsView.this::open);
        });
        private final HBox box;
        private Runnable cancelImage = () -> {};

        DealCell() {
            image.setFitWidth(THUMB_W);
            image.setFitHeight(THUMB_H);
            image.setPreserveRatio(true);
            image.setSmooth(true);
            placeholder.setGraphic(icon("game"));
            thumb.getChildren().addAll(placeholder, image);
            thumb.getStyleClass().add("deals-thumb");
            thumb.setMinSize(THUMB_W, THUMB_H);
            thumb.setPrefSize(THUMB_W, THUMB_H);
            thumb.setMaxSize(THUMB_W, THUMB_H);
            Rectangle clip = new Rectangle(THUMB_W, THUMB_H);
            clip.setArcWidth(12);
            clip.setArcHeight(12);
            thumb.setClip(clip);
            name.setMinWidth(0);
            detail.setMinWidth(0);
            detail.setWrapText(true);
            VBox text = new VBox(3, name, chips, detail);
            text.setMinWidth(0);
            HBox.setHgrow(text, Priority.ALWAYS);
            VBox amount = new VBox(2, price, source);
            amount.setAlignment(Pos.CENTER_RIGHT);
            amount.setMinWidth(Region.USE_PREF_SIZE);
            openButton.setFocusTraversable(false);
            box = row(12, thumb, text, amount, openButton);
            box.setPadding(new Insets(6, 4, 6, 4));
            setText(null);
            setGraphic(null);
            setPrefWidth(0);
        }

        @Override protected void updateItem(Item item, boolean empty) {
            super.updateItem(item, empty);
            cancelImage.run();
            cancelImage = () -> {};
            image.setImage(null);
            placeholder.setVisible(true);
            if (empty || item == null) {
                setGraphic(null);
                setAccessibleText(null);
                return;
            }
            name.setText(item.title());
            chips.getChildren().clear();
            Optional<URI> target = link(item);
            openButton.setDisable(target.isEmpty());
            switch (item) {
                case PriceItem p -> fillPrice(p.deal());
                case GiveawayItem g -> fillGiveaway(g.giveaway());
            }
            chips.setVisible(!chips.getChildren().isEmpty());
            chips.setManaged(chips.isVisible());
            setGraphic(box);
        }

        private void fillPrice(PriceDeal p) {
            price.setText(DealsQuery.brl(p.current()));
            detail.setText(historicalText(p));
            detail.setTooltip(p.historicalLowWasFree() ? new Tooltip(i18n.t("deals.low.wasFree.tip")) : null);
            source.setText(i18n.t("deals.row.source", sourceName(p.attribution())));
            if (p.atHistoricalLow()) chips.getChildren().add(chip(i18n.t("deals.chip.historicalLow"), "deals-chip-low"));
            if (p.stale()) chips.getChildren().add(chip(i18n.t("deals.chip.stale"), "storage-chip"));
            setAccessibleText(i18n.t("deals.row.price.accessible", p.title(), DealsQuery.brl(p.current()), historicalText(p))
                    + (p.atHistoricalLow() ? ". " + i18n.t("deals.chip.historicalLow") : ""));
            if (p.steamAppId() != null) {
                Game g = new Game("steam:" + p.steamAppId(), p.title(), "Steam", "", "", "", false, "", 0, false);
                cancelImage = app.art.load(g, Artwork.Kind.BANNER, "", (int) THUMB_W * 2, this::showImage, null);
            }
        }

        private void fillGiveaway(Giveaway g) {
            price.setText(i18n.t("deals.price.free"));
            String store = g.store() == null || g.store().isBlank() ? "" : g.store() + " · ";
            detail.setText(store + endText(g));
            detail.setTooltip(g.endsAt() == null ? null : new Tooltip(i18n.t("deals.ends.zone.tip")));
            source.setText(i18n.t("deals.row.source", sourceName(g.attribution())));
            chips.getChildren().add(chip(kindText(g.kind()), "deals-chip-" + g.kind().name().toLowerCase(Locale.ROOT).replace('_', '-')));
            if (g.stale()) chips.getChildren().add(chip(i18n.t("deals.chip.stale"), "storage-chip"));
            setAccessibleText(i18n.t("deals.row.giveaway.accessible", g.title(), kindText(g.kind()), store + endText(g)));
            if (g.thumbnail() != null) cancelImage = images.load(g.thumbnail(), (int) THUMB_W * 2, this::showImage);
        }

        private void showImage(Image img) {
            image.setImage(img);
            placeholder.setVisible(false);
        }

        private Label chip(String text, String style) {
            Label l = label(text, "deals-chip");
            l.getStyleClass().add(style);
            return l;
        }
    }
}
