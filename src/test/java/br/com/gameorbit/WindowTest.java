package br.com.gameorbit;

import br.com.gameorbit.service.i18n.LanguagePreference;
import br.com.gameorbit.service.i18n.LocalizationService;
import br.com.gameorbit.service.update.ReleaseInfo;
import br.com.gameorbit.ui.Artwork;
import br.com.gameorbit.ui.CardAnimator;
import br.com.gameorbit.ui.GameOrbitDialog;
import br.com.gameorbit.ui.SplashScreen;
import br.com.gameorbit.ui.TrayPopupMenu;
import br.com.gameorbit.ui.UpdateDialog;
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

@EnabledIfSystemProperty(named = "gameorbit.uiTest", matches = "true")
final class WindowTest {
    @TempDir Path dir;

    @BeforeAll
    static void initFx() {
        FxToolkit.start();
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
        boolean live = Boolean.getBoolean("gameorbit.liveArt");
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
                window.navigate(Page.ALL_GAMES);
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
                    window.navigate(Page.ALL_GAMES);
                    snapshot(window.stage.getScene(), "capas-" + size);
                }
                lib.settingValue("coverSize", "176");
                window.navigate(Page.ALL_GAMES);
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
                window.navigate(Page.SETTINGS);
                snapshot(window.stage.getScene(), "settings-i18n-pt");
                window.applyLanguage(LanguagePreference.EN_US);
                window.root.applyCss();
                window.root.layout();
                assertEquals(Page.SETTINGS, window.page());
                assertTrue(window.root.lookupAll(".page-title").stream().anyMatch(n -> ((Label) n).getText().equals("Settings")));
                snapshot(window.stage.getScene(), "settings-i18n-en");

                // Diagnostics panel screenshots (en-US and pt-BR) + real performance metrics
                window.navigate(Page.DIAGNOSTICS);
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
                window.navigate(Page.ABOUT);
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

                window.navigate(Page.FAVORITES);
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
                window.navigate(Page.STATS);
                window.root.applyCss();
                window.root.layout();
                window.navigate(Page.SETTINGS);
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
    void keyboardAndScreenReaderSupportOnLibraryTiles() throws Exception {
        Path uiDir = Files.createDirectories(dir.resolve("a11y-ui"));
        Library lib = new Library(uiDir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        lib.add(new Game("steam:620", "Portal 2", "Steam", "C:/Steam/Portal 2", "", "steam://rungameid/620", true, "", 3600, true));
        lib.add(new Game("steam:400", "Portal", "Steam", "C:/Steam/Portal", "", "steam://rungameid/400", true, "", 60, false));

        MainWindow window = fx(() -> new MainWindow(new Stage(), lib, uiDir));
        try {
            fx(() -> {
                window.stage.show();
                window.navigate(Page.ALL_GAMES);
                window.root.applyCss();
                window.root.layout();

                var tiles = window.shelfView().lookupAll(".game-tile");
                assertEquals(2, tiles.size());
                for (var tile : tiles) {
                    assertTrue(tile.isFocusTraversable(), "tiles are reachable with Tab");
                    assertEquals(javafx.scene.AccessibleRole.BUTTON, tile.getAccessibleRole());
                    assertFalse(tile.getAccessibleHelp() == null || tile.getAccessibleHelp().isBlank());
                }
                assertTrue(tiles.stream().anyMatch(n -> n.getAccessibleText().equals("Portal 2 · Steam · Favorito")));
                assertTrue(tiles.stream().anyMatch(n -> n.getAccessibleText().equals("Portal · Steam")));

                // Every sidebar entry has a name for screen readers, also when the menu is collapsed.
                var nav = window.root.getLeft().lookupAll(".nav");
                assertFalse(nav.isEmpty());
                for (var n : nav) assertFalse(n.getAccessibleText() == null || n.getAccessibleText().isBlank(), n.toString());

                // Enter on a focused tile opens the details, exactly like a click.
                var first = tiles.iterator().next();
                first.requestFocus();
                var before = window.root.getCenter();
                first.fireEvent(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED, "", "",
                        javafx.scene.input.KeyCode.ENTER, false, false, false, false));
                assertNotSame(before, window.root.getCenter(), "Enter opens the game details");
                return null;
            });
        } finally {
            fx(() -> { window.stop(); window.stage.hide(); return null; });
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

        String css = Objects.requireNonNull(getClass().getResource("/css/gameorbit.css")).toExternalForm();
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
                window.navigate(Page.ALL_GAMES);
                window.root.applyCss();
                window.root.layout();

                // Platform, Installation (default: installed games only) and Sort
                assertEquals(3, window.shelfView().filterControlCount());
                var combos = window.shelfView().lookupAll(".combo-box").stream()
                        .map(n -> (ComboBox<?>) n).toList();
                assertEquals(3, combos.size());
                ComboBox<?> installFilter = combos.stream().filter(cb -> cb.getItems().contains("Indisponíveis")).findFirst().orElseThrow();
                assertEquals(List.of("Instalados", "Indisponíveis", "Desinstalados", "Qualquer instalação"), installFilter.getItems());
                assertEquals("Instalados", installFilter.getValue());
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
                window.navigate(Page.FAVORITES);
                window.root.applyCss();
                window.root.layout();
                assertEquals(1, window.shelfView().shownCount());
                window.navigate(Page.platform("Steam"));
                window.root.applyCss();
                window.root.layout();
                assertEquals(1, window.shelfView().shownCount());

                // Reinstall Beast of Reincarnation: reappears automatically with preserved data and no duplicates
                lib.merge(new Detector.Result(List.of(g1, g2.withSeconds(0).withFavorite(false)), List.of(), Detector.ALL_DETECTED_PLATFORMS, Set.of(), Set.of()));
                window.navigate(Page.ALL_GAMES);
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
    void isolatedTestDataShowsAnUnmistakableBanner() throws Exception {
        Path uiDir = Files.createDirectories(dir.resolve("isolated-ui"));
        Library lib = new Library(uiDir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        boolean before = GameOrbitApp.isolated;
        GameOrbitApp.isolated = true;
        MainWindow window = null;
        try {
            window = fx(() -> new MainWindow(new Stage(), lib, uiDir));
            MainWindow w = window;
            fx(() -> {
                Label banner = (Label) w.root.getTop();
                assertNotNull(banner, "isolated copies show a banner on every page");
                assertEquals("isolated-banner", banner.getId());
                assertTrue(banner.getText().startsWith("BUILD DE TESTE"), banner.getText());
                assertTrue(banner.getText().contains(uiDir.toString()), "names the data folder in use");
                assertTrue(w.stage.getTitle().contains("dados de teste isolados"));
                return null;
            });
        } finally {
            GameOrbitApp.isolated = before;
            if (window != null) {
                MainWindow w = window;
                fx(() -> {
                    w.stop();
                    w.stage.close();
                    return null;
                });
            }
        }
        MainWindow normal = fx(() -> new MainWindow(new Stage(), lib, uiDir));
        try {
            fx(() -> {
                assertNull(normal.root.getTop(), "the normal app shows no test banner");
                return null;
            });
        } finally {
            fx(() -> {
                normal.stop();
                normal.stage.close();
                return null;
            });
        }
    }

    @Test
    void gamesOnARemovedDriveLeaveTheInstalledViewAndCannotBePlayed() throws Exception {
        Path uiDir = Files.createDirectories(dir.resolve("removed-drive-ui"));
        Library lib = new Library(uiDir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        lib.settingValue("list", "true");
        Game onC = new Game("steam:10", "Jogo no C", "Steam", "C:\\GameOrbitSimulated\\Steam\\steamapps\\common\\C", "", "steam://rungameid/10", true, "", 60, false);
        Game onD = new Game("steam:20", "Jogo no SSD removido", "Steam", "D:\\GameOrbitSimulated\\SteamLibrary\\steamapps\\common\\D", "", "steam://rungameid/20", true, "", 19_440, true);
        // Never played, favorite: hidden everywhere while its drive is gone, back when it returns.
        Game onDZero = new Game("steam:30", "Nunca jogado no SSD", "Steam", "D:\\GameOrbitSimulated\\SteamLibrary\\steamapps\\common\\Z", "", "steam://rungameid/30", true, "", 0, true);
        Set<Character> mounted = new HashSet<>(List.of('C', 'D'));
        java.util.function.Predicate<Path> drives = p -> p.getRoot() == null || mounted.contains(Character.toUpperCase(p.getRoot().toString().charAt(0)));
        lib.reconcile(new Detector.Result(List.of(onC, onD, onDZero), List.of(), Detector.ALL_DETECTED_PLATFORMS, Set.of(), Set.of()), drives, WindowsShortcut.SHELL);

        MainWindow window = fx(() -> new MainWindow(new Stage(), lib, uiDir));
        try {
            fx(() -> {
                window.stage.show();
                window.navigate(Page.ALL_GAMES);
                window.root.applyCss();
                window.root.layout();
                assertEquals(3, window.shelfView().shownCount());

                mounted.remove('D');
                lib.refreshAvailability(drives, WindowsShortcut.SHELL);
                window.availabilityChanged();
                window.root.applyCss();
                window.root.layout();
                assertEquals(1, window.shelfView().shownCount(), "the removed drive's game is not shown as installed");
                assertTrue(window.shelfView().lookupAll(".label").stream()
                        .anyMatch(n -> n instanceof Label l && "1 jogo   /   Todas as plataformas".equals(l.getText())), "count reflects available games");

                // Optional filter: the unavailable game is still there, marked and not playable.
                ComboBox<?> install = window.shelfView().lookupAll(".combo-box").stream().map(n -> (ComboBox<?>) n)
                        .filter(cb -> cb.getItems().contains("Indisponíveis")).findFirst().orElseThrow();
                install.getSelectionModel().select(1);
                window.root.applyCss();
                window.root.layout();
                assertEquals(1, window.shelfView().shownCount(), "only the played one: the never-played game is hidden");
                assertTrue(window.shelfView().lookupAll(".game-tile").stream()
                        .noneMatch(n -> n.getAccessibleText() != null && n.getAccessibleText().contains("Nunca jogado")));
                assertTrue(window.shelfView().lookupAll(".label").stream().anyMatch(n -> n instanceof Label l && "Indisponível".equals(l.getText())));
                assertTrue(window.shelfView().lookupAll(".game-tile").stream()
                        .anyMatch(n -> n.getAccessibleText() != null && n.getAccessibleText().contains("Jogo no SSD removido") && n.getAccessibleText().endsWith("Indisponível")));
                var menu = window.actions.menu(lib.get(onD.id()));
                assertTrue(menu.getItems().getFirst().isDisable(), "Play is disabled for an unavailable installation");
                install.getSelectionModel().select(3);
                window.root.applyCss();
                window.root.layout();
                assertEquals(2, window.shelfView().shownCount(), "any installation: installed + played history only");
                assertTrue(lib.get(onDZero.id()).favorite(), "the hidden record keeps its favorite");

                // History is untouched; Favorites follow the same rule by default.
                Game kept = lib.get(onD.id());
                assertTrue(kept.installed());
                assertTrue(kept.favorite());
                assertEquals(19_440, kept.seconds());
                window.navigate(Page.FAVORITES);
                window.root.applyCss();
                window.root.layout();
                assertEquals(0, window.shelfView().shownCount());

                // Drive reconnected.
                mounted.add('D');
                lib.refreshAvailability(drives, WindowsShortcut.SHELL);
                window.availabilityChanged();
                window.navigate(Page.ALL_GAMES);
                window.root.applyCss();
                window.root.layout();
                assertEquals(3, window.shelfView().shownCount(), "reconnected: the never-played game is back");
                assertFalse(window.actions.menu(lib.get(onD.id())).getItems().getFirst().isDisable());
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
                    window.navigate(Page.ALL_GAMES);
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
                window.navigate(Page.ALL_GAMES);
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

    @Test
    void statisticsPeriodsCardsPersistAndFollowTheLanguage() throws Exception {
        Path props = dir.resolve("library.properties");
        Library lib = new Library(props);
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        lib.settingValue("offline", "true");
        java.time.ZoneId zone = java.time.ZoneId.systemDefault();
        java.time.ZonedDateTime now = java.time.ZonedDateTime.of(2026, 11, 30, 15, 0, 0, 0, zone);
        lib.add(new Game("local:a", "Alpha", "Local", "", "", "", true, "", 0, false));
        lib.add(new Game("local:b", "Beta", "Local", "", "", "", true, "", 0, false));
        lib.add(new Game("local:old", "Legacy", "Local", "", "", "", true, "", 36_000, false)); // hours without sessions
        long today10 = now.withHour(10).toEpochSecond(), twoDaysAgo = now.minusDays(2).toEpochSecond(), old = now.minusDays(20).toEpochSecond();
        lib.checkpoint(new Session("s1", "local:a", today10, today10 + 3600, 3600), 3600);
        lib.checkpoint(new Session("s2", "local:b", twoDaysAgo, twoDaysAgo + 7200, 7200), 7200);
        lib.checkpoint(new Session("s3", "local:a", old, old + 1800, 1800), 1800);
        lib.save();
        MainWindow window = fx(() -> {
            var w = new MainWindow(new Stage(), lib, dir);
            w.clock = java.time.Clock.fixed(now.toInstant(), zone);
            w.stage.show();
            w.navigate(Page.STATS);
            return w;
        });
        try {
            ActivityView all = fx(() -> (ActivityView) window.root.getCenter());
            assertEquals(StatsPeriod.ALL_TIME, all.period(), "full history is the default");
            assertEquals(List.of("local:old", "local:b", "local:a"), fx(() -> cardIds(all)));
            assertEquals(36_000 + 3 * 3600 + 1800, fx(() -> all.stats().total), "undated hours stay in the full history");

            fx(() -> { segment(window, StatsPeriod.LAST_7_DAYS).fire(); return null; });
            assertEquals("7d", lib.setting(StatsPeriod.SETTING, ""));
            assertEquals(List.of("local:b", "local:a"), fx(() -> cardIds(all)), "sorted by time in the period; idle games hidden");
            ActivityCard alpha = fx(() -> all.visibleCards().stream().filter(c -> c.gameId.equals("local:a")).findFirst().orElseThrow());
            assertEquals(0.5, fx(alpha::shareValue), 1e-9, "bar relative to the most played game of the period");
            assertEquals(7, fx(() -> all.stats().buckets.size()), "chart follows the period");
            assertEquals(javafx.scene.AccessibleRole.BUTTON, alpha.getAccessibleRole());
            assertTrue(alpha.isFocusTraversable());
            assertTrue(fx(alpha::getAccessibleText).startsWith("Alpha · "));
            fx(() -> {
                window.stage.setWidth(1180);
                window.stage.setHeight(900);
                snapshot(window.stage.getScene(), "stats-7d-dark");
                lib.settingValue("light", "true");
                window.applyTheme();
                snapshot(window.stage.getScene(), "stats-7d-light");
                window.stage.setWidth(740);
                snapshot(window.stage.getScene(), "stats-7d-narrow");
                lib.settingValue("light", "false");
                window.applyTheme();
                return null;
            });

            fx(() -> { segment(window, StatsPeriod.TODAY).fire(); return null; });
            assertEquals(List.of("local:a"), fx(() -> cardIds(all)));
            assertSame(alpha, fx(() -> all.visibleCards().iterator().next()), "cards and their images are reused across periods");
            assertEquals(8, fx(() -> all.stats().buckets.size()));
            fx(() -> { segment(window, StatsPeriod.TODAY).fire(); return null; }); // clicking the selected option keeps it
            assertTrue(fx(() -> segment(window, StatsPeriod.TODAY).isSelected()));

            fx(() -> { window.clock = java.time.Clock.fixed(now.plusDays(40).toInstant(), zone); all.update(); return null; });
            assertTrue(fx(() -> all.visibleCards().isEmpty()));
            assertNotNull(fx(() -> { shown(window); return findLabel(all, window.i18n.t("stats.empty")); }), "empty period shows zero and a message");
            assertEquals(0, fx(() -> all.stats().total));
            fx(() -> { window.clock = java.time.Clock.fixed(now.toInstant(), zone); segment(window, StatsPeriod.LAST_7_DAYS).fire(); return null; });

            fx(() -> { window.navigate(Page.ALL_GAMES); window.navigate(Page.STATS); return null; });
            assertEquals(StatsPeriod.LAST_7_DAYS, fx(() -> ((ActivityView) window.root.getCenter()).period()), "kept across pages");

            fx(() -> { window.applyLanguage(LanguagePreference.EN_US); return null; });
            assertEquals(Page.STATS, window.page());
            ActivityView english = fx(() -> (ActivityView) window.root.getCenter());
            assertEquals(StatsPeriod.LAST_7_DAYS, english.period());
            assertEquals("Last 7 days", fx(() -> segment(window, StatsPeriod.LAST_7_DAYS).getText()));
            assertNotNull(fx(() -> { shown(window); return findLabel(english, "Time played"); }));

            ActivityCard beta = fx(() -> english.visibleCards().iterator().next());
            fx(() -> {
                beta.fireEvent(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED, "", "",
                        javafx.scene.input.KeyCode.ENTER, false, false, false, false));
                return null;
            });
            assertNull(fx(() -> ((ActivityView) window.root.getCenter()).period()), "Enter on a card opens the game details");
        } finally {
            fx(() -> { window.stop(); window.stage.hide(); NetworkPolicy.offline(false); return null; });
        }
        Library reopened = new Library(props);
        assertEquals("7d", reopened.setting(StatsPeriod.SETTING, ""), "kept after restarting");
        assertEquals(36_000, reopened.get("local:old").seconds(), "the filter never changes the history");
        assertEquals(3 * 3600 + 1800, reopened.get("local:a").seconds() + reopened.get("local:b").seconds());
    }

    private static List<String> cardIds(ActivityView view) {
        return view.visibleCards().stream().map(c -> c.gameId).toList();
    }

    private static ToggleButton segment(MainWindow window, StatsPeriod period) {
        return (ToggleButton) shown(window).lookupAll(".segment").stream()
                .filter(n -> n.getUserData() == period).findFirst().orElseThrow();
    }

    private static javafx.scene.Parent shown(MainWindow window) {
        window.root.applyCss();
        window.root.layout();
        return window.root;
    }

    private static javafx.scene.Node shown(MainWindow window, String selector) {
        return shown(window).lookup(selector);
    }

    private static Label findLabel(javafx.scene.Parent parent, String text) {
        for (javafx.scene.Node n : parent.lookupAll(".label"))
            if (n instanceof Label l && text.equals(l.getText())) return l;
        return null;
    }

    @Test
    void backupSettingsShowCountsAndOfferCleanupOnlyWhenThereIsSomethingToRemove() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"), new StorageReliabilityTest.FakeCodec());
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        lib.save();
        for (int i = 0; i < 7; i++) {
            Path copy = dir.resolve("before-restore-" + java.util.UUID.randomUUID() + ".db");
            try (var c = java.sql.DriverManager.getConnection("jdbc:sqlite:" + copy); var sql = c.createStatement()) {
                sql.execute("CREATE TABLE game(id TEXT)"); sql.execute("CREATE TABLE session(id TEXT)");
                sql.execute("CREATE TABLE setting(name TEXT)"); sql.execute("PRAGMA application_id=" + Backups.ROUTINE_MARK);
            }
        }
        Files.writeString(dir.resolve("gameorbit-backup.db"), "manual copy, never removed");
        MainWindow window = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            fx(() -> { window.stage.show(); window.navigate(Page.SETTINGS); return null; });
            Button clean = null;
            for (int i = 0; i < 100 && (clean == null || clean.isDisable()); i++) {
                Thread.sleep(50);
                clean = fx(() -> (Button) shown(window, "#backups-clean"));
            }
            assertNotNull(clean);
            assertFalse(clean.isDisable(), "7 automatic copies: 2 can be removed");
            String routine = fx(() -> ((Label) shown(window, "#backups-routine")).getText());
            assertTrue(routine.startsWith("Backups automáticos: 7 ("), routine);
            String kept = fx(() -> ((Label) shown(window, "#backups-kept")).getText());
            assertTrue(kept.contains(": 0 backups de") && kept.contains(" e 1 outro arquivo de banco "), kept);
            // The cleanup itself (after the confirmation dialog) is covered by BackupsTest.
        } finally {
            fx(() -> { window.stop(); window.stage.hide(); return null; });
        }
    }

    @Test
    void startupSettingsReflectTheRegistryAndPreferences() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        var key = new StartupRegistrationTest.FakeRunKey();
        key.values.put("OneDrive", "\"C:\\OneDrive\\OneDrive.exe\" /background");
        Path exe = Files.createDirectories(dir.resolve("Jogos Portateis/GameOrbit")).resolve("GameOrbit.exe");
        Files.writeString(exe, "MZ");
        MainWindow window = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            fx(() -> {
                window.stage.show();
                window.startup = new StartupRegistration(key, exe);
                window.navigate(Page.SETTINGS);
                CheckBox with = (CheckBox) shown(window, "#startup-with-windows");
                CheckBox minimized = (CheckBox) shown(window, "#startup-minimized");
                assertFalse(with.isSelected(), "off by default");
                assertFalse(minimized.isSelected(), "off by default");
                assertFalse(with.isDisable());
                assertEquals("Iniciar com o Windows", with.getAccessibleText());
                with.fire();
                assertEquals(StartupRegistration.command(exe), key.values.get("GameOrbit"));
                with.fire();
                assertNull(key.values.get("GameOrbit"));
                assertEquals(1, key.values.size(), "other entries untouched");
                minimized.fire();
                assertEquals("true", lib.setting("startup.minimized", ""));

                key.values.put("GameOrbit", "\"" + exe + "\" --startup");
                window.navigate(Page.SETTINGS);
                assertTrue(((CheckBox) shown(window, "#startup-with-windows")).isSelected(), "reads the real state when opened");
                assertTrue(((CheckBox) shown(window, "#startup-minimized")).isSelected());

                var approved = new StartupRegistrationTest.FakeApprovalKey();
                approved.values.put("GameOrbit", StartupRegistrationTest.WINDOWS_DISABLED.clone());
                window.startup = new StartupRegistration(key, approved, exe);
                window.navigate(Page.SETTINGS);
                CheckBox offInWindows = (CheckBox) shown(window, "#startup-with-windows");
                assertFalse(offInWindows.isSelected(), "turned off in Task Manager shows as off");
                assertNotNull(findLabel(shown(window), window.i18n.t("settings.startup.disabledByWindows")));
                offInWindows.fire();
                assertArrayEquals(StartupRegistration.APPROVED_ENABLED, approved.values.get("GameOrbit"), "turning it on again in GameOrbit");
                assertTrue(offInWindows.isSelected());
                window.startup = new StartupRegistration(key, exe);

                key.fail = true;
                window.navigate(Page.SETTINGS);
                CheckBox failing = (CheckBox) shown(window, "#startup-with-windows");
                assertFalse(failing.isSelected());
                assertNotNull(findLabel(shown(window), window.i18n.t("settings.startup.readError")));
                failing.fire();
                assertFalse(failing.isSelected(), "a failed change is not shown as applied");
                key.fail = false;

                window.startup = new StartupRegistration(key, null);
                window.navigate(Page.SETTINGS);
                assertTrue(((CheckBox) shown(window, "#startup-with-windows")).isDisable(), "development run");
                assertNotNull(findLabel(shown(window), window.i18n.t("settings.startup.unsupported")));
                return null;
            });
        } finally {
            fx(() -> { window.stop(); window.stage.hide(); return null; });
        }
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledOnOs(org.junit.jupiter.api.condition.OS.WINDOWS)
    void directLaunchSettingIsOffByDefaultAndUndoesOnlyItsOption() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        Path launcherDir = Files.createDirectories(dir.resolve("minecraft-launcher"));
        Path settingsFile = launcherDir.resolve("launcher_settings.json");
        Files.writeString(settingsFile, "{\"additionalCEFOptions\": [\"disable-gpu\"]}");
        Path featureData = dir.resolve("direct-launch-data");
        java.util.concurrent.atomic.AtomicBoolean launcherOpen = new java.util.concurrent.atomic.AtomicBoolean();
        MainWindow window = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            fx(() -> {
                window.stage.show();
                // Never the real %APPDATA% file in tests.
                window.minecraftLauncherSettings = br.com.gameorbit.directlaunch.MinecraftLauncherSettings.forDataDir(settingsFile, featureData, launcherOpen::get);
                window.navigate(Page.SETTINGS);
                CheckBox minecraft = (CheckBox) shown(window, "#direct-launch-minecraft");
                assertFalse(minecraft.isSelected(), "off by default");
                assertFalse(minecraft.isDisable());
                assertFalse(window.flag(MainWindow.DIRECT_LAUNCH_MINECRAFT, false));
                assertNotNull(findLabel(shown(window), window.i18n.t("settings.directLaunch.uninstallNote")));

                // Turned on by GameOrbit (the confirmation dialog is covered elsewhere): it records that it added the option.
                window.minecraftLauncherSettings.enable();
                lib.settingValue(MainWindow.DIRECT_LAUNCH_MINECRAFT, "true");
                window.navigate(Page.SETTINGS);
                minecraft = (CheckBox) shown(window, "#direct-launch-minecraft");
                assertTrue(minecraft.isSelected());
                minecraft.fire(); // turning off asks nothing and removes only GameOrbit's option
                assertEquals("false", lib.setting(MainWindow.DIRECT_LAUNCH_MINECRAFT, ""));
                assertEquals("{\"additionalCEFOptions\": [\"disable-gpu\"]}", Files.readString(settingsFile));

                // Turned off while the launcher is open: nothing is written now; removed once it is closed.
                window.minecraftLauncherSettings.enable();
                lib.settingValue(MainWindow.DIRECT_LAUNCH_MINECRAFT, "true");
                window.navigate(Page.SETTINGS);
                launcherOpen.set(true);
                ((CheckBox) shown(window, "#direct-launch-minecraft")).fire();
                assertEquals("false", lib.setting(MainWindow.DIRECT_LAUNCH_MINECRAFT, ""));
                assertEquals("true", lib.setting(MainWindow.DIRECT_LAUNCH_CLEANUP, ""));
                assertEquals("{\"additionalCEFOptions\": [\"disable-gpu\", \"force-renderer-accessibility\"]}", Files.readString(settingsFile));
                launcherOpen.set(false);
                if (!MainWindow.minecraftLauncherRunning()) {
                    window.navigate(Page.SETTINGS);
                    assertEquals("false", lib.setting(MainWindow.DIRECT_LAUNCH_CLEANUP, ""));
                    assertEquals("{\"additionalCEFOptions\": [\"disable-gpu\"]}", Files.readString(settingsFile));
                }

                // Enabling while the launcher is open is refused (its exit would overwrite the change).
                launcherOpen.set(true);
                assertThrows(br.com.gameorbit.directlaunch.MinecraftLauncherSettings.LauncherOpenException.class,
                        window.minecraftLauncherSettings::enable);
                launcherOpen.set(false);

                window.minecraftLauncherSettings = new br.com.gameorbit.directlaunch.MinecraftLauncherSettings(launcherDir.resolve("missing.json"), null);
                window.navigate(Page.SETTINGS);
                assertTrue(((CheckBox) shown(window, "#direct-launch-minecraft")).isDisable());
                assertNotNull(findLabel(shown(window), window.i18n.t("settings.directLaunch.unavailable")));
                return null;
            });
        } finally {
            fx(() -> { window.stop(); window.stage.hide(); return null; });
        }
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledOnOs(org.junit.jupiter.api.condition.OS.WINDOWS)
    void startMinimizedStaysInTheTrayAndOpensOnRequest() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("update.auto", "false");
        lib.settingValue("scanOnStart", "false");
        lib.settingValue("offline", "true");
        var window = fx(() -> {
            var app = new MainWindow(new Stage(), lib, dir);
            app.startup = new StartupRegistration(new StartupRegistrationTest.FakeRunKey(), null);
            app.show(false);
            return app;
        });
        try {
            if (window.tray.available()) {
                Thread.sleep(2500); // at least one monitor cycle
                assertFalse(fx(window.stage::isShowing), "started in the tray, no window");
            } else {
                assertTrue(fx(window.stage::isIconified), "without a tray the window starts minimized");
            }
            InstanceGuard.signalRunningInstance(dir); // what a manual launch does
            awaitCondition(() -> fx(() -> window.stage.isShowing() && !window.stage.isIconified()));
        } finally {
            fx(() -> { window.stop(); window.stage.hide(); NetworkPolicy.offline(false); return null; });
        }
    }

    @Test
    void theInstallersCloseRequestClosesNormallyAndTheFinalSaveIsLogged() throws Exception {
        Files.writeString(dir.resolve(InstanceGuard.CLOSE_FOR_UPDATE_REQUEST), ""); // left by an earlier installation
        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("update.auto", "false");
        lib.settingValue("scanOnStart", "false");
        lib.settingValue("offline", "true");
        var exits = new java.util.concurrent.atomic.AtomicInteger();
        var window = fx(() -> {
            var app = new MainWindow(new Stage(), lib, dir);
            app.exitAction = exits::incrementAndGet;
            app.ownExecutable = dir.resolve("Programs/GameOrbit/GameOrbit.exe").toString();
            app.startup = new StartupRegistration(new StartupRegistrationTest.FakeRunKey(), null);
            app.show(false);
            return app;
        });
        boolean stopped = false;
        try {
            assertFalse(Files.exists(dir.resolve(InstanceGuard.CLOSE_FOR_UPDATE_REQUEST)), "a stale request is discarded at startup");
            Thread.sleep(2500); // at least one monitor cycle: nothing asked this instance to close
            assertEquals(0, exits.get(), "a request from before this start never closes it");

            lib.settingValue("accent", "#123456"); // unsaved change, saved by the normal exit
            Files.writeString(dir.resolve(InstanceGuard.CLOSE_FOR_UPDATE_REQUEST), dir.resolve("Other/GameOrbit.exe").toString()); // another installation's update
            Thread.sleep(2500);
            assertEquals(0, exits.get(), "a request for another installation never closes it");
            assertFalse(Files.exists(dir.resolve(InstanceGuard.CLOSE_FOR_UPDATE_REQUEST)), "and is removed");
            Files.writeString(dir.resolve(InstanceGuard.CLOSE_FOR_UPDATE_REQUEST), window.ownExecutable); // what the installer writes
            awaitCondition(() -> exits.get() == 1);
            assertTrue(window.closingForUpdate());
            assertFalse(Files.exists(dir.resolve(InstanceGuard.CLOSE_FOR_UPDATE_REQUEST)), "the request is consumed");

            fx(() -> { window.stop(); window.stage.hide(); return null; }); // what Platform.exit runs
            stopped = true;
            assertEquals("#123456", new Library(dir.resolve("library.properties")).setting("accent", ""), "saved before exiting");
            String log = Files.readString(dir.resolve("logs/gameorbit.log"));
            assertTrue(log.indexOf("Closing for an update") >= 0
                    && log.indexOf("Closed for an update: final checkpoint saved") > log.indexOf("Closing for an update"), log);
        } finally {
            if (!stopped) fx(() -> { window.stop(); window.stage.hide(); return null; });
            NetworkPolicy.offline(false);
        }
    }

    @Test
    void activityArtFallsBackFromBannerToCoverToPlaceholder() throws Exception {
        Path wide = dir.resolve("wide.png"), tall = dir.resolve("tall.png");
        ImageIO.write(new BufferedImage(920, 430, BufferedImage.TYPE_INT_RGB), "png", wide.toFile());
        ImageIO.write(new BufferedImage(600, 900, BufferedImage.TYPE_INT_RGB), "png", tall.toFile());
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        NetworkPolicy.offline(false);
        var art = new Artwork(dir, url -> {
            calls.incrementAndGet();
            return new Artwork.HttpPayload(404, "", new byte[0]);
        });
        var container = new javafx.scene.layout.VBox(4);
        var arts = fx(() -> {
            var list = List.of(
                    new br.com.gameorbit.ui.ActivityArt(new Game("local:wide", "Wide", "Local", "", "", "", true, "", 0, false), wide.toString(), "", art),
                    new br.com.gameorbit.ui.ActivityArt(new Game("local:tall", "Tall", "Local", "", "", "", true, "", 0, false), dir.resolve("missing.png").toString(), tall.toString(), art),
                    new br.com.gameorbit.ui.ActivityArt(new Game("local:none", "None", "Local", "", "", "", true, "", 0, false), "", "", art));
            for (var a : list) {
                a.setPrefSize(ActivityCard.ART_WIDTH, ActivityCard.ART_HEIGHT);
                a.setMaxSize(ActivityCard.ART_WIDTH, ActivityCard.ART_HEIGHT);
            }
            container.getChildren().setAll(list);
            Stage s = new Stage();
            s.setScene(new Scene(container, 220, 300));
            s.show();
            return list;
        });
        try {
            awaitCondition(() -> fx(() -> arts.stream().noneMatch(a -> a.mode() == br.com.gameorbit.ui.ActivityArt.Mode.LOADING)));
            assertEquals(List.of(br.com.gameorbit.ui.ActivityArt.Mode.BANNER, br.com.gameorbit.ui.ActivityArt.Mode.COVER,
                    br.com.gameorbit.ui.ActivityArt.Mode.PLACEHOLDER), fx(() -> arts.stream().map(br.com.gameorbit.ui.ActivityArt::mode).toList()));
            var coverView = (javafx.scene.image.ImageView) fx(() -> arts.get(1).getChildrenUnmodifiable().get(2));
            double ratio = fx(() -> coverView.getFitWidth() / coverView.getFitHeight());
            assertEquals(600.0 / 900.0, ratio, 0.01, "the vertical cover is shown whole, not stretched");
            assertTrue(fx(coverView::getFitHeight) <= ActivityCard.ART_HEIGHT + 0.5);

            int before = calls.get();
            fx(() -> { container.getChildren().clear(); container.getChildren().setAll(arts); container.layout(); return null; });
            Thread.sleep(300);
            assertEquals(before, calls.get(), "no new lookups when cards are shown again");
            assertEquals(br.com.gameorbit.ui.ActivityArt.Mode.COVER, fx(() -> arts.get(1).mode()));
        } finally {
            fx(() -> { ((Stage) container.getScene().getWindow()).hide(); art.close(); return null; });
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
            assertSame(first, loadCover(art, 99, path), "two games pointing to the same file share one decode");
            for (int i = 1; i <= 20; i++) {
                Path copy = dir.resolve("solid-" + i + ".png");
                Files.copy(path, copy);
                loadCover(art, i, copy);
            }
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
                container.getChildren().add(new br.com.gameorbit.ui.Poster(g, Artwork.Kind.COVER, "", art));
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
            assertEquals(Page.platform(platform), window.page());
            assertTrue(button.getStyleClass().contains("selected"));
            assertSame(scroll, window.root.getLeft().lookup(".scroll-pane"));
            assertEquals(position, scroll.getVvalue(), 1e-8);
            var viewport = scroll.lookup(".viewport");
            assertTrue(viewport.localToScene(viewport.getLayoutBounds()).intersects(button.localToScene(button.getLayoutBounds())), title);
        }
    }

    /** Beta 5: local game review dialog on synthetic installations (nothing real is scanned). */
    @Test
    void localGamesDialogLetsTheUserAcceptCorrectAndRejectSuggestions() throws Exception {
        Path games = Files.createDirectories(dir.resolve("Games"));
        java.util.function.BiFunction<Path, Integer, Path> pe = (file, sub) -> {
            try {
                Files.createDirectories(file.getParent());
                java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(0x300).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                b.put(0, (byte) 'M').put(1, (byte) 'Z');
                b.putInt(0x3C, 0x80);
                b.put(0x80, (byte) 'P').put(0x81, (byte) 'E');
                b.putShort(0x80 + 4 + 20 + 68, (short) (int) sub);
                Files.write(file, b.array());
                return file;
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        };
        Path sure = pe.apply(games.resolve("Sure Game/SureGame.exe"), 2);
        Files.writeString(games.resolve("Sure Game/UnityPlayer.dll"), "x");
        Files.createDirectories(games.resolve("Sure Game/SureGame_Data/Managed"));
        Path maybe = pe.apply(games.resolve("Maybe Game/MaybeGame/Binaries/Win64/MaybeGame-Win64-Shipping.exe"), 2);
        Files.createDirectories(games.resolve("Maybe Game/MaybeGame/Content/Paks"));
        Files.writeString(games.resolve("Maybe Game/MaybeGame/Content/Paks/p.pak"), "x");
        var sources = new br.com.gameorbit.localgames.LocalGameSources() {
            @Override public List<ShortcutRef> shortcuts() { return List.of(new ShortcutRef(dir.resolve("Sure.lnk"), sure, false, false)); }
            @Override public List<UninstallEntry> uninstallEntries() { return List.of(new UninstallEntry("Sure Game", "Studio", games.resolve("Sure Game"), sure)); }
            @Override public List<Path> gameFolders() { return List.of(games); }
        };
        br.com.gameorbit.localgames.ExecutableMetadata.Reader meta = exe -> exe.equals(sure)
                ? new br.com.gameorbit.localgames.ExecutableMetadata("Sure Game", "Studio", "Sure Game", "SureGame.exe")
                : br.com.gameorbit.localgames.ExecutableMetadata.EMPTY;
        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        MainWindow window = fx(() -> new MainWindow(new Stage(), lib, dir));
        var service = new br.com.gameorbit.localgames.LocalGameService(lib, sources, meta,
                new br.com.gameorbit.localgames.LocalGameDetector.Config(3000, 400, List.of()));
        window.localGamesFactory = () -> service;
        try {
            fx(() -> { window.stage.show(); return null; });
            LocalGamesDialog ui = fx(() -> new LocalGamesDialog(window, window.localGames()));
            var dialog = fx(ui::show);
            assertTrue(waitFor(() -> fx(() -> ui.rowsForTest().size() == 2)), "two suggestions");
            fx(() -> {
                var pane = dialog.getDialogPane();
                pane.applyCss();
                pane.layout();
                var texts = pane.lookupAll(".label").stream().map(n -> ((Label) n).getText()).toList();
                assertTrue(texts.contains("Alta confiança"), texts.toString());
                assertTrue(texts.contains("Precisa da sua confirmação"), texts.toString());
                assertTrue(texts.stream().anyMatch(t -> t.startsWith("Por quê:") && t.contains("Unity")), texts.toString());
                assertEquals(0, lib.snapshot().size(), "nothing is added until the user confirms");
                snapshot(dialog.getDialogPane().getScene(), "local-games-dialog-suggestions-pt");
                var rows = ui.rowsForTest();
                assertTrue(rows.get(0).pick().isSelected(), "the high-confidence one is pre-selected");
                assertFalse(rows.get(1).pick().isSelected(), "the ambiguous one is not");
                rows.get(0).name().setText("Meu Jogo Certo");
                rows.get(1).pick().setSelected(true);
                return null;
            });
            fx(() -> {
                var buttons = dialog.getDialogPane().lookupAll(".button").stream().filter(n -> n instanceof Button).map(n -> (Button) n).toList();
                // Add only the first row: unselect the second, add; then reject the second.
                ui.rowsForTest().get(1).pick().setSelected(false);
                buttons.stream().filter(b -> b.getText().equals("Adicionar selecionados")).findFirst().orElseThrow().fire();
                return null;
            });
            assertTrue(waitFor(() -> fx(() -> lib.snapshot().size() == 1)));
            Game added = lib.snapshot().get(0);
            assertEquals("Meu Jogo Certo", added.name());
            assertEquals("Local", added.platform());
            assertEquals(sure.toString(), added.executable());
            fx(() -> {
                ui.rowsForTest().get(0).pick().setSelected(true);
                dialog.getDialogPane().lookupAll(".button").stream().filter(n -> n instanceof Button b && b.getText().equals("Rejeitar selecionados"))
                        .findFirst().map(n -> (Button) n).orElseThrow().fire();
                return null;
            });
            assertTrue(waitFor(() -> fx(() -> ui.rowsForTest().isEmpty())));
            assertTrue(lib.setting("local.rejected", "").toLowerCase().contains("maybegame-win64-shipping.exe"), "rejection remembered");
            fx(() -> {
                snapshot(dialog.getDialogPane().getScene(), "local-games-dialog-pt");
                dialog.close();
                return null;
            });
        } finally {
            fx(() -> { window.stop(); window.stage.hide(); return null; });
        }
    }

    /** Beta 5 manual-validation bug: with the analysis sections expanded the page was clipped and could not be scrolled. */
    @Test
    void storagePageScrollsToTheBottomWithEverySectionExpanded() throws Exception {
        scrollScenario(LanguagePreference.PT_BR, false);
        scrollScenario(LanguagePreference.EN_US, true);
        scrollScenario(LanguagePreference.EN_US, false);
        scrollScenario(LanguagePreference.PT_BR, true);
    }

    private void scrollScenario(LanguagePreference language, boolean light) throws Exception {
        Path base = Files.createDirectories(dir.resolve("scroll-" + language.code() + (light ? "-light" : "-dark")));
        Path fakeRoot = Files.createDirectories(base.resolve("FakeDrive"));
        var probe = new br.com.gameorbit.storage.VolumeProbe() {
            @Override public List<Path> roots() { return List.of(fakeRoot); }
            @Override public DriveType driveType(Path r) { return DriveType.FIXED; }
            @Override public Path mountRoot(Path p) { return fakeRoot; }
            @Override public StoreInfo store(Path r) { return new StoreInfo("Fake", "NTFS", 100L << 20, 40L << 20, 4096); }
            @Override public br.com.gameorbit.storage.StorageVolume.Media media(Path r) { return br.com.gameorbit.storage.StorageVolume.Media.SSD; }
            @Override public br.com.gameorbit.storage.StorageVolume.Bus bus(Path r) { return br.com.gameorbit.storage.StorageVolume.Bus.NVME; }
        };
        var caches = new ArrayList<br.com.gameorbit.storage.GraphicsCache>();
        var entries = new ArrayList<br.com.gameorbit.storage.BreakdownLocator.Entry>();
        for (int i = 0; i < 12; i++) {
            Path c = Files.createDirectories(fakeRoot.resolve("caches/c" + i));
            Files.write(c.resolve("x.bin"), new byte[1000 + i]);
            caches.add(br.com.gameorbit.storage.GraphicsCache.of(br.com.gameorbit.storage.GraphicsCache.Vendor.STEAM, "" + (100 + i), c.toRealPath(), "" + (100 + i)));
            Path d = Files.createDirectories(fakeRoot.resolve("known/k" + i));
            Files.write(d.resolve("y.bin"), new byte[2000 + i]);
            entries.add(new br.com.gameorbit.storage.BreakdownLocator.Entry(br.com.gameorbit.storage.BreakdownCategory.DOCUMENTS, "Folder " + i, d.toRealPath()));
        }
        Library lib = new Library(base.resolve("library.properties"));
        lib.settingValue("language", language.code());
        lib.settingValue("light", Boolean.toString(light));
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        MainWindow window = fx(() -> new MainWindow(new Stage(), lib, base));
        window.storageFactory = d -> {
            var vs = new br.com.gameorbit.storage.VolumeService(probe);
            var s = new br.com.gameorbit.storage.StorageService(vs, new br.com.gameorbit.storage.InstallPathResolver(vs, List.of()),
                    new br.com.gameorbit.storage.ManifestSizes(base.resolve("Epic")), br.com.gameorbit.storage.DirectorySizer::nio,
                    br.com.gameorbit.storage.MeasurementCache.inDataDir(d), java.time.Clock.systemUTC(), 2, 1);
            s.cacheSource(() -> caches);
            s.breakdownSource(() -> entries);
            return s;
        };
        try {
            fx(() -> {
                window.stage.setWidth(window.stage.getMinWidth());
                window.stage.setHeight(window.stage.getMinHeight());
                window.stage.show();
                window.navigate(Page.STORAGE);
                return null;
            });
            assertTrue(waitFor(() -> fx(() -> window.storage().cacheMeasurements().size() == 12 && !window.storage().busy())));
            fx(() -> {
                for (String css : List.of(".storage-cache-panel", ".storage-detail-panel")) ((TitledPane) window.root.lookup(css)).setExpanded(true);
                ((StorageView) window.root.lookup(".storage-page")).render();
                window.root.applyCss();
                window.root.layout();
                return null;
            });
            ScrollPane page = fx(() -> (ScrollPane) window.root.lookup(".storage-page-scroll"));
            assertNotNull(page, "the Storage page must be scrollable: its content is taller than the window");
            fx(() -> {
                window.root.applyCss();
                window.root.layout();
                assertEquals(ScrollPane.ScrollBarPolicy.NEVER, page.getHbarPolicy(), "no horizontal overflow");
                double content = page.getContent().getLayoutBounds().getHeight(), viewport = page.getViewportBounds().getHeight();
                assertTrue(content > viewport + 50, "with everything expanded the page is taller than the window: " + content + " vs " + viewport);
                assertTrue(page.getContent().getLayoutBounds().getWidth() <= page.getViewportBounds().getWidth() + 1, "content never wider than the viewport");
                // Page Down moves by about a viewport, End reaches the bottom.
                page.setVvalue(0);
                page.fireEvent(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED, "", "", javafx.scene.input.KeyCode.PAGE_DOWN, false, false, false, false));
                assertTrue(page.getVvalue() > 0.05, "Page Down scrolls: " + page.getVvalue() + " content=" + content + " viewport=" + viewport + " children=" + ((javafx.scene.layout.VBox) page.getContent()).getChildren().stream().map(n -> n.getClass().getSimpleName() + ":" + (int) n.getLayoutBounds().getHeight()).toList());
                page.fireEvent(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED, "", "", javafx.scene.input.KeyCode.END, false, false, false, false));
                assertEquals(1.0, page.getVvalue(), 1e-6);
                window.root.layout();
                // The bottom of the page (the installed games panel) is inside the viewport.
                var panel = window.root.lookup(".storage-list").getParent();
                var b = panel.localToScene(panel.getBoundsInLocal());
                var v = page.localToScene(page.getBoundsInLocal());
                assertTrue(b.getMaxY() <= v.getMaxY() + 2, "bottom of the games list is reachable: " + b + " in " + v);
                // Mouse wheel over the page content scrolls it.
                page.setVvalue(0);
                var tree = window.root.lookup(".storage-detail-panel");
                tree.fireEvent(new javafx.scene.input.ScrollEvent(javafx.scene.input.ScrollEvent.SCROLL, 5, 5, 5, 5, false, false, false, false, true, false,
                        0, -300, 0, -300, javafx.scene.input.ScrollEvent.HorizontalTextScrollUnits.NONE, 0, javafx.scene.input.ScrollEvent.VerticalTextScrollUnits.NONE, 0, 0, null));
                assertTrue(page.getVvalue() > 0, "wheel scrolls the page: " + page.getVvalue());
                snapshot(window.stage.getScene(), "storage-scroll-bottom-" + language.code() + (light ? "-light" : "-dark"));
                return null;
            });
            // Real OS input (JavaFX Robot): the wheel goes through hit testing exactly like a person's mouse, over the
            // cache rows first and then over whatever is under the pointer as the page moves (including the games list).
            fx(() -> {
                page.setVvalue(0);
                window.stage.toFront();
                window.stage.requestFocus();
                window.root.layout();
                var vb = page.localToScreen(page.getBoundsInLocal());
                new javafx.scene.robot.Robot().mouseMove(vb.getMinX() + vb.getWidth() * 0.45, vb.getMinY() + vb.getHeight() * 0.5);
                return null;
            });
            int notches = 0;
            double firstStep = -1;
            while (notches < 60 && fx(() -> page.getVvalue()) < 0.999) {
                fx(() -> { new javafx.scene.robot.Robot().mouseWheel(1); return null; });
                notches++;
                Thread.sleep(40);
                if (notches == 1) {
                    Thread.sleep(150);
                    firstStep = fx(() -> page.getVvalue() * (page.getContent().getLayoutBounds().getHeight() - page.getViewportBounds().getHeight()));
                }
            }
            double reached = fx(() -> page.getVvalue());
            assertTrue(firstStep >= 60, "one real wheel notch moves the page at least 60 px (was " + firstStep + ")");
            assertEquals(1.0, reached, 1e-3, "real wheel input reaches the bottom of the page within 60 notches (" + notches + " used; content=" + fx(() -> page.getContent().getLayoutBounds().getHeight()) + " viewport=" + fx(() -> page.getViewportBounds().getHeight()) + " first step=" + firstStep + ")");
            fx(() -> {
                window.root.layout();
                var panel = window.root.lookup(".storage-list").getParent();
                assertTrue(panel.localToScene(panel.getBoundsInLocal()).getMaxY() <= page.localToScene(page.getBoundsInLocal()).getMaxY() + 2,
                        "the games list is visible at the bottom after real wheel input");
                return null;
            });
            // Real keyboard: a click on the page background gives the page the focus; End, Home and Page Down scroll it.
            fx(() -> {
                page.setVvalue(0);
                window.root.layout();
                var title = window.root.lookup(".storage-page .page-title");
                var b = title.localToScreen(title.getBoundsInLocal());
                var robot = new javafx.scene.robot.Robot();
                robot.mouseMove(b.getMaxX() + 40, b.getCenterY());
                robot.mouseClick(javafx.scene.input.MouseButton.PRIMARY);
                return null;
            });
            Thread.sleep(150);
            fx(() -> { new javafx.scene.robot.Robot().keyType(javafx.scene.input.KeyCode.END); return null; });
            Thread.sleep(150);
            assertEquals(1.0, fx(() -> page.getVvalue()), 1e-3, "End reaches the bottom");
            fx(() -> { new javafx.scene.robot.Robot().keyType(javafx.scene.input.KeyCode.HOME); return null; });
            Thread.sleep(150);
            assertEquals(0.0, fx(() -> page.getVvalue()), 1e-3, "Home returns to the top");
            fx(() -> { new javafx.scene.robot.Robot().keyType(javafx.scene.input.KeyCode.PAGE_DOWN); return null; });
            Thread.sleep(150);
            assertTrue(fx(() -> page.getVvalue()) > 0.05, "Page Down scrolls");
            // With the focus on a closed combo box (the sort order), the page keys still scroll the page.
            fx(() -> {
                page.setVvalue(0);
                window.root.lookup(".storage-detail-panel").lookupAll(".combo-box").stream().findFirst().orElseThrow().requestFocus();
                new javafx.scene.robot.Robot().keyType(javafx.scene.input.KeyCode.END);
                return null;
            });
            Thread.sleep(150);
            assertEquals(1.0, fx(() -> page.getVvalue()), 1e-3, "End from a closed combo box scrolls the page");
            // A measurement finishing while the user is scrolled down must not jump back to the top.
            fx(() -> {
                page.setVvalue(0.6);
                window.root.layout();
                return null;
            });
            double before = fx(() -> page.getVvalue() * (page.getContent().getLayoutBounds().getHeight() - page.getViewportBounds().getHeight()));
            fx(() -> { window.storage().refreshCaches(true); return null; });
            assertTrue(waitFor(() -> fx(() -> !window.storage().busy())));
            fx(() -> { ((StorageView) window.root.lookup(".storage-page")).render(); window.root.layout(); return null; });
            Thread.sleep(300);
            double after = fx(() -> { window.root.layout(); return page.getVvalue() * (page.getContent().getLayoutBounds().getHeight() - page.getViewportBounds().getHeight()); });
            assertEquals(before, after, 4.0, "scroll position (px) kept when results arrive");
            // Maximized / larger window: still scrollable or fully shown, never clipped.
            fx(() -> { window.stage.setWidth(1400); window.stage.setHeight(900); window.root.applyCss(); window.root.layout(); return null; });
            fx(() -> {
                double content = page.getContent().getLayoutBounds().getHeight(), viewport = page.getViewportBounds().getHeight();
                page.setVvalue(1);
                var panel = window.root.lookup(".storage-list").getParent();
                assertTrue(panel.localToScene(panel.getBoundsInLocal()).getMaxY() <= page.localToScene(page.getBoundsInLocal()).getMaxY() + 2, "bottom reachable at 1400x900 (" + content + "/" + viewport + ")");
                return null;
            });
        } finally {
            fx(() -> { window.stop(); window.stage.hide(); return null; });
        }
    }

    /** Beta 5: detailed analysis on a fake drive root (a temporary folder), so no real folder is measured. */
    @Test
    void detailedAnalysisMeasuresOnDemandAndListsLargestFolders() throws Exception {
        Path fakeRoot = Files.createDirectories(dir.resolve("FakeDrive")).toRealPath(); // real path: CI temp folders can be 8.3 short names
        var probe = new br.com.gameorbit.storage.VolumeProbe() {
            @Override public List<Path> roots() { return List.of(fakeRoot); }
            @Override public DriveType driveType(Path r) { return DriveType.FIXED; }
            @Override public Path mountRoot(Path p) { return fakeRoot; }
            @Override public StoreInfo store(Path r) { return new StoreInfo("Fake", "NTFS", 100L << 20, 40L << 20, 4096); }
            @Override public br.com.gameorbit.storage.StorageVolume.Media media(Path r) { return br.com.gameorbit.storage.StorageVolume.Media.SSD; }
            @Override public br.com.gameorbit.storage.StorageVolume.Bus bus(Path r) { return br.com.gameorbit.storage.StorageVolume.Bus.NVME; }
        };
        Path downloads = Files.createDirectories(fakeRoot.resolve("Users/me/Downloads"));
        Files.write(downloads.resolve("big.iso"), new byte[3_000_000]);
        Path temp = Files.createDirectories(fakeRoot.resolve("Users/me/Temp"));
        Files.write(temp.resolve("t.tmp"), new byte[500_000]);
        Path misc = Files.createDirectories(fakeRoot.resolve("Other/deep/er"));
        Files.write(misc.resolve("m.bin"), new byte[200_000]);
        List<br.com.gameorbit.storage.BreakdownLocator.Entry> entries = List.of(
                new br.com.gameorbit.storage.BreakdownLocator.Entry(br.com.gameorbit.storage.BreakdownCategory.DOWNLOADS, "Downloads", downloads.toRealPath()),
                new br.com.gameorbit.storage.BreakdownLocator.Entry(br.com.gameorbit.storage.BreakdownCategory.TEMPORARY, "Temp", temp.toRealPath()));
        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        MainWindow window = fx(() -> new MainWindow(new Stage(), lib, dir));
        window.storageFactory = d -> {
            var vs = new br.com.gameorbit.storage.VolumeService(probe);
            var s = new br.com.gameorbit.storage.StorageService(vs, new br.com.gameorbit.storage.InstallPathResolver(vs, List.of()),
                    new br.com.gameorbit.storage.ManifestSizes(dir.resolve("Epic")), br.com.gameorbit.storage.DirectorySizer::nio,
                    br.com.gameorbit.storage.MeasurementCache.inDataDir(d), java.time.Clock.systemUTC(), 2, 1);
            s.breakdownSource(() -> entries);
            return s;
        };
        try {
            fx(() -> {
                window.stage.setWidth(window.stage.getMinWidth());
                window.stage.setHeight(window.stage.getMinHeight());
                window.stage.show();
                window.navigate(Page.STORAGE);
                return null;
            });
            assertTrue(waitFor(() -> fx(() -> !window.storage().volumes().isEmpty())));
            assertEquals(0, window.storage().folderMeasurements().size(), "nothing is measured until the user asks");
            TitledPane panel = fx(() -> (TitledPane) window.root.lookup(".storage-detail-panel"));
            fx(() -> { panel.setExpanded(true); return null; });
            Button analyze = fx(() -> (Button) panel.getContent().lookupAll(".button").stream()
                    .filter(n -> n instanceof Button b && b.getText().equals("Analisar categorias")).findFirst().orElseThrow());
            fx(() -> { analyze.fire(); return null; });
            assertTrue(waitFor(() -> fx(() -> {
                window.storage().awaitIdle(1, TimeUnit.MILLISECONDS);
                ((StorageView) window.root.getCenter()).render();
                return !window.storage().busy() && window.storage().folderMeasurements().values().stream()
                        .filter(br.com.gameorbit.storage.StorageMeasurement::hasSize).count() == 2;
            })), "both known folders measured");
            fx(() -> {
                ((StorageView) window.root.lookup(".storage-page")).render();
                window.root.applyCss();
                window.root.layout();
                var rows = window.root.lookupAll(".storage-detail-card").stream()
                        .flatMap(n -> ((javafx.scene.Parent) n).lookupAll(".label").stream()).map(n -> ((Label) n).getText()).toList();
                assertTrue(rows.contains("Downloads"), rows.toString());
                assertTrue(rows.contains("Temp"), rows.toString());
                assertTrue(rows.contains("Downloads"), "category chip");
                assertTrue(rows.contains("Espaço não classificado"), "the remainder is always shown: " + rows);
                // Every folder is one self-contained card: header, path, numbers and size bar in the same container, cards apart.
                java.util.function.Supplier<java.util.Map<String, String>> pairing = () -> {
                    var map = new java.util.LinkedHashMap<String, String>();
                    var cards = new ArrayList<javafx.scene.layout.VBox>();
                    for (var n : window.root.lookupAll(".storage-detail-card")) cards.add((javafx.scene.layout.VBox) n);
                    javafx.geometry.Bounds previous = null;
                    for (var card : cards) {
                        var kids = card.getChildren();
                        assertTrue(kids.get(0) instanceof javafx.scene.layout.HBox, "header first");
                        assertTrue(kids.size() == 4 ? kids.get(3) instanceof ProgressBar : kids.size() == 3, "the size bar closes the card");
                        String name = ((Label) ((javafx.scene.layout.HBox) kids.get(0)).getChildren().get(1)).getText();
                        String path = ((Label) kids.get(1)).getText();
                        map.put(name, path);
                        var cb = card.localToScene(card.getBoundsInLocal());
                        for (var k : kids) assertTrue(cb.contains(k.localToScene(k.getBoundsInLocal())) || k.getBoundsInLocal().getHeight() == 0, "card contains its own content: " + name);
                        if (previous != null) assertTrue(cb.getMinY() >= previous.getMaxY() + 6, "cards do not touch or overlap: " + name);
                        previous = cb;
                    }
                    return map;
                };
                var pairs = pairing.get();
                assertEquals(3, pairs.size(), pairs.toString());
                assertTrue(pairs.get("Downloads").endsWith("Downloads") && pairs.get("Temp").endsWith("Temp"), "each name sits with its own path: " + pairs);
                var order = (java.util.function.Supplier<List<String>>) () -> window.root.lookupAll(".storage-detail-card").stream()
                        .flatMap(n -> ((javafx.scene.Parent) n).lookupAll(".storage-row-name").stream()).map(n -> ((Label) n).getText())
                        .filter(t -> t.equals("Downloads") || t.equals("Temp")).toList();
                assertEquals(List.of("Downloads", "Temp"), order.get(), "default: largest first");
                @SuppressWarnings("unchecked")
                ComboBox<Object> sortBox = (ComboBox<Object>) window.root.lookup(".storage-detail-panel").lookupAll(".combo-box").stream().findFirst().orElseThrow();
                sortBox.setValue(sortBox.getItems().get(2)); // category: "Arquivos temporários" sorts before "Downloads"
                window.root.applyCss();
                window.root.layout();
                assertEquals(List.of("Temp", "Downloads"), order.get(), "sorted by category");
                sortBox.setValue(sortBox.getItems().get(0));
                window.root.layout();
                assertEquals(List.of("Downloads", "Temp"), order.get(), "back to size");
                assertEquals(pairs, pairing.get(), "re-sorting keeps every header with its own path");
                assertTrue(rows.stream().anyMatch(t -> t.contains("MiB · Medido · ") && t.contains("% da unidade") && t.contains("· Medido ")),
                        "size, kind of number, share of the drive and age are all shown on one wrapping line: " + rows);
                return null;
            });
            Button deepScan = fx(() -> (Button) panel.getContent().lookupAll(".button").stream()
                    .filter(n -> n instanceof Button b && b.getText().startsWith("Varredura profunda")).findFirst().orElseThrow());
            fx(() -> { deepScan.fire(); return null; });
            @SuppressWarnings("unchecked")
            TreeView<Object> tree = fx(() -> (TreeView<Object>) panel.getContent().lookup(".storage-detail-tree"));
            assertTrue(waitFor(() -> fx(() -> tree.getRoot() != null && tree.getRoot().getChildren().size() == 2)), "top-level folders of the drive: Users and Other");
            assertTrue(waitFor(() -> fx(() -> {
                window.storage().awaitIdle(1, TimeUnit.MILLISECONDS);
                ((StorageView) window.root.lookup(".storage-page")).render();
                return window.storage().folderJobs() == 0
                        && window.storage().folderMeasurements().containsKey(br.com.gameorbit.storage.StorageService.folderId(fakeRoot.resolve("Users")));
            })));
            fx(() -> {
                snapshot(window.stage.getScene(), "storage-detail-pt-min");
                assertTrue(tree.isVisible());
                return null;
            });
        } finally {
            fx(() -> { window.stop(); window.stage.hide(); return null; });
        }
    }

    /** Beta 5: graphics caches on the Storage page (fake volume, temporary cache folders, nothing real measured). */
    @Test
    void graphicsCachesShowInTheBarAndInTheCollapsedPanelAtMinimumSize() throws Exception {
        Path root = dir.toAbsolutePath().getRoot();
        var probe = new br.com.gameorbit.storage.VolumeProbe() {
            @Override public List<Path> roots() { return List.of(root); }
            @Override public DriveType driveType(Path r) { return DriveType.FIXED; }
            @Override public Path mountRoot(Path p) { return p.getRoot(); }
            @Override public StoreInfo store(Path r) { return new StoreInfo("Jogos", "NTFS", 931L << 30, 210L << 30, 4096); }
            @Override public br.com.gameorbit.storage.StorageVolume.Media media(Path r) { return br.com.gameorbit.storage.StorageVolume.Media.SSD; }
            @Override public br.com.gameorbit.storage.StorageVolume.Bus bus(Path r) { return br.com.gameorbit.storage.StorageVolume.Bus.NVME; }
        };
        Path dx = Files.createDirectories(dir.resolve("FakeCaches/NVIDIA/DXCache"));
        Files.write(dx.resolve("a.bin"), new byte[40_000]);
        Path steam = Files.createDirectories(dir.resolve("FakeLib/steamapps/shadercache/730"));
        Files.write(steam.resolve("b.bin"), new byte[10_000]);
        List<br.com.gameorbit.storage.GraphicsCache> found = List.of(
                br.com.gameorbit.storage.GraphicsCache.of(br.com.gameorbit.storage.GraphicsCache.Vendor.NVIDIA, "DXCache", dx.toRealPath(), ""),
                br.com.gameorbit.storage.GraphicsCache.of(br.com.gameorbit.storage.GraphicsCache.Vendor.STEAM, "730", steam.toRealPath(), "730"));
        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        MainWindow window = fx(() -> new MainWindow(new Stage(), lib, dir));
        window.storageFactory = d -> {
            var vs = new br.com.gameorbit.storage.VolumeService(probe);
            var s = new br.com.gameorbit.storage.StorageService(vs, new br.com.gameorbit.storage.InstallPathResolver(vs, List.of()),
                    new br.com.gameorbit.storage.ManifestSizes(dir.resolve("Epic")), br.com.gameorbit.storage.DirectorySizer::nio,
                    br.com.gameorbit.storage.MeasurementCache.inDataDir(d), java.time.Clock.systemUTC(), 2, 1);
            s.cacheSource(() -> found);
            return s;
        };
        try {
            fx(() -> {
                window.stage.setWidth(window.stage.getMinWidth());
                window.stage.setHeight(window.stage.getMinHeight());
                window.stage.show();
                window.navigate(Page.STORAGE);
                return null;
            });
            assertTrue(waitFor(() -> fx(() -> {
                var s = window.storage();
                s.awaitIdle(1, TimeUnit.MILLISECONDS);
                return !s.busy() && s.cacheMeasurements().size() == 2
                        && s.cacheMeasurements().values().stream().allMatch(br.com.gameorbit.storage.StorageMeasurement::hasSize);
            })), "both cache folders measured");
            fx(() -> {
                StorageView view = (StorageView) window.root.getCenter();
                view.render();
                var panel = (TitledPane) window.root.lookup(".storage-cache-panel");
                assertNotNull(panel);
                assertFalse(panel.isExpanded(), "collapsed until the user opens it");
                panel.setExpanded(true);
                view.render();
                window.root.applyCss();
                window.root.layout();
                assertEquals(2, window.root.lookupAll(".storage-cache-row").size());
                var legend = window.root.lookupAll(".storage-legend-text").stream().map(n -> ((Label) n).getText()).toList();
                assertTrue(legend.stream().anyMatch(t -> t.startsWith("Cache NVIDIA")), legend.toString());
                assertTrue(legend.stream().anyMatch(t -> t.startsWith("Cache Steam")), legend.toString());
                var texts = window.root.lookupAll(".storage-cache-row").stream()
                        .flatMap(n -> ((javafx.scene.Parent) n).lookupAll(".label").stream()).map(n -> ((Label) n).getText()).toList();
                assertTrue(texts.contains("DXCache"), texts.toString());
                assertTrue(texts.contains("AppID da Steam 730 (fora da sua biblioteca)"), texts.toString());
                assertTrue(texts.stream().anyMatch(t -> t.contains("KiB em disco") && t.contains("· Medido ")), "size, size on disk and the age of the measurement share one wrapping line: " + texts);
                assertTrue(window.root.lookupAll(".storage-note").stream().anyMatch(n -> n instanceof Label l && l.getText().startsWith("Somente leitura")));
                var cancel = panel.getContent().lookupAll(".button").stream().filter(n -> n instanceof Button b && b.getText().equals("Cancelar")).findFirst().orElseThrow();
                assertFalse(cancel.isVisible(), "no scan running: nothing to cancel");
                snapshot(window.stage.getScene(), "storage-caches-pt-min");
                return null;
            });
        } finally {
            fx(() -> { window.stop(); window.stage.hide(); return null; });
        }
    }

    /** Beta 3: Storage page with fake volumes and temporary game folders (no real drive is measured). */
    @Test
    void storagePageBarsListKeyboardThemesAndPause() throws Exception {
        Path root = dir.toAbsolutePath().getRoot();
        Path other = Path.of("Z:\\");
        var probe = new br.com.gameorbit.storage.VolumeProbe() {
            @Override public List<Path> roots() { return List.of(root, other); }
            @Override public DriveType driveType(Path r) { return DriveType.FIXED; }
            @Override public Path mountRoot(Path p) { return p.getRoot(); }
            @Override public StoreInfo store(Path r) {
                return r.equals(other) ? new StoreInfo("Arquivo", "NTFS", 1863L << 30, 1500L << 30, 4096)
                        : new StoreInfo("Jogos", "NTFS", 931L << 30, 210L << 30, 4096);
            }
            @Override public br.com.gameorbit.storage.StorageVolume.Media media(Path r) {
                return r.equals(other) ? br.com.gameorbit.storage.StorageVolume.Media.HDD : br.com.gameorbit.storage.StorageVolume.Media.SSD;
            }
            @Override public br.com.gameorbit.storage.StorageVolume.Bus bus(Path r) {
                return r.equals(other) ? br.com.gameorbit.storage.StorageVolume.Bus.SATA : br.com.gameorbit.storage.StorageVolume.Bus.NVME;
            }
        };
        // Fake manifests (sizes of the fixture, clearly not real games).
        Path steamapps = dir.resolve("Lib/steamapps");
        Path cyber = Files.createDirectories(steamapps.resolve("common/Cyberpunk 2077"));
        Files.writeString(steamapps.resolve("appmanifest_1091500.acf"),
                "\"AppState\" { \"appid\" \"1091500\" \"installdir\" \"Cyberpunk 2077\" \"StateFlags\" \"4\" \"SizeOnDisk\" \"" + (78L << 30) + "\" }");
        Path epicManifests = Files.createDirectories(dir.resolve("Epic"));
        Path fortnite = Files.createDirectories(dir.resolve("EpicGames/Fortnite"));
        Files.writeString(epicManifests.resolve("f.item"), "{\"AppName\":\"Fortnite\",\"InstallLocation\":\""
                + fortnite.toString().replace("\\", "\\\\") + "\",\"InstallSize\":" + (31L << 30) + "}");
        Path lol = dir.resolve("Riot Games/League of Legends");
        Files.createDirectories(lol);
        Files.write(lol.resolve("game.bin"), new byte[300_000]);
        Path mc = dir.resolve(".minecraft");
        Files.createDirectories(mc.resolve("saves"));
        Files.write(mc.resolve("saves/world.dat"), new byte[120_000]);

        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        long old = Instant.now().minusSeconds(120L * 86400).getEpochSecond();
        lib.add(new Game("steam:1091500", "Cyberpunk 2077", "Steam", cyber.toString(), "", "steam://rungameid/1091500", true, "", 0, false));
        lib.add(new Game("epic:Fortnite", "Fortnite", "Epic Games", fortnite.toString(), "", "", true, "", 0, false));
        lib.add(new Game("riot:league_of_legends", "League of Legends", "Riot Games", lol.toString(), "", "", true, "", 7200, false));
        lib.add(new Game("riot:tft", "Teamfight Tactics", "Riot Games", lol.toString(), "", "", true, "", 0, false));
        lib.add(new Game("xbox:minecraft_java", "Minecraft: Java Edition", "Xbox", mc.toString(), "", "", true, "", 0, false));
        lib.add(new Game("local:gone", "Jogo removido do disco", "Local", dir.resolve("Gone").toString(), "", "", true, "", 3600, false));
        lib.add(new Game("local:old", "Jogo antigo", "Local", "", "", "", false, "", 0, false));
        lib.checkpoint(new Session("s1", "riot:league_of_legends", old - 3600, old, 3600), 0);

        MainWindow window = fx(() -> new MainWindow(new Stage(), lib, dir));
        window.storageFactory = d -> {
            var vs = new br.com.gameorbit.storage.VolumeService(probe);
            return new br.com.gameorbit.storage.StorageService(vs, new br.com.gameorbit.storage.InstallPathResolver(vs, List.of()),
                    new br.com.gameorbit.storage.ManifestSizes(epicManifests), br.com.gameorbit.storage.DirectorySizer::nio,
                    br.com.gameorbit.storage.MeasurementCache.inDataDir(d), java.time.Clock.systemUTC(), 2, 1);
        };
        try {
            fx(() -> {
                window.stage.setWidth(1280);
                window.stage.setHeight(820);
                window.stage.show();
                window.navigate(Page.STORAGE);
                return null;
            });
            assertTrue(waitFor(() -> fx(() -> {
                window.storage().awaitIdle(1, TimeUnit.MILLISECONDS);
                ((StorageView) window.root.getCenter()).render();
                return !window.storage().busy() && ((StorageView) window.root.getCenter()).listView().getItems().size() == 6;
            })), "six installed games listed (uninstalled one excluded)");

            fx(() -> {
                StorageView view = (StorageView) window.root.getCenter();
                // The wait rendered before reading "not busy": a measurement finishing in between left those rows stale.
                view.render();
                snapshot(window.stage.getScene(), "storage-dark-pt");
                var rows = view.listView().getItems();
                var byId = new HashMap<String, StorageView.Row>();
                for (var r : rows) byId.put(r.game().id(), r);
                assertEquals(78L << 30, byId.get("steam:1091500").measurement().logicalBytes());
                assertEquals(br.com.gameorbit.storage.StorageMeasurement.Source.EPIC_MANIFEST, byId.get("epic:Fortnite").measurement().source());
                assertEquals("Pasta não encontrada", view.sizeText(byId.get("local:gone")), "unknown, never 0 B");
                assertEquals("League of Legends", byId.get("riot:tft").sharedWith(), "TFT shares LoL's folder: counted once");
                assertTrue(byId.get("riot:league_of_legends").insight().unplayed90());
                assertFalse(byId.get("xbox:minecraft_java").insight().any(), "worlds are never suggested as removable");
                assertEquals("steam:1091500", rows.getFirst().game().id(), "largest first");
                assertTrue(window.root.lookupAll(".storage-legend-text").stream().anyMatch(n -> ((Label) n).getText().startsWith("Outros arquivos")));
                assertTrue(window.root.lookupAll(".storage-volume").size() == 2, "all drives: one card per volume");
                view.listView().scrollTo(rows.indexOf(byId.get("xbox:minecraft_java")));
                window.root.applyCss();
                window.root.layout();
                var gamesText = window.root.lookupAll(".storage-chip-info").stream().map(n -> ((Label) n).getText()).toList();
                assertTrue(gamesText.stream().anyMatch(t -> t.startsWith("Inclui seus mundos")), gamesText.toString());

                // One drive, filters and search.
                ToggleButton drive = (ToggleButton) window.root.lookupAll(".segment").stream()
                        .filter(n -> n instanceof ToggleButton t && t.getText().startsWith(root.toString().substring(0, 2))).findFirst().orElseThrow();
                drive.fire();
                assertEquals(1, window.root.lookupAll(".storage-volume").size());
                snapshot(window.stage.getScene(), "storage-drive-pt");
                TextField search = (TextField) window.root.lookup(".storage-page .search-box .text-field");
                search.setText("cyberpunk");
                assertEquals(1, view.listView().getItems().size());
                search.setText("");

                // Keyboard: Enter opens details, back returns to Storage.
                view.listView().requestFocus();
                view.listView().getSelectionModel().select(0);
                view.listView().fireEvent(new javafx.scene.input.KeyEvent(javafx.scene.input.KeyEvent.KEY_PRESSED, "", "",
                        javafx.scene.input.KeyCode.ENTER, false, false, false, false));
                assertInstanceOf(ActivityView.class, window.root.getCenter());
                window.back();
                assertInstanceOf(StorageView.class, window.root.getCenter());
                assertEquals(Page.STORAGE, window.page());

                lib.settingValue("light", "true");
                window.applyTheme();
                snapshot(window.stage.getScene(), "storage-light-pt");
                window.applyLanguage(LanguagePreference.EN_US);
                assertInstanceOf(StorageView.class, window.root.getCenter(), "language switch keeps the page");
                snapshot(window.stage.getScene(), "storage-light-en");
                lib.settingValue("light", "false");
                window.applyTheme();
                window.stage.setWidth(760);
                window.stage.setHeight(560);
                snapshot(window.stage.getScene(), "storage-dark-en-narrow");
                return null;
            });

            // Minimized: measurements pause; restored: they resume.
            fx(() -> {
                window.stage.setIconified(true);
                return null;
            });
            assertTrue(waitFor(() -> fx(() -> window.storage().paused())), "paused while minimized");
            fx(() -> {
                window.stage.setIconified(false);
                return null;
            });
            assertTrue(waitFor(() -> fx(() -> !window.storage().paused())), "resumed when restored");
        } finally {
            fx(() -> {
                window.stop(); // waits for the save applyLanguage started: until it ends, library.db is open
                window.stage.hide();
                return null;
            });
        }
    }

    /**
     * Beta 3 regression: a real (fixture) process keeps being tracked and persisted while the Storage page
     * is open with a walk in progress, while minimized and while in the tray. The walk pauses for the game
     * without stopping the monitor, resumes afterwards, and the page shows the new last session at once.
     */
    @Test
    @org.junit.jupiter.api.condition.EnabledOnOs(org.junit.jupiter.api.condition.OS.WINDOWS)
    void playtimeKeepsCountingWithStoragePageScanningMinimizedAndInTray() throws Exception {
        var executable = Files.copy(Path.of(System.getenv("SystemRoot"), "System32", "ping.exe"), dir.resolve("OrbitFixture.exe"));
        Path props = dir.resolve("library.properties");
        Library lib = new Library(props);
        lib.settingValue("update.auto", "false");
        lib.settingValue("scanOnStart", "false");
        lib.settingValue("offline", "true");
        lib.settingValue("animations", "false");
        Path big = Files.createDirectories(dir.resolve("Games/Big Game"));
        lib.add(new Game("local:fixture", "Fixture", "Local", "", executable.toString(), "", true, "", 0, false));
        lib.add(new Game("local:big", "Big Game", "Local", big.toString(), "", "", true, "", 0, false));
        Path root = dir.toAbsolutePath().getRoot();
        var probe = new br.com.gameorbit.storage.VolumeProbe() {
            @Override public List<Path> roots() { return List.of(root); }
            @Override public DriveType driveType(Path r) { return DriveType.FIXED; }
            @Override public Path mountRoot(Path p) { return p.getRoot(); }
            @Override public StoreInfo store(Path r) { return new StoreInfo("Jogos", "NTFS", 931L << 30, 210L << 30, 4096); }
            @Override public br.com.gameorbit.storage.StorageVolume.Media media(Path r) { return br.com.gameorbit.storage.StorageVolume.Media.SSD; }
            @Override public br.com.gameorbit.storage.StorageVolume.Bus bus(Path r) { return br.com.gameorbit.storage.StorageVolume.Bus.NVME; }
        };
        var listings = new java.util.concurrent.atomic.AtomicInteger();
        var window = fx(() -> {
            var app = new MainWindow(new Stage(), lib, dir);
            app.storageFactory = d -> {
                var vs = new br.com.gameorbit.storage.VolumeService(probe);
                return new br.com.gameorbit.storage.StorageService(vs, new br.com.gameorbit.storage.InstallPathResolver(vs, List.of()),
                        new br.com.gameorbit.storage.ManifestSizes(dir.resolve("NoEpic")), br.com.gameorbit.storage.StorageTestHooks.endlessWalk(listings),
                        br.com.gameorbit.storage.MeasurementCache.inDataDir(d), java.time.Clock.systemUTC(), 2, 1);
            };
            app.show();
            app.navigate(Page.STORAGE);
            return app;
        });
        Process fixture = null;
        try {
            awaitCondition(() -> listings.get() > 3);
            assertFalse(fx(() -> window.storage().paused()), "walking while visible and no game runs");

            fixture = new ProcessBuilder(executable.toString(), "-t", "127.0.0.1").redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            awaitCondition(() -> window.tracker.sessions().containsKey("local:fixture"));
            awaitCondition(() -> fx(() -> window.storage().paused()));
            // The running walk stops at its next folder and goes back to the queue.
            awaitCondition(() -> fx(() -> window.storage().walksRunning() == 0));
            int frozen = listings.get();
            awaitCondition(() -> lib.get("local:fixture").seconds() >= 2);
            assertEquals(frozen, listings.get(), "no folder is read while a game runs");
            assertInstanceOf(StorageView.class, fx(() -> window.root.getCenter()), "counted with the Storage page open");

            long beforeMinimize = lib.get("local:fixture").seconds();
            fx(() -> { window.stage.setIconified(true); return null; });
            awaitCondition(() -> lib.get("local:fixture").seconds() >= beforeMinimize + 2);

            long beforeTray = lib.get("local:fixture").seconds();
            fx(() -> { window.stage.hide(); return null; });
            awaitCondition(() -> lib.get("local:fixture").seconds() >= beforeTray + 2);
            assertEquals(Playtime.ScanStatus.COMPLETED, window.tracker.lastScanStatus(), "the monitor never failed");
            assertTrue(fx(() -> window.storage().paused()));

            fixture.destroyForcibly().waitFor();
            awaitCondition(() -> window.tracker.sessions().isEmpty());
            awaitCondition(() -> {
                var restarted = new Library(props);
                return restarted.history("local:fixture").size() == 1
                        && restarted.get("local:fixture").seconds() == lib.get("local:fixture").seconds();
            });
            assertTrue(fx(() -> window.storage().paused()), "still hidden: walks stay paused after the game");

            fx(() -> {
                window.stage.show();
                window.stage.setIconified(false);
                window.navigate(Page.STORAGE);
                return null;
            });
            awaitCondition(() -> fx(() -> !window.storage().paused()));
            int resumedFrom = listings.get();
            awaitCondition(() -> listings.get() > resumedFrom + 3);

            // A second session while the page is visible: its "last session" refreshes without any other event.
            fixture = new ProcessBuilder(executable.toString(), "-t", "127.0.0.1").redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            awaitCondition(() -> window.tracker.sessions().containsKey("local:fixture"));
            long beforeSecond = lib.get("local:fixture").seconds();
            awaitCondition(() -> lib.get("local:fixture").seconds() >= beforeSecond + 2);
            fixture.destroyForcibly().waitFor();
            awaitCondition(() -> window.tracker.sessions().isEmpty());
            awaitCondition(() -> lib.history("local:fixture").size() == 2);
            long lastEnd = lib.history("local:fixture").stream().mapToLong(Session::end).max().orElseThrow();
            awaitCondition(() -> fx(() -> {
                StorageView view = (StorageView) window.root.getCenter();
                return view.listView().getItems().stream().filter(r -> r.game().id().equals("local:fixture")).anyMatch(r ->
                        r.insight().lastPlayed() != null && r.insight().lastPlayed().getEpochSecond() == lastEnd);
            }));
        } finally {
            if (fixture != null) fixture.destroyForcibly();
            fx(() -> { window.stop(); window.stage.hide(); NetworkPolicy.offline(false); return null; });
            window.storage().close();
        }
    }

    private static boolean waitFor(Callable<Boolean> check) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < end) {
            if (Boolean.TRUE.equals(check.call())) return true;
            Thread.sleep(50);
        }
        return false;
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
