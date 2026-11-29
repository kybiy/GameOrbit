package br.com.gameshelf;

import br.com.gameshelf.service.i18n.LanguagePreference;
import br.com.gameshelf.service.i18n.LocalizationService;
import br.com.gameshelf.service.update.ReleaseInfo;
import br.com.gameshelf.ui.Artwork;
import br.com.gameshelf.ui.CardAnimator;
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
        lib.settingValue("animations", "false");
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
            assertTrue(SplashScreen.isSatelliteInFront(target.getX(), target.getY()),
                    "Final satellite position should rest on the bright front orbital arc");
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

    @Test
    void uninstalledGamesDisappearWithoutInstallFilterAndCardAnimationWorks() throws Exception {
        Path uiDir = Files.createDirectories(dir.resolve("uninstall-ui"));
        Library lib = new Library(uiDir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "true");
        Game g1 = new Game("steam:620", "Portal 2", "Steam", "C:/Steam/Portal 2", "", "steam://rungameid/620", true, "", 3600, true);
        Game g2 = new Game("steam:2001760", "Beast of Reincarnation", "Steam", "C:/Steam/BeastOfReincarnation", "", "steam://rungameid/2001760", true, "", 7200, true);
        lib.add(g1);
        lib.add(g2);
        lib.settingValue("cover.steam:2001760", "custom-beast.png");

        MainWindow window = fx(() -> new MainWindow(new Stage(), lib, uiDir));
        try {
            fx(() -> {
                window.stage.show();
                window.navigate("Todos os jogos");
                window.root.applyCss();
                window.root.layout();

                // Verify only Platform and Sort filters remain (no Installation filter exposed)
                assertEquals(2, window.shelfView().filterControlCount());
                var combos = window.shelfView().lookupAll(".combo-box").stream()
                        .map(n -> (ComboBox<?>) n).toList();
                assertEquals(2, combos.size(), "Only Platform and Sort ComboBoxes should exist in LibraryView");
                for (ComboBox<?> cb : combos) {
                    assertFalse(cb.getItems().stream().anyMatch(item ->
                            "Desinstalados".equals(item) || "Qualquer instalação".equals(item)
                                    || "Uninstalled".equals(item) || "Any installation".equals(item)));
                }
                assertEquals(2, window.shelfView().shownCount());

                // Simulate Beast of Reincarnation uninstalled on Steam
                lib.merge(new Detector.Result(List.of(g1), List.of(), Detector.ALL_DETECTED_PLATFORMS, Set.of(), Set.of()));
                window.shelfView().refresh();
                window.root.applyCss();
                window.root.layout();
                assertEquals(1, window.shelfView().shownCount(), "Uninstalled game must vanish from main library");
                assertFalse(lib.get("steam:2001760").installed());
                assertEquals(7200, lib.get("steam:2001760").seconds());
                assertTrue(lib.get("steam:2001760").favorite());
                assertEquals("custom-beast.png", lib.setting("cover.steam:2001760", ""));

                // Uninstalled game must also be absent from Favorites and platform views
                window.navigate("Favoritos");
                window.root.applyCss();
                window.root.layout();
                assertEquals(1, window.shelfView().shownCount());
                window.navigate("Steam");
                window.root.applyCss();
                window.root.layout();
                assertEquals(1, window.shelfView().shownCount());

                // Reinstall Beast of Reincarnation: reappears automatically with preserved data and no duplicates
                lib.merge(new Detector.Result(List.of(g1, g2.withSeconds(0).withFavorite(false)), List.of(), Detector.ALL_DETECTED_PLATFORMS, Set.of(), Set.of()));
                window.navigate("Todos os jogos");
                window.root.applyCss();
                window.root.layout();
                assertEquals(2, window.shelfView().shownCount());
                assertEquals(2, lib.snapshot().size());
                assertEquals(7200, lib.get("steam:2001760").seconds());
                assertTrue(lib.get("steam:2001760").favorite());

                // Verify live rendered game tiles genuinely animate on section open (surviving VirtualFlow layout passes)
                var liveTiles = window.shelfView().lookupAll(".game-tile").stream().toList();
                assertFalse(liveTiles.isEmpty(), "Expected rendered game tiles in LibraryView");
                assertTrue(liveTiles.stream().anyMatch(CardAnimator::isAnimating),
                        "Visible cards must actively animate in sequence after opening/switching sections");

                // Irrelevant refresh (e.g. 2s playtime monitor tick with unchanged visible game IDs) must NOT start a new wave
                long waveBeforeTick = window.shelfView().currentWaveId();
                window.shelfView().refresh();
                window.shelfView().refresh();
                assertEquals(waveBeforeTick, window.shelfView().currentWaveId(),
                        "Unchanged refresh ticks must not re-trigger card entrance wave");

                // Verify CardAnimator spatial deal parameters and clean rest state
                StackPane sampleCard = new StackPane();
                CardAnimator.animateDeal(sampleCard, 2, false, 0.0);
                assertTrue(CardAnimator.isAnimating(sampleCard));
                assertEquals(CardAnimator.GRID_OFFSET_X, sampleCard.getTranslateX(), 1e-6);
                assertEquals(CardAnimator.GRID_OFFSET_Y, sampleCard.getTranslateY(), 1e-6);
                assertEquals(CardAnimator.GRID_INITIAL_ROTATE_DEG, sampleCard.getRotate(), 1e-6);

                // Once elapsed time exceeds wave window (simulating scroll later), CardAnimator leaves card at rest
                CardAnimator.animateDeal(sampleCard, 2, false, 5_000.0);
                assertFalse(CardAnimator.isAnimating(sampleCard));
                assertEquals(1.0, sampleCard.getOpacity(), 1e-6);
                assertEquals(0.0, sampleCard.getTranslateX(), 1e-6);
                assertEquals(0.0, sampleCard.getTranslateY(), 1e-6);
                assertEquals(1.0, sampleCard.getScaleX(), 1e-6);
                assertEquals(0.0, sampleCard.getRotate(), 1e-6);
                return null;
            });
        } finally {
            fx(() -> {
                window.stop();
                window.stage.close();
                return null;
            });
        }
    }

    @Test
    void entireViewportDealsOnceAndRecycledRowsKeepCurrentPlaytime() throws Exception {
        Library library = new Library(dir.resolve("library.properties"));
        library.settingValue("coverSize", "134");
        library.settingValue("offline", "true");
        for (int i = 0; i < 1200; i++)
            library.add(new Game("fixture:" + i, "Game %04d".formatted(i), "Local",
                    "", "fixture-" + i + ".exe", "", true, "", 0, false));
        fx(() -> {
            var window = new MainWindow(new Stage(), library, dir);
            try {
                window.stage.show();
                var shelf = window.shelfView();
                for (int[] size : List.of(new int[]{820, 570}, new int[]{2300, 1440})) {
                    window.root.resize(size[0], size[1]);
                    window.navigate("Todos os jogos");
                    window.root.applyCss();
                    window.root.layout();
                    var tiles = visibleTiles(shelf);
                    assertEquals(1200, shelf.shownCount());
                    assertTrue(size[0] < 1000 ? tiles.size() > 1 : tiles.size() > 18);
                    assertTrue(shelf.lookupAll(".game-tile").size() < 200, "Expected a virtualized viewport");
                    double previous = -1;
                    for (var tile : tiles) {
                        assertTrue(CardAnimator.isAnimating(tile), tile.getAccessibleText());
                        var animation = tile.getProperties().values().stream()
                                .filter(javafx.animation.ParallelTransition.class::isInstance)
                                .map(javafx.animation.ParallelTransition.class::cast).findFirst().orElseThrow();
                        double delay = animation.getDelay().toMillis();
                        assertTrue(delay > previous && delay <= 448.01);
                        previous = delay;
                    }
                }
                long wave = shelf.currentWaveId();
                var tile = visibleTiles(shelf).getFirst();
                var status = (Label) tile.lookup(".running-badge");
                assertFalse(status.isVisible());
                var time = (Label) tile.lookup(".muted");
                String initial = time.getText();
                library.checkpoint(new Session("first", "fixture:0", 100, 225, 125), 125);
                shelf.monitorTick(Set.of("fixture:0"));
                assertSame(tile, visibleTiles(shelf).getFirst());
                assertTrue(status.isVisible());
                assertNotEquals(initial, time.getText());
                var list = (ListView<?>) shelf.lookup(".game-list");
                list.scrollTo(list.getItems().size() - 1);
                window.root.layout();
                assertTrue(visibleTiles(shelf).stream().noneMatch(CardAnimator::isAnimating));
                shelf.monitorTick(Set.of());
                list.scrollTo(0);
                window.root.layout();
                var recycled = visibleTiles(shelf).getFirst();
                assertEquals(time.getText(), ((Label) recycled.lookup(".muted")).getText());
                assertFalse(recycled.lookup(".running-badge").isVisible());
                assertEquals(wave, shelf.currentWaveId());
                library.settingValue("animations", "false");
                window.navigate("Todos os jogos");
                window.root.layout();
                assertTrue(visibleTiles(shelf).stream().noneMatch(CardAnimator::isAnimating));
            } finally {
                window.stop();
                window.stage.hide();
                NetworkPolicy.offline(false);
            }
            return null;
        });
    }

    private static List<javafx.scene.Node> visibleTiles(LibraryView shelf) {
        var flow = (javafx.scene.control.skin.VirtualFlow<?>) shelf.lookup(".game-list").lookup(".virtual-flow");
        List<javafx.scene.Node> tiles = new ArrayList<>();
        for (int i = flow.getFirstVisibleCell().getIndex(); i <= flow.getLastVisibleCell().getIndex(); i++) {
            var cell = flow.getVisibleCell(i);
            if (!cell.isEmpty())
                tiles.addAll(((javafx.scene.layout.HBox) cell.getGraphic()).getChildren());
        }
        return tiles;
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledOnOs(org.junit.jupiter.api.condition.OS.WINDOWS)
    void hiddenWindowTracksAndPersistsUntilTheProcessExits() throws Exception {
        var executable = Files.copy(Path.of(System.getenv("SystemRoot"), "System32", "ping.exe"), dir.resolve("OrbitFixture.exe"));
        Path props = dir.resolve("library.properties");
        Library lib = new Library(props);
        lib.settingValue("update.auto", "false");
        lib.settingValue("scanOnStart", "false");
        lib.settingValue("offline", "true");
        lib.add(new Game("local:fixture", "Fixture", "Local", "", executable.toString(), "", true, "", 0, false));
        var window = fx(() -> {
            var app = new MainWindow(new Stage(), lib, dir);
            app.show();
            app.stage.hide();
            return app;
        });
        Process fixture = new ProcessBuilder(executable.toString(), "-t", "127.0.0.1")
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            awaitCondition(() -> lib.get("local:fixture").seconds() >= 2);
            assertFalse(fx(window.stage::isShowing));
            fixture.destroyForcibly().waitFor();
            awaitCondition(() -> window.tracker.sessions().isEmpty());
            awaitCondition(() -> {
                var copy = new Library(props);
                return copy.history("local:fixture").size() == 1
                        && copy.get("local:fixture").seconds() == lib.get("local:fixture").seconds();
            });
        } finally {
            fixture.destroyForcibly();
            fx(() -> { window.stop(); NetworkPolicy.offline(false); return null; });
        }
    }

    private static void awaitCondition(Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (!condition.call()) {
            assertTrue(System.nanoTime() < deadline, "Timed out waiting for the condition");
            Thread.sleep(100);
        }
    }

    @Test
    void artworkSharesDecodesAndEvictsByPixelCost() throws Exception {
        var path = dir.resolve("solid.png");
        ImageIO.write(new BufferedImage(600, 900, BufferedImage.TYPE_INT_RGB), "png", path.toFile());
        assertTrue(Files.size(path) < 16_384);
        var art = new Artwork(dir);
        try {
            var first = loadCover(art, 0, path);
            assertEquals(384, first.getWidth());
            assertSame(first, loadCover(art, 0, path));
            for (int i = 1; i <= 20; i++) loadCover(art, i, path);
            assertNotSame(first, loadCover(art, 0, path), "Decoded pixels should exceed 16 MiB");
            assertTrue(Files.isRegularFile(path));
        } finally {
            fx(() -> { art.close(); return null; });
        }
    }

    private static javafx.scene.image.Image loadCover(Artwork art, int i, Path file) throws Exception {
        var result = new CompletableFuture<javafx.scene.image.Image>();
        Game g = new Game("cache:" + i, "Cover", "Local", "", "", "", true, "", 0, false);
        fx(() -> { art.load(g, Artwork.Kind.COVER, file.toString(), result::complete); return null; });
        return result.get(5, TimeUnit.SECONDS);
    }

    @Test
    void detachingLastPosterCancelsSharedLookup() throws Exception {
        var started = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        NetworkPolicy.offline(false);
        var art = new Artwork(dir, url -> {
            calls.incrementAndGet();
            started.countDown();
            try { Thread.sleep(15000); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); interrupted.countDown(); }
            return new Artwork.HttpPayload(404, "", new byte[0]);
        });
        var container = new StackPane();
        var stage = fx(() -> {
            Stage s = new Stage();
            Game g = new Game("steam:123", "Poster", "Steam", "", "", "", true, "", 0, false);
            for (int i = 0; i < 2; i++)
                container.getChildren().add(new br.com.gameshelf.ui.Poster(g, Artwork.Kind.COVER, "", art));
            s.setScene(new Scene(container, 100, 150));
            s.show();
            container.layout();
            return s;
        });
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            fx(() -> { container.getChildren().removeFirst(); return null; });
            assertEquals(1, interrupted.getCount());
            fx(() -> { container.getChildren().clear(); return null; });
            assertTrue(interrupted.await(5, TimeUnit.SECONDS));
            assertEquals(1, calls.get());
        } finally {
            fx(() -> { stage.hide(); art.close(); return null; });
        }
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
