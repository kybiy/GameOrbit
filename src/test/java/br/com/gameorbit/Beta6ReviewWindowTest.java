package br.com.gameorbit;

import br.com.gameorbit.appearance.AppearanceSettings;
import br.com.gameorbit.service.i18n.LanguagePreference;
import javafx.application.Platform;
import javafx.css.PseudoClass;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.image.ImageView;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/** Regressions for the defects found by the Beta 6 R4 code review, in the real window. */
@EnabledIfSystemProperty(named = "gameorbit.uiTest", matches = "true")
final class Beta6ReviewWindowTest {
    @TempDir Path dir;

    @BeforeAll static void initFx() { FxToolkit.start(); }

    private static <T> T fx(Callable<T> job) throws Exception {
        FutureTask<T> task = new FutureTask<>(job);
        Platform.runLater(task);
        return task.get(30, TimeUnit.SECONDS);
    }

    private static boolean waitFor(Callable<Boolean> check) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < end) {
            if (Boolean.TRUE.equals(fx(check))) return true;
            Thread.sleep(40);
        }
        return false;
    }

    private Library library() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.EN_US.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        lib.settingValue("offline", "true");
        for (int i = 0; i < 6; i++) lib.add(new Game("local:r" + i, "Game " + i, "Local", "", "", "", true, "", 0, false));
        return lib;
    }

    private Path png(String name, int w, int h) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setColor(new java.awt.Color(0x2b, 0x5c, 0x8a));
        g.fillRect(0, 0, w, h);
        g.dispose();
        Path file = Files.createDirectories(dir.resolve("pics")).resolve(name);
        ImageIO.write(img, "png", file.toFile());
        return file;
    }

    private static AppearancePanel openSettings(MainWindow w) {
        w.navigate(Page.SETTINGS);
        w.root.applyCss();
        w.root.layout();
        return (AppearancePanel) w.root.lookup("#appearance-panel").getProperties().get(AppearancePanel.class);
    }

    private static ImageView thumbnail(MainWindow w) {
        return (ImageView) w.root.lookup(".appearance-preview").lookup(".image-view");
    }

    private static void close(MainWindow w) throws Exception {
        fx(() -> { w.stop(); w.stage.hide(); return null; });
        assertTrue(w.appearance.awaitClosed(), "the decoder thread ended"); // it may still be reading a file of the temporary folder
    }

    @Test void cancelRestoresTheWallpaperThumbnail() throws Exception {
        Library lib = library();
        Path picture = png("a.png", 640, 360);
        MainWindow w = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            fx(() -> { w.stage.show(); openSettings(w).importWallpaper(picture); return null; });
            assertTrue(waitFor(() -> thumbnail(w).getImage() != null), "the thumbnail follows the preview");
            fx(() -> { ((Button) w.root.lookup("#appearance-cancel")).fire(); return null; });
            assertTrue(waitFor(() -> thumbnail(w).getImage() == null), "Cancel goes back to no wallpaper, thumbnail included");
        } finally { close(w); }
    }

    @Test void importFinishedAfterLeavingSettingsChangesNothing() throws Exception {
        Library lib = library();
        Path picture = png("late.png", 1200, 700);
        MainWindow w = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            fx(() -> {
                w.stage.show();
                openSettings(w).importWallpaper(picture);
                w.navigate(Page.ALL_GAMES); // the copy is still running
                return null;
            });
            assertTrue(waitFor(() -> {
                Path folder = dir.resolve("wallpapers");
                if (!Files.isDirectory(folder)) return false;
                try (var files = Files.list(folder)) { return files.anyMatch(p -> p.getFileName().toString().startsWith("wp-")); }
            }), "the file was copied");
            Thread.sleep(600);
            assertFalse(fx(() -> w.appearance.previewing()), "no preview outside Settings");
            assertFalse(fx(() -> w.appearance.shown().hasWallpaper()));
        } finally { close(w); }
    }

    @Test void resizingWhileTheWallpaperDecodesStillGetsTheFinalResolution() throws Exception {
        Library lib = library();
        Path picture = png("big.png", 3200, 2000);
        MainWindow w = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            String name = w.appearance.store.importFile(picture).name();
            fx(() -> {
                w.stage.setWidth(820);
                w.stage.setHeight(600);
                w.stage.show();
                return null;
            });
            int small = fx(() -> w.appearance.target().width());
            fx(() -> {
                w.appearance.commit(AppearanceSettings.DEFAULT.withWallpaper(name));
                w.stage.setWidth(1400); // before the first decode ends
                w.stage.setHeight(900);
                return null;
            });
            assertTrue(waitFor(() -> w.appearance.wallpaperShown()));
            int wanted = fx(() -> w.appearance.target().width());
            assertTrue(wanted > small, "the window grew");
            assertTrue(waitFor(() -> w.appearance.layer.prepared() != null
                    && w.appearance.layer.prepared().mainBuffers().getFirst().width() >= wanted), "decoded for the final size, not the initial one");
        } finally { close(w); }
    }

    /** A PNG that only declares its size: 60000 x 60000 pixels in a few bytes. */
    private static byte[] hugePng() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10});
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        var h = new DataOutputStream(head);
        h.writeInt(60_000);
        h.writeInt(60_000);
        h.write(new byte[] {8, 6, 0, 0, 0});
        chunk(out, "IHDR", head.toByteArray());
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (var z = new java.util.zip.DeflaterOutputStream(data)) { z.write(new byte[1024]); }
        chunk(out, "IDAT", data.toByteArray());
        chunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    private static void chunk(ByteArrayOutputStream out, String type, byte[] data) throws Exception {
        var o = new DataOutputStream(out);
        byte[] t = type.getBytes(StandardCharsets.US_ASCII);
        CRC32 crc = new CRC32();
        crc.update(t);
        crc.update(data);
        o.writeInt(data.length);
        o.write(t);
        o.write(data);
        o.writeInt((int) crc.getValue());
    }

    @Test void themeImageIsCheckedBeforeItsPreviewIsDecoded() throws Exception {
        Library lib = library();
        Path theme = dir.resolve("huge.gotheme");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(theme))) {
            z.putNextEntry(new ZipEntry("theme.properties"));
            z.write("format=gameorbit-theme\nversion=1\nname=Huge\nwallpaper=wallpaper.png\n".getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
            z.putNextEntry(new ZipEntry("wallpaper.png"));
            z.write(hugePng());
            z.closeEntry();
        }
        MainWindow w = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            AtomicBoolean offered = new AtomicBoolean();
            fx(() -> { w.stage.show(); openSettings(w).readTheme(theme, p -> offered.set(true)); return null; });
            assertTrue(waitFor(() -> offered.get() || w.root.lookupAll(".appearance-error").stream()
                    .anyMatch(n -> !((javafx.scene.control.Label) n).getText().isEmpty())), "answered");
            assertFalse(offered.get(), "a theme with an oversized image never reaches the preview dialog");
        } finally { close(w); }
    }

    private static Color fill(Button b) {
        return (Color) b.getBackground().getFills().getLast().getFill();
    }

    @Test void hoverInTheLightThemeKeepsPrimaryAndSelectedButtonsInTheAccentColor() throws Exception {
        Library lib = library();
        MainWindow w = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            fx(() -> {
                w.stage.show();
                w.navigate(Page.ALL_GAMES);
                for (boolean light : new boolean[] {false, true}) {
                    w.appearance.commit(AppearanceSettings.DEFAULT.withLight(light).withAccent("#7a1fa2"));
                    Button primary = (Button) w.shelfView().lookup(".button.primary");
                    Button selected = (Button) w.root.lookup(".sidebar .button.nav.selected");
                    for (Button b : new Button[] {primary, selected}) {
                        b.pseudoClassStateChanged(PseudoClass.getPseudoClass("hover"), true);
                        w.root.applyCss();
                        Color c = fill(b);
                        assertTrue(c.getSaturation() > 0.4, (light ? "light" : "dark") + " theme, hovered " + b.getStyleClass() + " lost the accent: " + c);
                        b.pseudoClassStateChanged(PseudoClass.getPseudoClass("hover"), false);
                    }
                }
                return null;
            });
        } finally { close(w); }
    }

    @Test void openSmartCollectionFollowsASessionThatStarts() throws Exception {
        Library lib = library();
        MainWindow w = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            GameCollection recent = lib.createCollection("Recent", GameCollection.Kind.SMART, "filter", "", SmartRules.Preset.RECENT.rules.encode());
            fx(() -> { w.stage.show(); w.navigate(Page.collection(recent.id())); return null; });
            assertEquals(0, (int) fx(() -> w.shelfView().shownCount()));
            long now = Instant.now().getEpochSecond();
            lib.checkpoint(new Session("s1", "local:r2", now - 5, now, 5), 5);
            fx(() -> { w.shelfView().monitorTick(Set.of("local:r2")); return null; });
            assertEquals(1, (int) fx(() -> w.shelfView().shownCount()), "the page shows what the sidebar already counts");
        } finally { close(w); }
    }

    @Test void confirmingTheSmartEditorTwiceCreatesOneCollection() throws Exception {
        Library lib = library();
        lib.settingValue("animations", "true"); // the dialog stays clickable while it fades out
        MainWindow w = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            fx(() -> { w.stage.show(); w.navigate(Page.ALL_GAMES); return null; });
            Platform.runLater(() -> SmartRulesDialog.edit(w, null));
            Parent[] dialog = new Parent[1];
            assertTrue(waitFor(() -> {
                for (var win : javafx.stage.Window.getWindows()) {
                    Node name = win.getScene() == null ? null : win.getScene().getRoot().lookup("#smart-name");
                    if (name != null) dialog[0] = win.getScene().getRoot();
                }
                return dialog[0] != null;
            }));
            fx(() -> {
                Button create = (Button) dialog[0].lookup("#dialog-confirm");
                create.fire();
                create.fire();
                return null;
            });
            assertTrue(waitFor(() -> !dialog[0].getScene().getWindow().isShowing()), "the editor closed");
            assertEquals(1, lib.collections().size());
        } finally { close(w); }
    }

    /**
     * Many collections make the sidebar tall. The first layout used that height for the whole window, the list built
     * rows for it and kept them hidden, and every page switch rebuilt and restyled them (2x slower than Beta 5).
     */
    @Test void aTallSidebarDoesNotLeaveHiddenRowsInTheLibraryList() throws Exception {
        Library lib = library();
        String[] platforms = {"Steam", "Epic Games", "Xbox"};
        for (int i = 0; i < 300; i++)
            lib.add(new Game("bench:" + i, "Bench " + i, platforms[i % 3], "", "", "", true, "", 0, false));
        for (int i = 0; i < 60; i++) lib.createCollection("Collection " + i, GameCollection.Kind.MANUAL, "folder", "", "");
        MainWindow w = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            double[] tallest = new double[1];
            fx(() -> {
                var list = (javafx.scene.control.ListView<?>) lookupList(w.shelfView());
                list.heightProperty().addListener((o, a, b) -> tallest[0] = Math.max(tallest[0], b.doubleValue()));
                w.navigate(Page.ALL_GAMES);
                w.stage.show();
                return null;
            });
            for (String platform : platforms) {
                fx(() -> { w.navigate(Page.platform(platform)); w.root.applyCss(); w.root.layout(); return null; });
                Thread.sleep(60);
            }
            assertTrue(tallest[0] > 0 && tallest[0] <= fx(() -> w.stage.getHeight()), "list laid out taller than the window: " + tallest[0]);
            long[] rows = fx(() -> {
                var cells = lookupList(w.shelfView()).lookupAll(".list-cell").stream()
                        .map(n -> (javafx.scene.control.ListCell<?>) n).filter(c -> c.getGraphic() != null).toList();
                return new long[] {cells.stream().filter(Node::isVisible).count(), cells.stream().filter(c -> !c.isVisible()).count()};
            });
            assertTrue(rows[0] > 0, "rows on screen");
            assertTrue(rows[1] <= 1, rows[1] + " hidden rows are rebuilt on every switch (visible: " + rows[0] + ")");
        } finally { close(w); }
    }

    private static Node lookupList(LibraryView view) {
        // Not in the scene graph until the first refresh: reach it through the view.
        for (var f : LibraryView.class.getDeclaredFields()) {
            if (!f.getName().equals("rows")) continue;
            f.setAccessible(true);
            try { return (Node) f.get(view); } catch (IllegalAccessException e) { throw new AssertionError(e); }
        }
        throw new AssertionError("no list");
    }
}