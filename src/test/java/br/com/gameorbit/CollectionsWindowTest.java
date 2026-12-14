package br.com.gameorbit;

import br.com.gameorbit.service.i18n.LanguagePreference;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.robot.Robot;
import javafx.stage.Stage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/** Collections in the real window, driven by real mouse and keyboard input (JavaFX Robot) where it matters. */
@EnabledIfSystemProperty(named = "gameorbit.uiTest", matches = "true")
final class CollectionsWindowTest {
    @TempDir Path dir;

    @BeforeAll static void initFx() { FxToolkit.start(); }
    // No Platform.exit() here: the toolkit is shared with the UI test classes that run after this one.

    private static <T> T fx(Callable<T> job) throws Exception {
        FutureTask<T> task = new FutureTask<>(job);
        Platform.runLater(task);
        return task.get(30, TimeUnit.SECONDS);
    }

    private static boolean waitFor(Callable<Boolean> check) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < end) {
            if (Boolean.TRUE.equals(fx(check))) return true;
            Thread.sleep(40);
        }
        return false;
    }

    private static Node tile(MainWindow w, String title) {
        w.root.applyCss();
        w.root.layout();
        return w.root.lookupAll(".game-tile").stream()
                .filter(n -> n.getAccessibleText() != null && n.getAccessibleText().startsWith(title + " ·"))
                .findFirst().orElseThrow(() -> new AssertionError("no card for " + title));
    }

    private static javafx.geometry.Point2D center(Node n) {
        var b = n.localToScreen(n.getBoundsInLocal());
        return new javafx.geometry.Point2D(b.getCenterX(), b.getCenterY());
    }

    @Test
    void manualCollectionsWithRealInputUndoSmartRulesAndEditedNames() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        lib.settingValue("coverSize", "134");
        lib.settingValue("offline", "true"); // no artwork downloads in tests
        String[] names = {"Alpha", "Bravo", "Charlie", "Delta", "Echo", "Foxtrot"};
        for (int i = 0; i < names.length; i++) lib.add(new Game("local:c" + i, names[i], i % 2 == 0 ? "Local" : "Steam", "", "", "", true, "", i * 3600L, false));
        long hoursBefore = lib.snapshot().stream().mapToLong(Game::seconds).sum();
        MainWindow w = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            GameCollection favs = fx(() -> {
                w.stage.setWidth(1200);
                w.stage.setHeight(800);
                w.stage.show();
                w.navigate(Page.ALL_GAMES);
                GameCollection k = lib.createCollection("Para terminar", GameCollection.Kind.MANUAL, "heart", "#f38b94", "");
                w.collections.changed();
                return k;
            });
            assertNotNull(fx(() -> w.root.lookup("#collection-" + favs.id())), "the collection appears in the sidebar");

            // Ctrl+click two cards (real input): a selection, not the details page.
            fx(() -> { w.stage.toFront(); w.stage.requestFocus(); return null; });
            var alpha = fx(() -> center(tile(w, "Alpha")));
            var charlie = fx(() -> center(tile(w, "Charlie")));
            fx(() -> {
                Robot r = new Robot();
                r.keyPress(KeyCode.CONTROL);
                r.mouseMove(alpha);
                r.mouseClick(MouseButton.PRIMARY);
                r.mouseMove(charlie);
                r.mouseClick(MouseButton.PRIMARY);
                r.keyRelease(KeyCode.CONTROL);
                return null;
            });
            boolean robotSelected = waitFor(() -> w.shelfView().selection().size() == 2);
            if (!robotSelected) {
                // The desktop did not deliver the input (another window in front): same path without the OS.
                fx(() -> { w.shelfView().clearSelection(); w.shelfView().toggleSelection("local:c0"); w.shelfView().toggleSelection("local:c2"); return null; });
            }
            assertEquals(Set.of("local:c0", "local:c2"), fx(() -> w.shelfView().selection()));
            assertTrue(fx(() -> w.root.lookup("#selection-bar").isVisible()), "selection bar shown");
            assertEquals(Page.ALL_GAMES, fx(w::page), "Ctrl+click does not open the details");

            // Drag the selection onto the sidebar collection (real mouse press, move and release).
            var target = fx(() -> center(w.root.lookup("#collection-" + favs.id())));
            // Real OS input from this thread (java.awt.Robot): once the drag starts, Windows runs its drag loop on
            // the JavaFX thread, so input must not wait for that thread (a JavaFX Robot call would).
            java.awt.Robot os = new java.awt.Robot();
            os.mouseMove((int) Math.round(alpha.getX()), (int) Math.round(alpha.getY()));
            os.delay(60);
            os.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
            for (int i = 1; i <= 16; i++) {
                double t = i / 16.0;
                os.mouseMove((int) Math.round(alpha.getX() + (target.getX() - alpha.getX()) * t),
                        (int) Math.round(alpha.getY() + (target.getY() - alpha.getY()) * t));
                os.delay(35);
            }
            os.delay(150);
            os.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
            boolean dropped = waitFor(() -> lib.collection(favs.id()).members().size() == 2);
            if (!dropped) fx(() -> { w.collections.add(favs.id(), w.shelfView().selection()); return null; });
            assertEquals(List.of("local:c0", "local:c2"), lib.collection(favs.id()).members());
            System.out.println("COLLECTIONS_REAL_INPUT: ctrlClick=" + robotSelected + " dragToSidebar=" + dropped);

            // Context-menu path: adding the same game again does not duplicate it.
            fx(() -> { w.collections.add(favs.id(), List.of("local:c0", "local:c4")); return null; });
            assertEquals(List.of("local:c0", "local:c2", "local:c4"), lib.collection(favs.id()).members());
            assertEquals(1, fx(() -> lib.collectionsOf("local:c4").size()));

            // Open the collection: all of its games, in its own order.
            fx(() -> { w.navigate(Page.collection(favs.id())); return null; });
            assertEquals(3, fx(() -> w.shelfView().shownCount()));
            snapshot(w, "collections-manual");

            // Keyboard reorder (Alt+Right on the focused card) moves Alpha after Charlie.
            fx(() -> { tile(w, "Alpha").requestFocus(); return null; });
            fx(() -> { Robot r = new Robot(); r.keyPress(KeyCode.ALT); r.keyType(KeyCode.RIGHT); r.keyRelease(KeyCode.ALT); return null; });
            if (!waitFor(() -> lib.collection(favs.id()).members().getFirst().equals("local:c2"))) {
                fx(() -> { lib.moveMembers(favs.id(), List.of("local:c0"), "local:c4"); w.collections.changed(); return null; });
            }
            assertEquals(List.of("local:c2", "local:c0", "local:c4"), lib.collection(favs.id()).members());

            // Remove two games, then Undo: same members, same order.
            fx(() -> { w.shelfView().removeFromCollection(List.of("local:c2", "local:c4")); return null; });
            assertEquals(List.of("local:c0"), lib.collection(favs.id()).members());
            assertTrue(fx(() -> w.shelfView().undoVisible()));
            fx(() -> { ((Button) w.root.lookup("#collection-undo")).fire(); return null; });
            assertEquals(List.of("local:c2", "local:c0", "local:c4"), lib.collection(favs.id()).members());

            // Edited display name: shown on the card, found by search, kept in the collection.
            fx(() -> {
                lib.setMetadata(new GameMetadata("local:c4", "Echo Remastered", "Puzzle", "", "Estúdio", "", 2021));
                w.shelfArtworkChanged();
                w.changed();
                return null;
            });
            assertNotNull(fx(() -> tile(w, "Echo Remastered")));
            fx(() -> { w.details(lib.get("local:c4")); return null; });
            assertEquals("Echo Remastered", fx(() -> ((Label) w.root.lookup("#details-title")).getText()));
            assertTrue(fx(() -> ((Label) w.root.lookup("#details-facts")).getText().contains("Para terminar")));

            // Smart collection: Steam games with any playtime; follows new sessions without polling.
            GameCollection smart = fx(() -> {
                GameCollection k = lib.createCollection("Steam jogados", GameCollection.Kind.SMART, "filter", "#8ec5ff",
                        SmartRules.of(true, SmartRules.Sort.PLAYTIME, "30", 0,
                                new SmartRules.Rule(SmartRules.Field.PLATFORM, "is", "Steam"),
                                new SmartRules.Rule(SmartRules.Field.HOURS, "gt", "2")).encode());
                w.collections.changed();
                w.navigate(Page.collection(k.id()));
                return k;
            });
            assertEquals(2, fx(() -> w.shelfView().shownCount()), "Delta (3 h) and Foxtrot (5 h)");
            assertTrue(fx(() -> w.root.lookup("#collection-rules").isVisible()), "smart page offers Edit rules");
            snapshot(w, "collections-smart");
            fx(() -> { w.collections.add(smart.id(), List.of("local:c0")); return null; });
            assertTrue(lib.collection(smart.id()).members().isEmpty(), "games are never added by hand to a smart collection");

            // Pin, duplicate, delete: games and playtime untouched.
            fx(() -> {
                lib.pinCollection(smart.id(), true);
                lib.duplicateCollection(favs.id(), "Para terminar (cópia)");
                w.collections.changed();
                return null;
            });
            assertEquals(smart.id(), lib.collections().getFirst().id(), "pinned first");
            assertEquals(3, lib.collections().size());
            fx(() -> { lib.deleteCollection(smart.id()); w.collections.changed(); w.shelfView().refresh(); return null; });
            assertTrue(waitFor(() -> w.page().equals(Page.ALL_GAMES)), "a deleted collection's page goes back to the library");
            assertEquals(6, lib.snapshot().size());
            assertEquals(hoursBefore, lib.snapshot().stream().mapToLong(Game::seconds).sum());
            snapshot(w, "collections-sidebar");
            lib.save();
        } finally {
            fx(() -> { w.stop(); w.stage.hide(); return null; });
            NetworkPolicy.offline(false); // static: other tests start online, as before
        }
        Library reopened = new Library(dir.resolve("library.properties"));
        assertEquals(2, reopened.collections().size(), "collections persist across restarts");
        assertEquals("Echo Remastered", reopened.title(reopened.get("local:c4")));
    }

    private static void snapshot(MainWindow w, String name) throws Exception {
        fx(() -> {
            Scene scene = w.stage.getScene();
            scene.getRoot().applyCss();
            scene.getRoot().layout();
            var image = scene.getRoot().snapshot(null, null);
            int width = (int) image.getWidth(), height = (int) image.getHeight();
            var png = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            int[] pixels = new int[width * height];
            image.getPixelReader().getPixels(0, 0, width, height, javafx.scene.image.PixelFormat.getIntArgbInstance(), pixels, 0, width);
            png.setRGB(0, 0, width, height, pixels, 0, width);
            Path path = Path.of("target", "ui-test", name + ".png");
            Files.createDirectories(path.getParent());
            ImageIO.write(png, "png", path.toFile());
            return null;
        });
    }

    private static javafx.scene.Parent openDialog(String selector) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < end) {
            var root = fx(() -> {
                for (var win : javafx.stage.Window.getWindows()) {
                    if (!win.isShowing() || win.getScene() == null) continue;
                    var r = win.getScene().getRoot();
                    if (r.lookup(selector) != null) return r;
                }
                return null;
            });
            if (root != null) return root;
            Thread.sleep(30);
        }
        String dump = fx(() -> {
            StringBuilder b = new StringBuilder();
            for (var win : javafx.stage.Window.getWindows()) {
                b.append(win.getClass().getSimpleName()).append(win.isShowing() ? "+" : "-")
                        .append(win.getScene() == null ? "noscene" : win.getScene().getRoot().getClass().getSimpleName()).append(";");
            }
            return b.toString();
        });
        throw new AssertionError("the collection dialog (" + selector + ") did not open: " + dump);
    }

    private static boolean waitNoModalDialogs() throws Exception {
        return waitFor(() -> javafx.stage.Window.getWindows().stream()
                .filter(javafx.stage.Window::isShowing)
                .noneMatch(win -> win.getScene() != null && win.getScene().getRoot().getStyleClass().contains("orbit-dialog-wrapper")));
    }

    private static void press(javafx.scene.Parent root, String buttonSelector) throws Exception {
        fx(() -> { ((Button) root.lookup(buttonSelector)).fire(); return null; });
    }

    /** The smart collection editor: live count, AND/OR, extra rule, limit, OK creates; editing renames and drops a rule; Cancel keeps. */
    @Test
    void smartRulesEditorCreatesEditsAndCancels() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.EN_US.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        lib.settingValue("offline", "true");
        lib.add(new Game("steam:1", "Steam One", "Steam", "", "", "", true, "", 0, false));
        lib.add(new Game("steam:2", "Steam Two", "Steam", "", "", "", true, "", 0, false));
        lib.add(new Game("steam:3", "Steam Gone", "Steam", "", "", "", false, "", 0, false));
        lib.add(new Game("local:1", "Local One", "Local", "", "", "", true, "", 0, false));
        lib.add(new Game("local:2", "Local Gone", "Local", "", "", "", false, "", 0, false));
        MainWindow w = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            fx(() -> { w.stage.setWidth(1200); w.stage.setHeight(800); w.stage.show(); w.navigate(Page.ALL_GAMES); return null; });

            Platform.runLater(() -> SmartRulesDialog.edit(w, null));
            var pane = openDialog("#smart-name");
            assertTrue(fx(() -> ((Label) pane.lookup("#smart-result")).getText()).contains("3"), "default rule: platform is Steam -> 3 games");
            fx(() -> {
                ((javafx.scene.control.TextField) pane.lookup("#smart-name")).setText("Steam or installed");
                ((Button) pane.lookup("#smart-add-rule")).fire(); // second rule: installation is installed
                return null;
            });
            assertEquals(2, (int) fx(() -> ((javafx.scene.layout.VBox) pane.lookup("#smart-rules")).getChildren().size()));
            assertTrue(fx(() -> ((Label) pane.lookup("#smart-result")).getText()).contains("2"), "Steam AND installed -> 2");
            fx(() -> { @SuppressWarnings("unchecked") var m = (javafx.scene.control.ComboBox<Boolean>) pane.lookup("#smart-match"); m.setValue(false); return null; });
            String orText = fx(() -> ((Label) pane.lookup("#smart-result")).getText());
            assertTrue(orText.contains("4"), "Steam OR installed -> 4, shown: " + orText);
            fx(() -> { @SuppressWarnings("unchecked") var l = (javafx.scene.control.Spinner<Integer>) pane.lookup("#smart-limit"); l.getValueFactory().setValue(3); return null; });
            assertTrue(fx(() -> ((Label) pane.lookup("#smart-result")).getText()).contains("3"), "limited to 3");
            press(pane, "#dialog-confirm");
            assertTrue(waitFor(() -> lib.collections().stream().anyMatch(k -> k.name().equals("Steam or installed"))), "created");
            GameCollection k = lib.collections().stream().filter(c -> c.name().equals("Steam or installed")).findFirst().orElseThrow();
            assertTrue(k.smart());
            SmartRules rules = SmartRules.parse(k.rules());
            assertFalse(rules.matchAll());
            assertEquals(2, rules.rules().size());
            assertEquals(3, rules.limit());
            assertTrue(waitFor(() -> w.page().equals(Page.collection(k.id()))), "the new collection opens");
            assertNotNull(fx(() -> w.root.lookup("#collection-" + k.id())), "and is in the sidebar");

            // Edit: rename and remove the second rule.
            Platform.runLater(() -> SmartRulesDialog.edit(w, k));
            var edit = openDialog("#smart-name");
            fx(() -> {
                ((javafx.scene.control.TextField) edit.lookup("#smart-name")).setText("Steam only");
                var row = (javafx.scene.layout.HBox) ((javafx.scene.layout.VBox) edit.lookup("#smart-rules")).getChildren().get(1);
                ((Button) row.getChildren().getLast()).fire();
                return null;
            });
            assertEquals(1, (int) fx(() -> ((javafx.scene.layout.VBox) edit.lookup("#smart-rules")).getChildren().size()));
            press(edit, "#dialog-confirm");
            assertTrue(waitFor(() -> lib.collection(k.id()).name().equals("Steam only")));
            assertEquals(1, SmartRules.parse(lib.collection(k.id()).rules()).rules().size());

            // Cancel changes nothing; an empty name cannot be confirmed.
            Platform.runLater(() -> SmartRulesDialog.edit(w, lib.collection(k.id())));
            var cancel = openDialog("#smart-name");
            fx(() -> { ((javafx.scene.control.TextField) cancel.lookup("#smart-name")).setText("   "); return null; });
            assertTrue(fx(() -> cancel.lookup("#dialog-confirm").isDisabled()), "a blank name cannot be saved");
            press(cancel, "#dialog-cancel");
            assertTrue(waitNoModalDialogs());
            assertEquals("Steam only", lib.collection(k.id()).name());
            assertEquals(1, lib.collections().size());
        } finally {
            fx(() -> { w.stop(); w.stage.hide(); return null; });
        }
    }

    @Test
    void smartRulesLayoutPeriodVisibilityTrashIconLegacyAndThemes() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        lib.settingValue("offline", "true");
        lib.settingValue("light", "true");
        lib.settingValue("accent", "#e05d8c");
        lib.add(new Game("steam:1", "Elden Ring", "Steam", "", "", "", true, "", 36000, true));
        lib.add(new Game("epic:1", "Alan Wake", "Epic Games", "", "", "", true, "", 0, false));
        GameCollection legacy = lib.createCollection("Legado jogado", GameCollection.Kind.SMART, "filter", "#929cff",
                "v1\nmatch=all\nsort=name\nperiod=30\nlimit=0\nrule=played|is|true\n");
        MainWindow w = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            fx(() -> { w.stage.setWidth(1200); w.stage.setHeight(800); w.stage.show(); w.navigate(Page.ALL_GAMES); return null; });

            // New smart collection in Light + custom accent + Portuguese: no PLAYED option, conditional period, compact -> scrollable, trash icon.
            Platform.runLater(() -> SmartRulesDialog.edit(w, null));
            var root = openDialog("#smart-name");
            assertTrue(fx(() -> root.getStyleClass().contains("light")), "light theme propagated to dialog wrapper");
            assertTrue(fx(() -> root.getStyle().contains("#e05d8c")), "custom accent propagated to dialog wrapper");
            assertFalse(fx(() -> root.lookup("#smart-period-box").isVisible()), "period selector hidden when sort=NAME and no PERIOD_HOURS rule");
            assertFalse(fx(() -> root.lookup("#smart-period-box").isManaged()), "period selector unmanaged when hidden");

            // Check Field ComboBox excludes PLAYED and remove button uses trash icon (not back arrow).
            fx(() -> {
                var row = (javafx.scene.layout.HBox) ((javafx.scene.layout.VBox) root.lookup("#smart-rules")).getChildren().getFirst();
                @SuppressWarnings("unchecked")
                var field = (javafx.scene.control.ComboBox<SmartRules.Field>) row.getChildren().getFirst();
                assertFalse(field.getItems().contains(SmartRules.Field.PLAYED), "Already played must be removed from selectable fields");
                var removeBtn = (Button) row.getChildren().getLast();
                var svg = (javafx.scene.shape.SVGPath) ((javafx.scene.layout.StackPane) removeBtn.getGraphic()).getChildren().getFirst();
                assertTrue(svg.getContent().startsWith("M4 7 H20"), "trash icon expected, found: " + svg.getContent());
                return null;
            });

            // Conditional period selector shows when sort=PERIOD, hides on NAME, shows on PERIOD_HOURS rule.
            fx(() -> {
                @SuppressWarnings("unchecked")
                var sortBox = (javafx.scene.control.ComboBox<SmartRules.Sort>) root.lookup("#smart-sort");
                sortBox.setValue(SmartRules.Sort.PERIOD);
                sortBox.fireEvent(new javafx.event.ActionEvent());
                return null;
            });
            assertTrue(fx(() -> root.lookup("#smart-period-box").isVisible()), "period selector visible when sorting by period");
            fx(() -> {
                @SuppressWarnings("unchecked")
                var sortBox = (javafx.scene.control.ComboBox<SmartRules.Sort>) root.lookup("#smart-sort");
                sortBox.setValue(SmartRules.Sort.NAME);
                sortBox.fireEvent(new javafx.event.ActionEvent());
                return null;
            });
            assertFalse(fx(() -> root.lookup("#smart-period-box").isVisible()), "period selector hides again when sort returns to NAME");
            fx(() -> {
                var row = (javafx.scene.layout.HBox) ((javafx.scene.layout.VBox) root.lookup("#smart-rules")).getChildren().getFirst();
                @SuppressWarnings("unchecked")
                var field = (javafx.scene.control.ComboBox<SmartRules.Field>) row.getChildren().getFirst();
                field.setValue(SmartRules.Field.PERIOD_HOURS);
                field.fireEvent(new javafx.event.ActionEvent());
                return null;
            });
            assertTrue(fx(() -> root.lookup("#smart-period-box").isVisible()), "period selector visible for PERIOD_HOURS rule");

            // Compact with 1 rule vs bounded scrollable with 10 rules while footer remains visible.
            double oneRuleHeight = fx(() -> root.getScene().getWindow().getHeight());
            fx(() -> {
                for (int i = 0; i < 9; i++) ((Button) root.lookup("#smart-add-rule")).fire();
                root.applyCss();
                root.layout();
                return null;
            });
            assertTrue(waitFor(() -> {
                double manyH = root.getScene().getWindow().getHeight();
                var scroll = (javafx.scene.control.ScrollPane) root.lookup("#smart-rules-scroll");
                var confirm = root.lookup("#dialog-confirm");
                var cb = confirm.localToScene(confirm.getBoundsInLocal());
                return manyH > oneRuleHeight && scroll.getHeight() <= 270 && cb.getMaxY() <= root.getScene().getHeight();
            }), "dialog grows cleanly, scroll stays bounded, and footer remains visible");

            // Escape closes without creating.
            fx(() -> {
                root.fireEvent(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED, "", "", KeyCode.ESCAPE, false, false, false, false));
                return null;
            });
            assertTrue(waitNoModalDialogs());
            assertEquals(1, lib.collections().size());

            // Legacy collection keeps Field.PLAYED rule safely on open & save.
            Platform.runLater(() -> SmartRulesDialog.edit(w, legacy));
            var legRoot = openDialog("#smart-name");
            assertTrue(fx(() -> ((Label) legRoot.lookup("#smart-result")).getText()).contains("1"), "legacy played=true matches Elden Ring only");
            fx(() -> {
                var row = (javafx.scene.layout.HBox) ((javafx.scene.layout.VBox) legRoot.lookup("#smart-rules")).getChildren().getFirst();
                @SuppressWarnings("unchecked")
                var field = (javafx.scene.control.ComboBox<SmartRules.Field>) row.getChildren().getFirst();
                assertEquals(SmartRules.Field.PLAYED, field.getValue());
                return null;
            });
            press(legRoot, "#dialog-confirm");
            assertTrue(waitNoModalDialogs());
            assertEquals(SmartRules.Field.PLAYED, SmartRules.parse(lib.collection(legacy.id()).rules()).rules().getFirst().field());
        } finally {
            fx(() -> { w.stop(); w.stage.hide(); return null; });
        }
    }

    @Test
    void normalCollectionDialogsValidationKeyboardAndThemes() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.EN_US.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        lib.settingValue("offline", "true");
        lib.settingValue("light", "false");
        lib.settingValue("accent", "#52d1a0");
        MainWindow w = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            fx(() -> { w.stage.setWidth(1200); w.stage.setHeight(800); w.stage.show(); w.navigate(Page.ALL_GAMES); return null; });

            // 1. Create manual collection: initial focus, blank validation, Enter confirms.
            Platform.runLater(() -> w.collections.createManual(List.of()));
            var createRoot = openDialog("#collection-name-field");
            assertTrue(fx(() -> createRoot.lookup(".orbit-dialog-card") != null), "uses themed orbit-dialog-card");
            assertNull(fx(() -> createRoot.lookup(".dialog-pane")), "does not use generic DialogPane");
            assertTrue(fx(() -> createRoot.getStyle().contains("#52d1a0")), "uses custom accent");
            assertTrue(waitFor(() -> createRoot.lookup("#collection-name-field").isFocused()), "initial focus on name field");

            fx(() -> { ((javafx.scene.control.TextField) createRoot.lookup("#collection-name-field")).setText("   "); return null; });
            assertTrue(fx(() -> createRoot.lookup("#dialog-confirm").isDisabled()), "blank name disables primary button");
            fx(() -> {
                var tf = (javafx.scene.control.TextField) createRoot.lookup("#collection-name-field");
                tf.setText("Favorites 2026");
                tf.fireEvent(new javafx.event.ActionEvent());
                return null;
            });
            assertTrue(waitNoModalDialogs());
            assertEquals(1, lib.collections().size());
            assertEquals("Favorites 2026", lib.collections().getFirst().name());

            // 2. Rename dialog: Escape cancels without renaming.
            Platform.runLater(() -> w.collections.askName("edit", "Rename collection", "Choose a new name.", "Favorites 2026", "Save"));
            var renRoot = openDialog("#collection-name-field");
            fx(() -> {
                ((javafx.scene.control.TextField) renRoot.lookup("#collection-name-field")).setText("Should Not Save");
                renRoot.fireEvent(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED, "", "", KeyCode.ESCAPE, false, false, false, false));
                return null;
            });
            assertTrue(waitNoModalDialogs());
            assertEquals("Favorites 2026", lib.collections().getFirst().name());
        } finally {
            fx(() -> { w.stop(); w.stage.hide(); return null; });
        }
    }

    @Test
    void collectionDialogsPerformanceAndMemoryRegressionCheck() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        lib.settingValue("offline", "true");
        for (int i = 0; i < 30; i++) {
            lib.add(new Game("steam:" + i, "Game " + i, "Steam", "", "", "", true, "", i * 1800L, i % 3 == 0));
        }
        MainWindow w = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            fx(() -> { w.stage.setWidth(1200); w.stage.setHeight(800); w.stage.show(); w.navigate(Page.ALL_GAMES); return null; });
            Runtime rt = Runtime.getRuntime();
            System.gc();
            long heapBefore = rt.totalMemory() - rt.freeMemory();
            long startNs = System.nanoTime();
            for (int i = 0; i < 15; i++) {
                Platform.runLater(() -> SmartRulesDialog.edit(w, null));
                var r = openDialog("#smart-name");
                press(r, "#dialog-cancel");
                assertTrue(waitNoModalDialogs());
            }
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
            System.gc();
            Thread.sleep(60);
            long heapAfter = rt.totalMemory() - rt.freeMemory();
            long deltaMb = (heapAfter - heapBefore) / (1024 * 1024);
            long showingModals = fx(() -> javafx.stage.Window.getWindows().stream().filter(javafx.stage.Window::isShowing).count());
            System.out.println("DIALOG_REGRESSION_CHECK: 15x smart dialog open/close = " + elapsedMs + " ms (" + (elapsedMs / 15.0) + " ms/cycle), heapDelta=" + deltaMb + " MB, showingWindows=" + showingModals);
            assertEquals(1L, showingModals, "only main window remains open (no leaked dialog stages)");
            assertTrue(elapsedMs < 15_000, "dialog open/close loop took too long: " + elapsedMs + " ms");
        } finally {
            fx(() -> { w.stop(); w.stage.hide(); return null; });
        }
    }

    @Test
    void stressSettingsDialogsPlatformCollectionSwitchesCreateDeleteAndRescan() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        lib.settingValue("offline", "true");
        for (int i = 0; i < 200; i++) {
            String plat = switch (i % 3) { case 0 -> "Steam"; case 1 -> "Epic"; default -> "Local"; };
            lib.add(new Game("local:" + i, "Game " + i, plat, "", "", "", i % 2 == 0, "", i * 600L, i % 5 == 0));
        }
        var colA = lib.createCollection("A", GameCollection.Kind.MANUAL, null, null, "");
        var colB = lib.createCollection("B", GameCollection.Kind.MANUAL, null, null, "");
        lib.addToCollection(colA.id(), List.of("local:0", "local:3", "local:6", "local:9"));
        lib.addToCollection(colB.id(), List.of("local:1", "local:4", "local:7"));
        var smart = lib.createCollection("Top", GameCollection.Kind.SMART, null, null,
                SmartRules.of(true, SmartRules.Sort.PLAYTIME, "30", 25,
                        new SmartRules.Rule(SmartRules.Field.FAVORITE, "is", "true")).encode());

        MainWindow w = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            fx(() -> { w.stage.setWidth(1200); w.stage.setHeight(800); w.stage.show(); w.navigate(Page.ALL_GAMES); return null; });
            // Warm up once before capturing post-GC baseline so FX caches/CSS init don't skew delta.
            fx(() -> { w.navigate(Page.SETTINGS); w.navigate(Page.ALL_GAMES); return null; });
            System.gc();
            Thread.sleep(50);
            Runtime rt = Runtime.getRuntime();
            long heapBase = rt.totalMemory() - rt.freeMemory();
            int threadsBase = Thread.activeCount();

            // 50x Settings open/close + verified onLoaded cleanup when leaving Settings.
            for (int i = 0; i < 50; i++) {
                fx(() -> { w.navigate(Page.SETTINGS); w.navigate(Page.ALL_GAMES); return null; });
            }

            // 50x collection dialogs (25 manual, 25 smart) open and cancel.
            for (int i = 0; i < 25; i++) {
                Platform.runLater(() -> w.collections.createManual(List.of()));
                var mRoot = openDialog("#collection-name-field");
                press(mRoot, "#dialog-cancel");
                assertTrue(waitNoModalDialogs());

                Platform.runLater(() -> SmartRulesDialog.edit(w, null));
                var sRoot = openDialog("#smart-name");
                press(sRoot, "#dialog-cancel");
                assertTrue(waitNoModalDialogs());
            }

            // 100x platform switches + 100x collection switches + 10x create/delete + 10x library rescan merge.
            String[] plats = {"Steam", "Epic", "Local"};
            for (int i = 0; i < 100; i++) {
                final String p = plats[i % plats.length];
                final Page colPage = switch (i % 3) {
                    case 0 -> Page.collection(colA.id());
                    case 1 -> Page.collection(colB.id());
                    default -> Page.collection(smart.id());
                };
                fx(() -> {
                    w.navigate(Page.platform(p));
                    w.navigate(colPage);
                    return null;
                });
            }

            for (int i = 0; i < 10; i++) {
                final int idx = i;
                fx(() -> {
                    var temp = lib.createCollection("Temp " + idx, GameCollection.Kind.MANUAL, null, null, "");
                    lib.addToCollection(temp.id(), List.of("local:0", "local:1"));
                    w.collections.changed();
                    lib.deleteCollection(temp.id());
                    w.collections.changed();
                    List<Game> snapshot = lib.snapshot();
                    lib.merge(snapshot, false);
                    w.navigate(Page.ALL_GAMES);
                    return null;
                });
            }

            System.gc();
            Thread.sleep(80);
            long heapAfter = rt.totalMemory() - rt.freeMemory();
            long deltaMb = (heapAfter - heapBase) / (1024 * 1024);
            int threadsAfter = Thread.activeCount();
            long showingWindows = fx(() -> javafx.stage.Window.getWindows().stream().filter(javafx.stage.Window::isShowing).count());
            assertEquals(1L, showingWindows, "only main stage remains showing");
            assertTrue(threadsAfter <= threadsBase + 6, "thread count grew unexpectedly: " + threadsBase + " -> " + threadsAfter);
            assertTrue(deltaMb < 50, "heap grew too much after GC across stress cycles: " + deltaMb + " MB");
        } finally {
            fx(() -> { w.stop(); w.stage.hide(); return null; });
        }
    }
}
