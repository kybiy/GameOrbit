package br.com.gameorbit;

import br.com.gameorbit.appearance.AppearanceSettings;
import br.com.gameorbit.appearance.WallpaperPlayer.Reason;
import br.com.gameorbit.service.i18n.LanguagePreference;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.*;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageOutputStream;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/** The appearance settings in the real window: preview, apply, cancel, restart, glass tokens and automatic pauses. */
@EnabledIfSystemProperty(named = "gameorbit.uiTest", matches = "true")
final class PersonalizationWindowTest {
    @TempDir Path dir;

    @BeforeAll static void initFx() { FxToolkit.start(); }
    // No Platform.exit() here: the toolkit is shared with the UI test classes that run after this one.

    private static <T> T fx(Callable<T> job) throws Exception {
        FutureTask<T> task = new FutureTask<>(job);
        Platform.runLater(task);
        return task.get(30, TimeUnit.SECONDS);
    }

    private static boolean waitFor(Callable<Boolean> check) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < end) {
            if (Boolean.TRUE.equals(fx(check))) return true;
            Thread.sleep(50);
        }
        return false;
    }

    private Library library() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        for (int i = 0; i < 8; i++) lib.add(new Game("local:p" + i, "Jogo " + i, "Local", "", "", "", true, "", 0, i == 0));
        return lib;
    }

    /** A 640x360 GIF with 12 frames of 40 ms (a moving bar), written to a folder outside the data folder. */
    private Path animatedGif() throws Exception {
        Path file = Files.createDirectories(dir.resolve("user-pictures")).resolve("bar.gif");
        ImageWriter writer = ImageIO.getImageWritersByFormatName("gif").next();
        try (ImageOutputStream out = ImageIO.createImageOutputStream(file.toFile())) {
            writer.setOutput(out);
            writer.prepareWriteSequence(null);
            for (int f = 0; f < 12; f++) {
                BufferedImage img = new BufferedImage(640, 360, BufferedImage.TYPE_INT_RGB);
                var g = img.createGraphics();
                g.setColor(new java.awt.Color(0x24, 0x3b, 0x6b));
                g.fillRect(0, 0, 640, 360);
                g.setColor(new java.awt.Color(0xff, 0x9e, 0x64));
                g.fillRect(f * 50, 120, 60, 120);
                g.dispose();
                ImageWriteParam param = writer.getDefaultWriteParam();
                IIOMetadata meta = writer.getDefaultImageMetadata(new ImageTypeSpecifier(img), param);
                String fmt = meta.getNativeMetadataFormatName();
                IIOMetadataNode root = (IIOMetadataNode) meta.getAsTree(fmt);
                for (int i = 0; i < root.getLength(); i++) {
                    if (root.item(i) instanceof IIOMetadataNode n && n.getNodeName().equals("GraphicControlExtension")) {
                        n.setAttribute("delayTime", "4");
                        n.setAttribute("disposalMethod", "none");
                    }
                }
                if (f == 0) {
                    IIOMetadataNode apps = new IIOMetadataNode("ApplicationExtensions");
                    IIOMetadataNode app = new IIOMetadataNode("ApplicationExtension");
                    app.setAttribute("applicationID", "NETSCAPE");
                    app.setAttribute("authenticationCode", "2.0");
                    app.setUserObject(new byte[] {1, 0, 0});
                    apps.appendChild(app);
                    root.appendChild(apps);
                }
                meta.setFromTree(fmt, root);
                writer.writeToSequence(new IIOImage(img, null, meta), param);
            }
            writer.endWriteSequence();
        } finally {
            writer.dispose();
        }
        return file;
    }

    private static AppearancePanel panel(MainWindow w) {
        Node box = w.root.lookup("#appearance-panel");
        assertNotNull(box, "Settings shows the personalization panel");
        return (AppearancePanel) box.getProperties().get(AppearancePanel.class);
    }

    @Test
    void wallpaperPreviewApplyCancelRestartAndPauses() throws Exception {
        Library lib = library();
        Path gif = animatedGif();
        byte[] original = Files.readAllBytes(gif);
        MainWindow window = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            fx(() -> {
                window.stage.show();
                window.navigate(Page.ALL_GAMES);
                // Nothing stored: exactly the Beta 5 look (no translucent tokens, no wallpaper).
                assertEquals("", window.appearance.shell.getStyle());
                assertFalse(window.appearance.shell.getStyleClass().contains("wallpaper"));
                assertFalse(window.appearance.layer.isVisible());
                assertTrue(window.root.getStyle().contains("-orbit-accent: #929cff"));
                window.navigate(Page.SETTINGS);
                window.root.applyCss();
                window.root.layout();
                panel(window).importWallpaper(gif);
                return null;
            });
            assertTrue(waitFor(() -> window.appearance.wallpaperShown()), "the GIF is decoded and shown as a preview");
            fx(() -> {
                assertTrue(window.appearance.previewing());
                assertEquals("", lib.setting("appearance.wallpaper", ""), "a preview stores nothing");
                assertTrue(window.appearance.shell.getStyleClass().contains("wallpaper"));
                // First wallpaper: glass sidebar 75 % and cards 85 % suggested; only backgrounds are translucent.
                assertTrue(window.appearance.shell.getStyle().contains("-orbit-side-bg: rgba(22, 25, 34, 0.75)"), window.appearance.shell.getStyle());
                window.root.applyCss();
                Region side = (Region) window.root.lookup(".sidebar");
                Color fill = (Color) side.getBackground().getFills().getFirst().getFill();
                assertEquals(0.75, fill.getOpacity(), 0.01, "sidebar background is translucent");
                assertEquals(1.0, side.getOpacity(), "the sidebar node itself (text, icons) stays opaque");
                assertTrue(window.appearance.layer.player().running(), "animation plays");
                return null;
            });
            Path managed;
            {
                String name = fx(() -> window.appearance.shown().wallpaper());
                managed = window.appearance.store.resolve(name);
                assertTrue(Files.isRegularFile(managed), "copied into the data folder");
                assertTrue(managed.startsWith(dir.resolve("wallpapers")));
                assertArrayEquals(original, Files.readAllBytes(gif), "the user's file is untouched");
            }
            snapshot(window, "personalization-preview-gif");

            // Leaving Settings without applying: the stored look comes back.
            fx(() -> { window.navigate(Page.ALL_GAMES); return null; });
            assertTrue(waitFor(() -> !window.appearance.wallpaperShown()), "preview discarded when Settings is left");
            assertEquals("", fx(() -> window.appearance.shell.getStyle()));

            // Again, now applied with a real mouse click on Apply.
            fx(() -> { window.navigate(Page.SETTINGS); window.root.applyCss(); window.root.layout(); panel(window).importWallpaper(gif); return null; });
            assertTrue(waitFor(() -> window.appearance.wallpaperShown()));
            fx(() -> {
                Button apply = (Button) window.root.lookup("#appearance-apply");
                assertFalse(apply.isDisabled());
                apply.getParent().getParent().requestLayout();
                ((javafx.scene.control.ScrollPane) window.root.getCenter()).setVvalue(1);
                window.root.layout();
                return null;
            });
            fx(() -> {
                window.stage.toFront();
                Button apply = (Button) window.root.lookup("#appearance-apply");
                var b = apply.localToScreen(apply.getBoundsInLocal());
                var robot = new javafx.scene.robot.Robot();
                robot.mouseMove(b.getCenterX(), b.getCenterY());
                robot.mouseClick(javafx.scene.input.MouseButton.PRIMARY);
                return null;
            });
            if (!waitFor(() -> !window.appearance.previewing())) {
                // The desktop did not deliver the click (another window in front): apply through the button itself.
                fx(() -> { ((Button) window.root.lookup("#appearance-apply")).fire(); return null; });
            }
            assertFalse(fx(() -> window.appearance.previewing()));
            assertEquals(managed.getFileName().toString(), lib.setting("appearance.wallpaper", ""));
            assertEquals("75", lib.setting("appearance.sidebarOpacity", ""));

            // Automatic pauses overlap: the animation resumes only when every reason has ended.
            fx(() -> {
                var player = window.appearance.layer.player();
                window.appearance.windowState(true, false);
                assertEquals(java.util.Set.of(Reason.MINIMIZED), player.reasons());
                window.appearance.gameRunning(true);
                window.appearance.windowState(false, false);
                assertTrue(player.paused(), "a game is still running");
                assertFalse(player.scheduled(), "nothing runs while paused");
                window.appearance.gameRunning(false);
                assertFalse(player.paused());
                assertTrue(player.scheduled());
                return null;
            });
            // Real minimize through the stage.
            fx(() -> { window.stage.setIconified(true); return null; });
            assertTrue(waitFor(() -> window.appearance.layer.player().reasons().contains(Reason.MINIMIZED)), "minimizing pauses the animation");
            fx(() -> { window.stage.setIconified(false); return null; });
            assertTrue(waitFor(() -> !window.appearance.layer.player().paused()), "restoring resumes it");
            // Hidden in the tray.
            fx(() -> { window.stage.hide(); return null; });
            assertTrue(waitFor(() -> window.appearance.layer.player().reasons().contains(Reason.TRAY)));
            fx(() -> { window.stage.show(); return null; });
            assertTrue(waitFor(() -> !window.appearance.layer.player().paused()));
            long changes = fx(() -> window.appearance.layer.player().changes());
            Thread.sleep(400);
            assertTrue(fx(() -> window.appearance.layer.player().changes()) > changes, "frames advance while visible");

            // Paused for a game long enough: only the frame on screen is kept, the others are released; when the
            // game ends the animation is decoded again and plays. A user pause alone never releases anything.
            int frames = fx(() -> window.appearance.layer.prepared().frames().size());
            assertTrue(frames > 1);
            fx(() -> { window.appearance.trimAfter(javafx.util.Duration.millis(300)); window.appearance.gameRunning(true); return null; });
            assertTrue(waitFor(() -> window.appearance.trimmed()), "frames released while the game runs");
            assertEquals(1, (int) fx(() -> window.appearance.layer.prepared().frames().size()));
            assertNull(fx(() -> window.appearance.layer.player()), "no player while released");
            assertTrue(fx(() -> window.appearance.wallpaperShown()), "the still frame stays on screen");
            fx(() -> { window.appearance.gameRunning(false); return null; });
            assertTrue(waitFor(() -> !window.appearance.decoding() && window.appearance.layer.player() != null), "decoded again");
            assertEquals(frames, (int) fx(() -> window.appearance.layer.prepared().frames().size()));
            assertFalse(fx(() -> window.appearance.trimmed()));
            assertTrue(waitFor(() -> window.appearance.layer.player().changes() > 0), "the animation plays again");
            fx(() -> { window.appearance.preview(window.appearance.shown().withAnimation(window.appearance.shown().profile(), window.appearance.shown().loop(), false)); return null; });
            assertTrue(fx(() -> window.appearance.layer.player().paused()), "paused by the user");
            Thread.sleep(700);
            assertFalse(fx(() -> window.appearance.trimmed()), "a user pause keeps the frames (resuming is instant)");
            fx(() -> { window.appearance.revert(); window.appearance.trimAfter(javafx.util.Duration.seconds(20)); return null; });
        } finally {
            fx(() -> { window.stop(); window.stage.hide(); return null; });
            assertTrue(window.appearance.awaitClosed(), "the decoder thread ended");
        }

        // A restart shows the stored wallpaper again; Restore defaults + Apply removes it and its copy.
        MainWindow again = fx(() -> new MainWindow(new Stage(), new Library(dir.resolve("library.properties")), dir));
        try {
            fx(() -> { again.stage.show(); again.applyTheme(); return null; });
            assertTrue(waitFor(() -> again.appearance.wallpaperShown()), "restored after restart");
            snapshot(again, "personalization-library-gif");
            fx(() -> {
                again.navigate(Page.SETTINGS);
                again.root.applyCss();
                again.root.layout();
                ((Button) again.root.lookup("#appearance-reset")).fire();
                assertTrue(again.appearance.shown().isDefault());
                ((Button) again.root.lookup("#appearance-apply")).fire();
                assertFalse(again.appearance.wallpaperShown());
                assertEquals("", again.appearance.shell.getStyle());
                return null;
            });
            assertTrue(waitForPlain(() -> {
                try (var files = Files.list(dir.resolve("wallpapers"))) { return files.findAny().isEmpty(); }
            }), "unused wallpaper copies are removed after Apply");
        } finally {
            fx(() -> { again.stop(); again.stage.hide(); return null; });
            assertTrue(again.appearance.awaitClosed(), "the decoder thread ended");
        }
    }

    @Test
    void staticWallpaperPositionsAndBrokenFileFallback() throws Exception {
        Library lib = library();
        Path png = Files.createDirectories(dir.resolve("pics")).resolve("wide.png");
        BufferedImage img = new BufferedImage(1600, 600, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setPaint(new java.awt.GradientPaint(0, 0, new java.awt.Color(0x1d, 0x4e, 0x89), 1600, 600, new java.awt.Color(0x7b, 0x2c, 0x5f)));
        g.fillRect(0, 0, 1600, 600);
        g.dispose();
        ImageIO.write(img, "png", png.toFile());
        MainWindow window = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            String name = window.appearance.store.importFile(png).name();
            for (var position : AppearanceSettings.Position.values()) {
                fx(() -> {
                    window.stage.show();
                    window.appearance.commit(AppearanceSettings.DEFAULT.withWallpaper(name).withPosition(position, 50, 50)
                            .withSidebar(60, true).withCardOpacity(80).withBrightness(-20));
                    window.navigate(Page.ALL_GAMES);
                    return null;
                });
                assertTrue(waitFor(() -> window.appearance.wallpaperShown()));
                assertNull(fx(() -> window.appearance.layer.player()), "a still image has no player and no timer");
                snapshot(window, "personalization-static-" + position.name().toLowerCase(java.util.Locale.ROOT));
            }
            fx(() -> { window.appearance.commit(window.appearance.saved().withLight(true).withAccent("#ff9e64")); return null; });
            assertTrue(fx(() -> window.root.getStyleClass().contains("light") && window.root.getStyle().contains("#ff9e64")));
            snapshot(window, "personalization-static-light");

            // The stored file disappears (deleted outside GameOrbit): the window falls back to the plain theme.
            fx(() -> { window.appearance.commit(window.appearance.saved().withLight(false)); return null; });
            Files.delete(window.appearance.store.resolve(name));
            fx(() -> { window.appearance.commit(window.appearance.saved().withBlur(10)); return null; });
            assertTrue(waitFor(() -> "appearance.error.missing".equals(window.appearance.error())));
            assertFalse(fx(() -> window.appearance.wallpaperShown()));
            assertFalse(fx(() -> window.appearance.shell.getStyleClass().contains("wallpaper")));
        } finally {
            fx(() -> { window.stop(); window.stage.hide(); return null; });
            assertTrue(window.appearance.awaitClosed(), "the decoder thread ended");
        }
    }

    @Test
    void stressThemesWallpaperReplacementsProfilesPausesAndAdaptiveTarget() throws Exception {
        Library lib = library();
        Path gif = animatedGif();
        Path png = Files.createDirectories(dir.resolve("pics")).resolve("alt.png");
        BufferedImage img = new BufferedImage(800, 450, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setColor(new java.awt.Color(0x1f, 0x5c, 0x7a));
        g.fillRect(0, 0, 800, 450);
        g.dispose();
        ImageIO.write(img, "png", png.toFile());

        MainWindow w = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            fx(() -> { w.stage.setWidth(900); w.stage.setHeight(620); w.stage.show(); w.navigate(Page.ALL_GAMES); return null; });
            var compactTarget = fx(() -> w.appearance.target());
            fx(() -> { w.stage.setWidth(1400); w.stage.setHeight(900); return null; });
            var largerTarget = fx(() -> w.appearance.target());
            assertTrue(largerTarget.width() >= compactTarget.width() && largerTarget.height() >= compactTarget.height(),
                    "adaptive target tracks window size");

            // Leaving Settings clears onLoaded listener so obsolete panel is not retained.
            fx(() -> { w.navigate(Page.SETTINGS); return null; });
            var panelCallback = fx(() -> w.appearance.onLoaded);
            fx(() -> { w.navigate(Page.ALL_GAMES); return null; });
            assertNotSame(panelCallback, fx(() -> w.appearance.onLoaded), "leaving Settings detaches panel callback");

            System.gc();
            Thread.sleep(50);
            Runtime rt = Runtime.getRuntime();
            long heapBase = rt.totalMemory() - rt.freeMemory();
            int threadsBase = Thread.activeCount();

            // Repeated theme toggles (light/dark) + accent + card opacity.
            for (int i = 0; i < 20; i++) {
                final boolean light = i % 2 == 0;
                fx(() -> {
                    w.appearance.commit(w.appearance.saved().withLight(light).withAccent(light ? "#ff9e64" : "#63b7aa"));
                    return null;
                });
            }

            // Repeated wallpaper replacements & quality profile switches + wait for shown and prune.
            var profiles = AppearanceSettings.Profile.values();
            for (int i = 0; i < 6; i++) {
                final String wp = w.appearance.store.importFile(i % 2 == 0 ? gif : png).name();
                final var prof = profiles[i % profiles.length];
                fx(() -> {
                    w.appearance.commit(w.appearance.saved().withWallpaper(wp).withAnimation(prof, true, true));
                    return null;
                });
                assertTrue(waitFor(() -> !w.appearance.decoding() && w.appearance.wallpaperShown() && wp.equals(w.appearance.shown().wallpaper())));
                assertTrue(waitForPlain(() -> {
                    try (var files = Files.list(dir.resolve("wallpapers"))) { return files.count() == 1; }
                }));
            }

            // Switch to animated GIF and exercise 15 minimize/tray/game pause-resume cycles.
            final String activeGif = w.appearance.store.importFile(gif).name();
            fx(() -> { w.appearance.commit(w.appearance.saved().withWallpaper(activeGif).withAnimation(AppearanceSettings.Profile.BALANCED, true, true)); return null; });
            assertTrue(waitFor(() -> !w.appearance.decoding() && w.appearance.wallpaperShown() && w.appearance.layer.player() != null));
            for (int i = 0; i < 15; i++) {
                fx(() -> {
                    w.appearance.windowState(true, false);
                    w.appearance.gameRunning(true);
                    w.appearance.windowState(false, true);
                    w.appearance.windowState(false, false);
                    w.appearance.gameRunning(false);
                    return null;
                });
            }
            assertFalse(fx(() -> w.appearance.layer.player().paused()), "animation resumed after all pause reasons ended");

            // Persistence after closing AppearanceController + reopening library.
            fx(() -> { lib.save(); w.stop(); w.stage.hide(); return null; });
            assertEquals(activeGif, new Library(dir.resolve("library.properties")).setting("appearance.wallpaper", ""));

            System.gc();
            Thread.sleep(80);
            long heapAfter = rt.totalMemory() - rt.freeMemory();
            long deltaMb = (heapAfter - heapBase) / (1024 * 1024);
            int threadsAfter = Thread.activeCount();
            assertTrue(threadsAfter <= threadsBase + 6, "thread count grew after close: " + threadsBase + " -> " + threadsAfter);
            assertTrue(deltaMb < 50, "heap grew unexpectedly across wallpaper/theme stress cycles: " + deltaMb + " MB");
        } finally {
            fx(() -> { w.stop(); w.stage.hide(); return null; });
            assertTrue(w.appearance.awaitClosed(), "the decoder thread ended");
        }
    }

    private static boolean waitForPlain(Callable<Boolean> check) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < end) {
            if (Boolean.TRUE.equals(check.call())) return true;
            Thread.sleep(50);
        }
        return false;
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
