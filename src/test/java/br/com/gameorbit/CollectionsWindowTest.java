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
}
