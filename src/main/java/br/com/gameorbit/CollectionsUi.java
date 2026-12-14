package br.com.gameorbit;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.scene.shape.Circle;
import javafx.scene.paint.Color;

import java.time.Instant;
import java.time.ZoneId;
import java.util.*;

import static br.com.gameorbit.ui.Ui.*;

/**
 * Collections in the sidebar and the actions around them (Beta 6): create, rename, icon and colour, duplicate,
 * pin, reorder, smart rules and delete; games are added by context menu, by dragging cards onto a collection
 * or with the keyboard (context-menu key / Shift+F10 on a card). Collections only reference game ids: deleting
 * a collection never touches games, files or playtime.
 */
final class CollectionsUi {
    /** Game ids carried by a drag from the library (one per line). */
    static final DataFormat GAMES = new DataFormat("application/x-gameorbit-game-ids");
    /** A collection id carried by a drag inside the sidebar (reorder). */
    static final DataFormat COLLECTION = new DataFormat("application/x-gameorbit-collection-id");
    static final String COLLAPSED = "collections.collapsed";

    private final MainWindow app;
    private final BooleanProperty compact;
    private final VBox list = new VBox(2);
    private final VBox section = new VBox(2);
    private final Map<String, Button> buttons = new HashMap<>();
    private final Label header = label("", "section-label");
    private final Button toggle = new Button();
    private final Button create = new Button();
    private long shownVersion = -1, shownCatalog = -1;
    private int shownSessions = -1;
    private Page selected;

    CollectionsUi(MainWindow app, BooleanProperty compact) {
        this.app = app;
        this.compact = compact;
        toggle.getStyleClass().addAll("nav", "collections-toggle");
        toggle.setGraphic(header);
        toggle.setMaxWidth(Double.MAX_VALUE);
        toggle.setOnAction(e -> {
            app.prefer(COLLAPSED, Boolean.toString(!collapsed()));
            applyCollapsed();
        });
        create.getStyleClass().addAll("tool", "collections-add");
        create.setGraphic(icon("add"));
        create.setOnAction(e -> createMenu().show(create, javafx.geometry.Side.RIGHT, 0, 0));
        create.setId("collections-add");
        HBox head = row(4, toggle, create);
        HBox.setHgrow(toggle, Priority.ALWAYS);
        head.visibleProperty().bind(compact.not());
        head.managedProperty().bind(head.visibleProperty());
        VBox.setMargin(head, new Insets(12, 0, 2, 0));
        Separator separator = new Separator();
        separator.visibleProperty().bind(compact);
        separator.managedProperty().bind(compact);
        VBox.setMargin(separator, new Insets(12, 4, 7, 4));
        section.getChildren().addAll(separator, head, list);
        section.setId("collections-section");
        texts();
        applyCollapsed();
    }

    Node node() { return section; }

    boolean collapsed() { return app.flag(COLLAPSED, false); }

    private void applyCollapsed() {
        boolean c = collapsed();
        list.setVisible(!c);
        list.setManaged(!c);
        toggle.setAccessibleText(app.i18n.t(c ? "collections.expand" : "collections.collapse"));
        header.setText(app.i18n.t("collections.title").toUpperCase(app.i18n.locale()) + (c ? "  ▸" : "  ▾"));
    }

    void texts() {
        create.setTooltip(new Tooltip(app.i18n.t("collections.new")));
        create.setAccessibleText(app.i18n.t("collections.new"));
        applyCollapsed();
        shownVersion = -1;
        refresh();
    }

    /** Rebuilds the list when collections, game details or sessions changed (counts of smart collections). */
    void refresh() {
        long version = app.library.collectionsVersion(), catalog = app.library.catalogVersion();
        int sessions = app.library.sessionsCount();
        if (version == shownVersion && catalog == shownCatalog && sessions == shownSessions) return;
        shownVersion = version;
        shownCatalog = catalog;
        shownSessions = sessions;
        buttons.clear();
        list.getChildren().clear();
        Instant now = Instant.now();
        ZoneId zone = ZoneId.systemDefault();
        List<GameCollection> all = app.library.collections();
        if (all.isEmpty()) {
            Label empty = label(app.i18n.t("collections.sidebar.empty"), "muted");
            empty.setWrapText(true);
            empty.setPadding(new Insets(2, 8, 4, 10));
            empty.visibleProperty().bind(compact.not());
            empty.managedProperty().bind(empty.visibleProperty());
            list.getChildren().add(empty);
        }
        for (GameCollection k : all) {
            int count = k.smart()
                    ? app.library.collectionGames(k, now, zone).size()
                    : app.library.manualCollectionGames(k).size();
            list.getChildren().add(entry(k, count));
        }
        select(selected);
    }

    /** Time-based rules (last 7 days...) move with the clock: re-evaluated hourly and when sessions change. */
    void forceRefresh() {
        shownVersion = -1;
        refresh();
    }

    void select(Page page) {
        selected = page;
        buttons.values().forEach(b -> {
            b.getStyleClass().remove("selected");
            if (b.getProperties().get(Label.class) instanceof Label c) c.getStyleClass().remove("on-accent");
        });
        if (page != null && page.kind() == Page.Kind.COLLECTION) {
            Button b = buttons.get(page.collection());
            if (b != null) {
                b.getStyleClass().add("selected");
                if (b.getProperties().get(Label.class) instanceof Label c) c.getStyleClass().add("on-accent");
            }
        }
    }

    private Node entry(GameCollection k, int count) {
        Node glyph = icon(k.smart() ? "filter" : k.icon());
        Circle dot = new Circle(4, Color.web(k.color()));
        StackPane graphic = new StackPane(glyph, dot);
        StackPane.setAlignment(dot, Pos.BOTTOM_RIGHT);
        graphic.setMinSize(20, 20);
        Label countLabel = label(app.i18n.formatInt(count), "collection-count");
        Button b = new Button();
        b.getStyleClass().addAll("nav", "collection-nav");
        if (k.smart()) b.getStyleClass().add("smart");
        if (k.pinned()) b.getStyleClass().add("pinned");
        b.getProperties().put(Label.class, countLabel);
        b.setGraphic(graphic);
        String name = k.name();
        b.textProperty().bind(Bindings.when(compact).then("").otherwise(name));
        b.setMaxWidth(Double.MAX_VALUE);
        b.setMnemonicParsing(false);
        String a11y = app.i18n.plural(k.smart() ? "collections.a11y.smart" : "collections.a11y.manual", count, k.name(), count)
                + (k.pinned() ? " · " + app.i18n.t("collections.a11y.pinned") : "");
        b.setAccessibleText(a11y);
        Tooltip tip = new Tooltip(a11y);
        b.setTooltip(tip);
        b.setOnAction(e -> {
            app.navigate(Page.collection(k.id()));
            app.enter();
        });
        b.setContextMenu(menu(k));
        b.setId("collection-" + k.id());
        // Keyboard reorder: Alt+Up / Alt+Down.
        b.setOnKeyPressed(e -> {
            if (e.isAltDown() && (e.getCode() == KeyCode.UP || e.getCode() == KeyCode.DOWN)) {
                move(k, e.getCode() == KeyCode.UP ? -1 : 1);
                Platform.runLater(() -> { Button again = buttons.get(k.id()); if (again != null) again.requestFocus(); });
                e.consume();
            }
        });
        // Drag a collection onto another to reorder.
        b.setOnDragDetected(e -> {
            Dragboard db = b.startDragAndDrop(TransferMode.MOVE);
            ClipboardContent content = new ClipboardContent();
            content.put(COLLECTION, k.id());
            db.setContent(content);
            e.consume();
        });
        b.setOnDragOver(e -> {
            Dragboard db = e.getDragboard();
            if (db.hasContent(COLLECTION) && !k.id().equals(db.getContent(COLLECTION))) e.acceptTransferModes(TransferMode.MOVE);
            else if (db.hasContent(GAMES) && !k.smart()) e.acceptTransferModes(TransferMode.COPY_OR_MOVE);
            if (e.getAcceptedTransferMode() != null && !b.getStyleClass().contains("drop-target")) b.getStyleClass().add("drop-target");
            e.consume();
        });
        b.setOnDragExited(e -> b.getStyleClass().remove("drop-target"));
        b.setOnDragDropped(e -> {
            Dragboard db = e.getDragboard();
            boolean done = false;
            if (db.hasContent(COLLECTION)) {
                String moving = (String) db.getContent(COLLECTION);
                int target = app.library.collections().indexOf(app.library.collection(k.id()));
                done = app.library.moveCollection(moving, target);
                if (done) changed();
            } else if (db.hasContent(GAMES) && !k.smart()) {
                add(k.id(), ids(db));
                done = true;
            }
            e.setDropCompleted(done);
            e.consume();
        });
        buttons.put(k.id(), b);
        HBox.setHgrow(b, Priority.ALWAYS);
        StackPane wrap = new StackPane(b, countLabel);
        StackPane.setAlignment(countLabel, Pos.CENTER_RIGHT);
        StackPane.setMargin(countLabel, new Insets(0, 8, 0, 0));
        countLabel.setMouseTransparent(true);
        countLabel.visibleProperty().bind(compact.not());
        return wrap;
    }

    static List<String> ids(Dragboard db) {
        Object raw = db.getContent(GAMES);
        if (!(raw instanceof String s) || s.isBlank()) return List.of();
        return Arrays.stream(s.split("\n")).map(String::strip).filter(x -> !x.isEmpty()).distinct().toList();
    }

    /** Adds games to a manual collection and says what happened (none added: they were already there). */
    void add(String collectionId, Collection<String> gameIds) {
        GameCollection k = app.library.collection(collectionId);
        if (k == null || gameIds.isEmpty()) return;
        if (k.smart()) {
            app.statusManager.showTemporaryInfo(() -> app.i18n.t("collections.smart.noManual", k.name()));
            return;
        }
        int added = app.library.addToCollection(collectionId, gameIds);
        if (added > 0) {
            app.statusManager.showSuccess(() -> app.i18n.t(added == 1 ? "collections.added.one" : "collections.added.many", added, k.name()));
            changed();
        } else {
            app.statusManager.showTemporaryInfo(() -> app.i18n.t("collections.added.none", k.name()));
        }
    }

    /** Saves and refreshes everything that shows collections. */
    void changed() {
        app.save();
        refresh();
        app.collectionsChanged();
    }

    private void move(GameCollection k, int delta) {
        int index = app.library.collections().indexOf(app.library.collection(k.id()));
        if (index < 0) return;
        if (app.library.moveCollection(k.id(), index + delta)) changed();
    }

    // ---- menus --------------------------------------------------------------------------------------------

    private static MenuItem item(String text, Runnable action) {
        MenuItem i = new MenuItem(text);
        i.setMnemonicParsing(false);
        i.setOnAction(e -> action.run());
        return i;
    }

    ContextMenu createMenu() {
        ContextMenu m = new ContextMenu(
                item(app.i18n.t("collections.new.manual"), () -> createManual(List.of())),
                item(app.i18n.t("collections.new.smart"), () -> SmartRulesDialog.edit(app, null)));
        Menu presets = new Menu(app.i18n.t("collections.new.preset"));
        for (SmartRules.Preset p : SmartRules.Preset.values()) {
            presets.getItems().add(item(app.i18n.t(p.key), () -> {
                GameCollection k = app.library.createCollection(app.i18n.t(p.key), GameCollection.Kind.SMART, "filter",
                        GameCollection.COLORS.get(app.library.collections().size() % GameCollection.COLORS.size()), p.rules.encode());
                changed();
                app.navigate(Page.collection(k.id()));
            }));
        }
        m.getItems().add(presets);
        return m;
    }

    /** Asks a name and creates a manual collection, optionally with games already in it. */
    GameCollection createManual(Collection<String> gameIds) {
        Optional<String> name = askName("folder",
                app.i18n.t("collections.dialog.new.title"),
                app.i18n.t("collections.dialog.new.subtitle"),
                app.i18n.t("collections.name.default"),
                app.i18n.t("collections.dialog.create"));
        if (name.isEmpty()) return null;
        GameCollection k = app.library.createCollection(name.get(), GameCollection.Kind.MANUAL, "folder",
                GameCollection.COLORS.get(app.library.collections().size() % GameCollection.COLORS.size()), "");
        if (!gameIds.isEmpty()) app.library.addToCollection(k.id(), gameIds);
        changed();
        if (gameIds.isEmpty()) app.navigate(Page.collection(k.id()));
        else app.statusManager.showSuccess(() -> app.i18n.t(gameIds.size() == 1 ? "collections.added.one" : "collections.added.many", gameIds.size(), k.name()));
        return k;
    }

    Optional<String> askName(String iconName, String title, String subtitle, String initial, String confirmLabel) {
        return app.actions.promptText(
                        iconName,
                        title,
                        subtitle,
                        app.i18n.t("collections.name"),
                        initial,
                        app.i18n.t("collections.name.placeholder"),
                        GameCollection.MAX_NAME,
                        confirmLabel)
                .map(GameCollection::cleanName)
                .filter(s -> !s.isEmpty());
    }

    ContextMenu menu(GameCollection k) {
        ContextMenu m = new ContextMenu();
        m.setOnShowing(e -> {
            GameCollection now = app.library.collection(k.id());
            m.getItems().setAll(now == null ? List.of() : menuItems(now));
        });
        m.getItems().add(new MenuItem(""));
        return m;
    }

    private List<MenuItem> menuItems(GameCollection k) {
        List<MenuItem> items = new ArrayList<>();
        items.add(item(app.i18n.t("collections.menu.open"), () -> app.navigate(Page.collection(k.id()))));
        items.add(item(app.i18n.t("collections.menu.rename"), () -> askName(
                "edit",
                app.i18n.t("collections.dialog.rename.title"),
                app.i18n.t("collections.dialog.rename.subtitle"),
                k.name(),
                app.i18n.t("common.save")).ifPresent(n -> {
            if (app.library.renameCollection(k.id(), n)) changed();
        })));
        if (k.smart()) items.add(item(app.i18n.t("collections.menu.rules"), () -> SmartRulesDialog.edit(app, k)));
        Menu iconMenu = new Menu(app.i18n.t("collections.menu.icon"));
        if (!k.smart()) for (String i : GameCollection.ICONS) {
            MenuItem it = item(app.i18n.t(iconKey(i)), () -> { if (app.library.styleCollection(k.id(), i, k.color())) changed(); });
            it.setGraphic(icon(i));
            iconMenu.getItems().add(it);
        }
        Menu colorMenu = new Menu(app.i18n.t("collections.menu.color"));
        for (String c : GameCollection.COLORS) {
            MenuItem it = item(c.toUpperCase(Locale.ROOT), () -> { if (app.library.styleCollection(k.id(), k.icon(), c)) changed(); });
            it.setGraphic(new Circle(6, Color.web(c)));
            colorMenu.getItems().add(it);
        }
        if (!k.smart()) items.add(iconMenu);
        items.add(colorMenu);
        items.add(item(app.i18n.t(k.pinned() ? "collections.menu.unpin" : "collections.menu.pin"), () -> {
            if (app.library.pinCollection(k.id(), !k.pinned())) changed();
        }));
        MenuItem up = item(app.i18n.t("collections.menu.up"), () -> move(k, -1));
        MenuItem down = item(app.i18n.t("collections.menu.down"), () -> move(k, 1));
        int index = app.library.collections().indexOf(k);
        up.setDisable(index <= 0);
        down.setDisable(index >= app.library.collections().size() - 1);
        items.add(up);
        items.add(down);
        items.add(item(app.i18n.t("collections.menu.duplicate"), () -> askName(
                "copy",
                app.i18n.t("collections.dialog.duplicate.title"),
                app.i18n.t("collections.dialog.duplicate.subtitle"),
                GameCollection.cleanName(app.i18n.t("collections.copyName", k.name())),
                app.i18n.t("collections.menu.duplicate")).ifPresent(n -> {
            GameCollection copy = app.library.duplicateCollection(k.id(), n);
            if (copy != null) changed();
        })));
        items.add(new SeparatorMenuItem());
        items.add(item(app.i18n.t("collections.menu.delete"), () -> delete(k)));
        return items;
    }

    void delete(GameCollection k) {
        String body = app.i18n.t(k.smart() ? "collections.delete.bodySmart" : "collections.delete.body", k.name());
        if (!app.actions.confirm(br.com.gameorbit.ui.GameOrbitDialog.Kind.WARNING, "warning", app.i18n.t("collections.delete.title"),
                body, app.i18n.t("collections.menu.delete"), true)) return;
        if (app.library.deleteCollection(k.id())) {
            if (app.page().kind() == Page.Kind.COLLECTION && k.id().equals(app.page().collection())) app.navigate(Page.ALL_GAMES);
            changed();
        }
    }

    /**
     * "Add to collection" for one or more games: one entry per manual collection (checked when every game is
     * already in it; choosing a checked one removes them) and "New collection…".
     */
    Menu addMenu(Collection<String> gameIds) {
        Menu m = new Menu(app.i18n.t("collections.addTo"));
        m.setMnemonicParsing(false);
        List<String> ids = List.copyOf(gameIds);
        for (GameCollection k : app.library.collections()) {
            if (k.smart()) continue;
            boolean all = app.library.collectionContainsAll(k.id(), ids);
            CheckMenuItem it = new CheckMenuItem(k.name());
            it.setMnemonicParsing(false);
            it.setSelected(all);
            it.setOnAction(e -> {
                if (all) {
                    List<String> removed = app.library.removeFromCollection(k.id(), ids);
                    if (!removed.isEmpty()) {
                        changed();
                        app.shelfView().offerUndo(k, removed, null);
                    }
                } else {
                    add(k.id(), ids);
                }
            });
            m.getItems().add(it);
        }
        if (!m.getItems().isEmpty()) m.getItems().add(new SeparatorMenuItem());
        m.getItems().add(item(app.i18n.t("collections.addTo.new"), () -> createManual(ids)));
        return m;
    }

    static String iconKey(String icon) { return "collections.icon." + icon; }
}
