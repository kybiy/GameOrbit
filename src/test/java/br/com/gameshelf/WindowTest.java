package br.com.gameshelf;

import br.com.gameshelf.service.i18n.LanguagePreference;
import br.com.gameshelf.service.i18n.LocalizationService;
import br.com.gameshelf.service.update.ReleaseInfo;
import br.com.gameshelf.ui.Artwork;
import br.com.gameshelf.ui.GameOrbitDialog;
import br.com.gameshelf.ui.SplashScreen;
import br.com.gameshelf.ui.TrayPopupMenu;
import br.com.gameshelf.ui.UpdateDialog;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "gameshelf.uiTest", matches = "true")
final class WindowTest {
    @TempDir Path dir;

    @BeforeAll
    static void initFx() {
        Platform.startup(() -> {});
        Platform.setImplicitExit(false);
    }

    @AfterAll
    static void shutdownFx() {
        Platform.exit();
    }

    private static <T> T fx(Callable<T> job) throws Exception {
        FutureTask<T> task = new FutureTask<>(job);
        Platform.runLater(task);
        return task.get(30, TimeUnit.SECONDS);
    }

    @Test
    void libraryDetailsI18nDiagnosticsAndUpdateDialog() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        MainWindow window = fx(() -> new MainWindow(new Stage(), lib, dir));
        boolean live = Boolean.getBoolean("gameshelf.liveArt");
        String[][] fixtures = {
                {"1091500", "Cyberpunk 2077"}, {"1174180", "Red Dead Redemption 2"},
                {"1145360", "Hades"}, {"367520", "Hollow Knight"},
                {"620", "Portal 2"}, {"504230", "Celeste"}
        };

        try {
            fx(() -> {
                window.stage.show();
                var root = window.root;
                root.applyCss();
                root.layout();
                assertTrue(root.lookupAll(".section-title").stream().anyMatch(n -> ((Label) n).getText().contains("começa aqui")));
                for (String[] f : fixtures)
                    lib.add(new Game((live ? "steam:" : "local:") + f[0], f[1], live ? "Steam" : "Local", "", "", "", true, "", 0, f == fixtures[0]));
                window.navigate("Todos os jogos");
                window.message("Biblioteca de teste");
                assertNotNull(window.statusManager.node());
                window.statusManager.beginLaunch(fixtures[0] != null ? lib.snapshot().getFirst() : null);
                window.statusManager.onMonitorTick(Set.of(lib.snapshot().getFirst().id()), Set.of());
                assertTrue(window.root.lookup(".status-msg-box") != null);
                return null;
            });

            Game game = lib.snapshot().getFirst();
            if (live) {
                CountDownLatch loaded = new CountDownLatch(fixtures.length + 1);
                fx(() -> {
                    for (Game g : lib.snapshot()) window.art.load(g, Artwork.Kind.COVER, "", i -> loaded.countDown());
                    window.art.load(game, Artwork.Kind.BANNER, "", i -> loaded.countDown());
                    return null;
                });
                assertTrue(loaded.await(40, TimeUnit.SECONDS), "Steam não entregou todas as imagens a tempo");
            }

            fx(() -> {
                for (String size : List.of("134", "176", "222")) {
                    lib.settingValue("coverSize", size);
                    window.navigate("Todos os jogos");
                    snapshot(window.stage.getScene(), "capas-" + size);
                }
                lib.settingValue("coverSize", "176");
                window.navigate("Todos os jogos");
                for (String accent : List.of("#63b7aa", "#929cff")) {
                    lib.settingValue("accent", accent);
                    window.applyTheme();
                    snapshot(window.stage.getScene(), "cor-" + accent.substring(1));
                }
                snapshot(window.stage.getScene(), "library-wide");
                assertTrue(window.root.lookupAll(".game-tile").size() >= 3);

                TextField search = (TextField) window.root.lookup(".search-box .text-field");
                search.setText(game.name());
                assertTrue(window.root.lookupAll(".muted").stream().anyMatch(n -> n instanceof Label l && l.getText().startsWith("1 jogo ")));

                // Test live language switching while preserving selected game & scroll
                window.details(game);
                snapshot(window.stage.getScene(), "details-wide");
                window.applyLanguage(LanguagePreference.EN_US);
                window.root.applyCss();
                window.root.layout();
                assertTrue(window.root.lookupAll(".section-title").stream().anyMatch(n -> ((Label) n).getText().contains("Session history")));
                window.applyLanguage(LanguagePreference.PT_BR);
                window.root.applyCss();
                window.root.layout();
                assertTrue(window.root.lookupAll(".section-title").stream().anyMatch(n -> ((Label) n).getText().contains("Histórico")));

                // Settings + language selector screenshots (pt-BR and en-US)
                window.navigate("Configurações");
                snapshot(window.stage.getScene(), "settings-i18n-pt");
                window.applyLanguage(LanguagePreference.EN_US);
                window.root.applyCss();
                window.root.layout();
                assertEquals("Configurações", window.page());
                assertTrue(window.root.lookupAll(".page-title").stream().anyMatch(n -> ((Label) n).getText().equals("Settings")));
                snapshot(window.stage.getScene(), "settings-i18n-en");

                // Diagnostics panel screenshots (en-US and pt-BR) + real performance metrics
                window.navigate("Diagnóstico");
                window.diagnosticsService.runFullDiagnostics(true, "Test scan");
                snapshot(window.stage.getScene(), "diagnostics-en");
                window.applyLanguage(LanguagePreference.PT_BR);
                window.root.applyCss();
                window.root.layout();
                snapshot(window.stage.getScene(), "diagnostics-pt");

                var perf = window.diagnosticsService.measurePerformance();
                System.out.printf(Locale.ROOT,
                        "PERF_MEASUREMENT: heapUsed=%d bytes, processRam=%d bytes, cpu=%.4f, threads=%d%n",
                        perf.jvmHeapUsedBytes(), perf.processRamBytes(), perf.processCpuLoad(), perf.threadCount());

                // About screenshot
                window.navigate("Sobre");
                snapshot(window.stage.getScene(), "about-pt");

                // Update Dialog card screenshot
                ReleaseInfo sampleUpdate = new ReleaseInfo(
                        "v0.1.0-alpha.2", "0.1.0-alpha.2", "GameOrbit v0.1.0 — Alpha 2",
                        "• Melhorias na detecção de jogos\n• Suporte aos idiomas pt-BR e en-US\n• Novo painel de diagnóstico técnico",
                        Instant.parse("2026-11-28T14:00:00Z"), true, false,
                        "https://github.com/kybiy/GameOrbit/releases/tag/v0.1.0-alpha.2",
                        List.of(new ReleaseInfo.Asset("GameOrbit-0.1.0-alpha.2-win-x64.exe", 62_773_760L,
                                "https://github.com/kybiy/GameOrbit/releases/download/v0.1.0-alpha.2/GameOrbit-0.1.0-alpha.2-win-x64.exe"))
                );
                StackPane updateWrap = new StackPane(UpdateDialog.buildContent(window.i18n, sampleUpdate, a -> {}));
                updateWrap.getStyleClass().add("root");
                updateWrap.setStyle(window.root.getStyle());
                updateWrap.setPadding(new javafx.geometry.Insets(18));
                Scene updateScene = new Scene(updateWrap);
                updateScene.getStylesheets().setAll(window.root.getScene().getStylesheets());
                snapshot(updateScene, "update-dialog-pt");

                window.navigate("Favoritos");
                window.stage.setWidth(740);
                window.stage.setHeight(555);
                return null;
            });

            fx(() -> {
                snapshot(window.stage.getScene(), "library-narrow");
                assertTrue(window.root.getWidth() < 800);
                window.details(game);
                snapshot(window.stage.getScene(), "details-narrow");
                assertTrue(window.root.lookupAll(".section-title").stream().anyMatch(n -> ((Label) n).getText().contains("Histórico")));
                window.navigate("Estatísticas");
                window.root.applyCss();
                window.root.layout();
                window.navigate("Configurações");
                window.root.applyCss();
                window.root.layout();
                verifyPlatformNavigation(window);
                window.stage.setMaximized(true);
                return null;
            });

            fx(() -> {
                assertTrue(window.stage.isMaximized());
                verifyPlatformNavigation(window);
                window.stage.setMaximized(false);
                return null;
            });
            fx(() -> {
                assertFalse(window.stage.isMaximized());
                lib.settingValue("animations", "false");
                verifyPlatformNavigation(window);
                assertEquals(1.0, window.root.getCenter().getOpacity());
                return null;
            });

            lib.save();
            Library reopened = new Library(dir.resolve("library.properties"));
            assertEquals("false", reopened.setting("animations", ""));
            assertEquals("176", reopened.setting("coverSize", ""));
            assertEquals("#929cff", reopened.setting("accent", ""));
            assertEquals("pt-BR", reopened.setting("language", ""));
        } finally {
            fx(() -> {
                window.stop();
                window.stage.hide();
                return null;
            });
        }
    }

    @Test
    void splashScreenAnimatesOnlySatelliteAlongOrbit() throws Exception {
        SplashScreen splash = fx(() -> new SplashScreen(null));
        CountDownLatch animFinished = new CountDownLatch(1);
        fx(() -> {
            splash.showAndPlay(animFinished::countDown);
            return null;
        });
        assertTrue(animFinished.await(6, TimeUnit.SECONDS), "Splash animation did not complete in time");

        CountDownLatch closed = new CountDownLatch(1);
        fx(() -> {
            splash.setProgress(1.0);
            assertEquals(0.0, splash.letterG().getRotate(), 1e-6);
            assertEquals(0.0, splash.backOrbitArc().getRotate(), 1e-6);
            assertEquals(0.0, splash.orbitalArc().getRotate(), 1e-6);
            assertTrue(splash.backOrbitArc().isVisible());
            assertSame(splash.satelliteDot(), splash.orbitTransition().getNode());

            var layers = splash.logoPane().getChildren();
            int backIdx = layers.indexOf(splash.backOrbitArc().getParent());
            int gIdx = layers.indexOf(splash.letterG());
            int frontIdx = layers.indexOf(splash.orbitalArc().getParent());
            assertTrue(backIdx >= 0 && gIdx > backIdx && frontIdx > gIdx, "Expected back orbit -> G -> front orbit layering");
            assertSame(splash.backOrbitArc().getParent(), splash.backSatelliteDot().getParent());
            assertSame(splash.orbitalArc().getParent(), splash.satelliteDot().getParent());

            assertFalse(SplashScreen.isSatelliteInFront(64.0, 43.0));
            assertTrue(SplashScreen.isSatelliteInFront(64.0, 85.0));

            var target = splash.finalSatellitePosition();
            assertEquals(target.getX(), splash.satelliteDot().getTranslateX(), 0.5);
            assertEquals(target.getY(), splash.satelliteDot().getTranslateY(), 0.5);
            assertTrue(splash.satelliteDot().isVisible());
            assertFalse(splash.backSatelliteDot().isVisible());

            assertEquals("GameOrbit", splash.titleLabel().getText());
            assertEquals(1.0, splash.titleLabel().getOpacity(), 1e-6);
            assertEquals("Your entire gaming universe.", splash.sloganLabel().getText());
            assertEquals(1.0, splash.sloganLabel().getOpacity(), 1e-6);
            assertEquals(1.0, splash.progressBar().getProgress(), 1e-6);

            snapshot(splash.stage().getScene(), "splash-screen");
            splash.fadeOutAndClose(closed::countDown);
            return null;
        });

        assertTrue(closed.await(4, TimeUnit.SECONDS), "Splash fade-out did not close in time");
        assertFalse(fx(() -> splash.stage().isShowing()));
    }

    @Test
    void titleBarTrayMenuAndExitDialogThemesWorkCleanly() throws Exception {
        // 1. DWM COLORREF conversion (#RRGGBB -> 0x00BBGGRR)
        assertEquals(0x002B1F1C, WindowsCaption.toColorRef("#1C1F2B"));
        assertEquals(0x00403330, WindowsCaption.toColorRef("#303340"));

        String css = Objects.requireNonNull(getClass().getResource("/css/gameshelf.css")).toExternalForm();
        LocalizationService i18n = new LocalizationService(LanguagePreference.PT_BR);

        // 2. Tray menu open/close + dark/light snapshots + item verification
        TrayPopupMenu trayMenu = fx(() -> {
            TrayPopupMenu menu = new TrayPopupMenu(i18n, () -> {}, () -> {});
            menu.applyTheme(List.of(css), false, "");
            menu.showAt(400, 300);
            assertTrue(menu.isShowing());
            assertEquals("Abrir GameOrbit", menu.openButton().getText());
            assertEquals("Sair do GameOrbit", menu.exitButton().getText());
            assertTrue(menu.exitButton().getStyleClass().contains("danger"));

            Scene darkTrayScene = new Scene(menu.buildPreviewContainer(), Color.web("#11141c"));
            snapshot(darkTrayScene, "tray-menu-dark");

            menu.applyTheme(List.of(css), true, "");
            Scene lightTrayScene = new Scene(menu.buildPreviewContainer(), Color.web("#f2f3f8"));
            snapshot(lightTrayScene, "tray-menu-light");
            return menu;
        });
        fx(() -> {
            trayMenu.hide();
            assertFalse(trayMenu.isShowing());
            trayMenu.dispose();
            return null;
        });
        assertNotNull(trayMenu);

        // 3. Exit confirmation card (pt-BR dark & light): never generic "OK", supports cancel & confirm callbacks
        fx(() -> {
            boolean[] flags = new boolean[2]; // [0]=canceled, [1]=confirmed
            var darkCard = GameOrbitDialog.buildCard(
                    GameOrbitDialog.Kind.DANGER,
                    "power",
                    i18n.t("exit.confirm.title"),
                    i18n.t("exit.confirm.body"),
                    i18n.t("common.cancel"),
                    i18n.t("exit.confirm.action"),
                    true,
                    () -> flags[0] = true,
                    () -> flags[1] = true
            );
            var buttons = darkCard.lookupAll(".button").stream().map(Button.class::cast).toList();
            assertEquals(2, buttons.size());
            assertEquals("Cancelar", buttons.get(0).getText());
            assertEquals("Encerrar", buttons.get(1).getText());
            assertTrue(buttons.get(1).getStyleClass().contains("danger"));
            assertTrue(buttons.stream().noneMatch(b -> "OK".equalsIgnoreCase(b.getText())));

            buttons.get(0).fire();
            buttons.get(1).fire();
            assertTrue(flags[0] && flags[1]);

            Scene darkExit = new Scene(GameOrbitDialog.wrapThemedCard(darkCard, List.of(css), false, "", 18), Color.web("#11141c"));
            snapshot(darkExit, "exit-dialog-dark");

            var lightCard = GameOrbitDialog.buildCard(
                    GameOrbitDialog.Kind.DANGER,
                    "power",
                    i18n.t("exit.confirm.title"),
                    i18n.t("exit.confirm.body"),
                    i18n.t("common.cancel"),
                    i18n.t("exit.confirm.action"),
                    true,
                    () -> {},
                    () -> {}
            );
            Scene lightExit = new Scene(GameOrbitDialog.wrapThemedCard(lightCard, List.of(css), true, "", 18), Color.web("#f2f3f8"));
            snapshot(lightExit, "exit-dialog-light");
            return null;
        });
    }

    private static void verifyPlatformNavigation(MainWindow window) {
        window.root.applyCss();
        window.root.layout();
        var side = window.root.getLeft();
        ScrollPane scroll = (ScrollPane) side.lookup(".scroll-pane");
        assertFalse(MainWindow.PLATFORMS.contains("Roblox"));
        for (String platform : MainWindow.PLATFORMS) {
            String title = window.i18n.platformName(platform);
            Button button = side.lookupAll(".nav").stream().map(Button.class::cast)
                    .filter(b -> title.equals(b.getAccessibleText())).findFirst().orElseThrow();
            double overflow = scroll.getContent().getLayoutBounds().getHeight() - scroll.getViewportBounds().getHeight();
            if (overflow > 0) scroll.setVvalue(Math.clamp(button.getBoundsInParent().getMinY() / overflow, 0, 1));
            window.root.layout();
            double position = scroll.getVvalue();
            button.fire();
            window.changed();
            window.root.applyCss();
            window.root.layout();
            assertEquals(platform, window.page());
            assertTrue(button.getStyleClass().contains("selected"));
            assertSame(scroll, window.root.getLeft().lookup(".scroll-pane"));
            assertEquals(position, scroll.getVvalue(), 1e-8);
            var viewport = scroll.lookup(".viewport");
            assertTrue(viewport.localToScene(viewport.getLayoutBounds()).intersects(button.localToScene(button.getLayoutBounds())), title);
        }
    }

    private static void snapshot(Scene scene, String name) throws Exception {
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
    }
}
