package br.com.gameorbit;

import br.com.gameorbit.deals.DealsQuery;
import br.com.gameorbit.deals.DealsService;
import br.com.gameorbit.service.i18n.LanguagePreference;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.stage.Stage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The Deals page in the real main window, fed by the synthetic fixture (never real provider data).
 * Optional: {@code -Dgameorbit.dealsShots=<feed>} also renders that feed into target/ui-test/deals-real-*.png
 * for manual review (those images are never committed).
 */
@EnabledIfSystemProperty(named = "gameorbit.uiTest", matches = "true")
final class DealsWindowTest {
    @TempDir Path dir;

    @BeforeAll
    static void initFx() {
        FxToolkit.start(); // the toolkit stays up for WindowTest, which exits it
    }

    private static <T> T fx(Callable<T> job) throws Exception {
        FutureTask<T> task = new FutureTask<>(job);
        Platform.runLater(task);
        return task.get(30, TimeUnit.SECONDS);
    }

    private static boolean dealsThreadExists() {
        return Thread.getAllStackTraces().keySet().stream().anyMatch(t -> t.getName().equals("gameorbit-deals"));
    }

    /** The synthetic fixture with its active offers moved into the far future, so the test never ages. */
    private Path feed() throws Exception {
        String text;
        try (InputStream in = getClass().getResourceAsStream("/deals/feed-valid.json")) {
            text = new String(Objects.requireNonNull(in).readAllBytes(), StandardCharsets.UTF_8);
        }
        text = text.replace("2026-12-07T13:00:00Z", "2099-01-01T00:00:00Z")
                .replace("2026-12-10T23:59:00", "2099-12-10T23:59:00")
                .replace("2026-12-09T18:00:00", "2099-12-09T18:00:00");
        Path f = dir.resolve("feed-v1.json");
        Files.writeString(f, text);
        return f;
    }

    private static boolean waitFor(Callable<Boolean> condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < end) {
            if (condition.call()) return true;
            Thread.sleep(25);
        }
        return false;
    }

    private static void awaitLoaded(MainWindow w) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < end) {
            DealsService.State s = fx(() -> w.deals().state());
            if (!s.loading() && s.status() != DealsService.Status.LOADING) {
                fx(() -> { w.dealsView().render(); return null; });
                return;
            }
            Thread.sleep(25);
        }
        fail("feed did not load in time");
    }

    private static List<String> titles(MainWindow w) {
        return w.dealsView().listView().getItems().stream().map(DealsQuery.Item::title).toList();
    }

    private static void layout(MainWindow w) {
        w.root.applyCss();
        w.root.layout();
    }

    /** Scrolls a row into view: only visible rows have cells, and how many fit depends on the screen (CI: 1024x768). */
    private static void showRow(MainWindow w, String title) {
        var list = w.dealsView().listView();
        int index = titles(w).indexOf(title);
        assertTrue(index >= 0, title + " is listed");
        list.scrollTo(index);
        layout(w);
    }

    /** A local feed replaced while the page is open: reloaded in place, keeping the user's search, selection and list. */
    @Test
    void aLocalFeedReplacedWhileThePageIsOpenReloadsWithoutResettingTheList() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        Path feedFile = feed();
        lib.settingValue(MainWindow.DEALS_FEED, feedFile.toString());
        NetworkPolicy.offline(true);
        MainWindow window = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            fx(() -> { window.stage.show(); window.navigate(Page.DEALS); return null; });
            awaitLoaded(window);
            var changes = new java.util.concurrent.CopyOnWriteArrayList<String>();
            fx(() -> {
                DealsView v = window.dealsView();
                layout(window);
                v.searchField().setText("orbit");
                v.render();
                v.listView().getSelectionModel().select(0);
                v.listView().getItems().addListener((javafx.collections.ListChangeListener<DealsQuery.Item>) c -> {
                    while (c.next()) changes.add((c.wasReplaced() ? "replaced " : c.wasRemoved() ? "removed " : "added ") + c.getRemovedSize() + "/" + c.getAddedSize());
                });
                var texts = v.lookupAll(".label").stream().map(n -> ((Label) n).getText()).toList();
                assertTrue(texts.stream().anyMatch(t -> t.startsWith("Carregado em") && t.contains("feed gerado em") && t.contains("válido até")),
                        "loaded time, generated time and validity are all shown: " + texts);
                return null;
            });
            String before = fx(() -> window.dealsView().listView().getSelectionModel().getSelectedItem().title());

            // 1) A newer generation of the same data: new generation time, same rows: the list is not touched.
            String text = Files.readString(feedFile).replace("2026-12-07T10:00:00Z", "2026-12-07T11:30:00Z");
            Path tmp = Files.createTempFile(dir, ".feed-", ".tmp");
            Files.writeString(tmp, text);
            Files.setLastModifiedTime(tmp, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 5_000));
            Files.move(tmp, feedFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            fx(() -> { window.dealsView().pollLocalFeed(); return null; });
            assertTrue(waitFor(() -> fx(() -> window.deals().state().feed() != null
                    && window.deals().state().feed().generatedAt().toString().equals("2026-12-07T11:30:00Z"))), "the new generation was loaded");
            awaitLoaded(window);
            fx(() -> {
                DealsView v = window.dealsView();
                assertEquals("orbit", v.searchField().getText(), "search kept");
                assertEquals(before, v.listView().getSelectionModel().getSelectedItem().title(), "selection kept");
                assertTrue(changes.isEmpty(), "identical rows: the list was not reset: " + changes);
                return null;
            });

            // 2) One price changes: only that row is replaced in place, not the whole list.
            text = text.replace("\"79.90\"", "\"69.90\"");
            tmp = Files.createTempFile(dir, ".feed-", ".tmp");
            Files.writeString(tmp, text);
            Files.setLastModifiedTime(tmp, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 10_000));
            Files.move(tmp, feedFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            fx(() -> { window.dealsView().pollLocalFeed(); return null; });
            assertTrue(waitFor(() -> fx(() -> !changes.isEmpty())), "the changed row was updated");
            awaitLoaded(window);
            fx(() -> {
                assertEquals(1, changes.size(), changes.toString());
                assertTrue(changes.get(0).endsWith("1/1"), "one row replaced in place: " + changes);
                assertEquals("orbit", window.dealsView().searchField().getText());
                return null;
            });

            // 3) A broken file: the last good feed stays on screen, flagged as possibly outdated.
            Files.writeString(feedFile, "{ not json");
            Files.setLastModifiedTime(feedFile, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 20_000));
            fx(() -> { window.dealsView().pollLocalFeed(); return null; });
            assertTrue(waitFor(() -> fx(() -> window.deals().state().status() == DealsService.Status.CACHED)), "kept the last good copy");
            awaitLoaded(window);
            fx(() -> {
                assertFalse(window.dealsView().listView().getItems().isEmpty(), "rows still shown");
                assertEquals(1, changes.size(), "no reset on failure: " + changes);
                return null;
            });
        } finally {
            NetworkPolicy.offline(false);
            fx(() -> { window.stop(); window.stage.hide(); return null; });
        }
    }

    @Test
    void dealsPageLoadsLazilyFiltersSwitchesLanguageAndThemesAndFitsTheMinimumWindow() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        lib.settingValue(MainWindow.DEALS_FEED, feed().toString());
        NetworkPolicy.offline(true); // no Steam artwork or GamerPower thumbnail requests from a test
        MainWindow window = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            fx(() -> {
                window.stage.show();
                layout(window);
                assertFalse(window.dealsStarted(), "nothing created before the page opens");
                assertFalse(dealsThreadExists(), "no Deals thread before the page opens");
                assertFalse(Files.exists(dir.resolve("deals")), "no cache read or written before the page opens");

                // Sidebar: Storage, then Deals, then (further down) Settings.
                List<String> nav = window.root.lookupAll(".nav").stream()
                        .filter(n -> n instanceof Button).map(n -> ((Button) n).getText()).toList();
                int storage = nav.indexOf(window.i18n.t("nav.storage"));
                int deals = nav.indexOf("Promoções");
                int settings = nav.indexOf(window.i18n.t("nav.settings"));
                assertTrue(storage >= 0 && deals == storage + 1 && settings > deals, nav.toString());

                window.navigate(Page.DEALS);
                return null;
            });
            awaitLoaded(window);
            fx(() -> {
                layout(window);
                DealsView v = window.dealsView();
                assertEquals(DealsService.Status.OK, window.deals().state().status());
                assertTrue(window.dealsStarted());
                assertEquals(List.of("Arena Forever", "Moonlit Keep", "Mystery Box", "Open Skies", "Weekend Brawler",
                        "Nebula Tactics", "Comet Drift", "Orbit Racer", "Starlit Farm"), titles(window));
                assertTrue(window.root.lookupAll(".page-title").stream().anyMatch(n -> ((Label) n).getText().equals("Promoções")));
                showRow(window, "Nebula Tactics");
                assertTrue(labels(window).contains("R$ 24,99"), "BRL formatting in the rows");
                showRow(window, "Arena Forever"); // back to the top rows
                assertTrue(labels(window).contains("via GamerPower"));
                showRow(window, "Moonlit Keep");
                assertFalse(window.root.lookupAll(".deals-chip-free-to-keep").isEmpty());
                showRow(window, "Weekend Brawler");
                assertFalse(window.root.lookupAll(".deals-chip-temporary-free-trial").isEmpty());
                showRow(window, "Arena Forever");
                assertFalse(window.root.lookupAll(".deals-chip-free-to-play").isEmpty());
                assertTrue(window.root.lookupAll(".deals-attribution-link").size() == 2, "GG.deals and GamerPower credited");
                assertFalse(window.root.lookup(".deals-stale").isVisible());
                snapshot(window.stage.getScene(), "deals-pt-dark");

                v.searchField().setText("orbit");
                assertEquals(List.of("Orbit Racer"), titles(window));
                v.searchField().setText("");
                v.showBox().setValue(DealsQuery.Show.HISTORICAL_LOWS);
                assertEquals(List.of("Nebula Tactics"), titles(window), "a zero historical low is not a current low");
                v.showBox().setValue(DealsQuery.Show.FREE_NOW);
                assertEquals(5, titles(window).size());
                v.showBox().setValue(DealsQuery.Show.ALL);
                v.rangeBox().setValue(DealsQuery.PriceRange.OVER_200);
                assertEquals(List.of("Starlit Farm"), titles(window));
                v.rangeBox().setValue(DealsQuery.PriceRange.ANY);
                v.sortBox().setValue(DealsQuery.Sort.TITLE);
                assertEquals("Arena Forever", titles(window).getFirst());
                v.searchField().setText("e");

                // Language switch keeps the page and every filter.
                var before = v.criteria();
                window.applyLanguage(LanguagePreference.EN_US);
                layout(window);
                assertEquals(Page.DEALS, window.page());
                assertNotSame(v, window.dealsView(), "texts rebuilt");
                assertEquals(before, window.dealsView().criteria());
                assertTrue(window.root.lookupAll(".page-title").stream().anyMatch(n -> ((Label) n).getText().equals("Deals")));
                window.dealsView().searchField().setText("");
                window.dealsView().sortBox().setValue(DealsQuery.Sort.PRICE_ASC);
                layout(window);
                showRow(window, "Nebula Tactics");
                assertTrue(labels(window).contains("R$ 24,99"), "BRL keeps the Brazilian format in English");
                showRow(window, "Arena Forever"); // back to the top rows
                snapshot(window.stage.getScene(), "deals-en-dark");

                lib.settingValue("light", "true");
                window.applyTheme();
                layout(window);
                assertTrue(window.root.getStyleClass().contains("light"));
                snapshot(window.stage.getScene(), "deals-en-light");
                window.applyLanguage(LanguagePreference.PT_BR);
                layout(window);
                snapshot(window.stage.getScene(), "deals-pt-light");

                // Minimum window size.
                window.stage.setWidth(720);
                window.stage.setHeight(510);
                return null;
            });
            fx(() -> {
                layout(window);
                DealsView v = window.dealsView();
                var b = v.localToScene(v.getLayoutBounds());
                assertTrue(b.getMaxX() <= window.stage.getScene().getWidth() + 0.5,
                        "no horizontal overflow: page ends at " + b.getMaxX() + " of " + window.stage.getScene().getWidth()
                                + " (min width " + v.minWidth(-1) + ", root " + window.root.getWidth() + ")");
                assertTrue(v.listView().getHeight() >= 100, "list still usable: " + v.listView().getHeight());
                snapshot(window.stage.getScene(), "deals-pt-light-min");
                lib.settingValue("light", "false");
                window.applyTheme();
                layout(window);
                snapshot(window.stage.getScene(), "deals-pt-dark-min");

                // Leaving the page drops the view; playtime/library pages still work.
                window.navigate(Page.STORAGE);
                assertNull(window.dealsView());
                window.navigate(Page.ALL_GAMES);
                layout(window);
                window.navigate(Page.DEALS);
                return null;
            });
            fx(() -> {
                assertFalse(window.deals().load(false), "reopening within 15 min reads nothing again");
                return null;
            });

            String real = System.getProperty("gameorbit.dealsShots");
            if (real != null && !real.isBlank()) realShots(window, lib, real);
        } finally {
            fx(() -> {
                window.stop();
                window.stage.hide();
                NetworkPolicy.offline(false);
                return null;
            });
        }
        assertTrue(waitForThreadExit(), "Deals thread ends with the window");
    }

    @Test
    void brokenFeedShowsAnErrorAndNotConfiguredOpensTheSourcePanel() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.EN_US.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        NetworkPolicy.offline(true);
        MainWindow window = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            fx(() -> { window.stage.show(); window.navigate(Page.DEALS); return null; });
            awaitLoaded(window);
            fx(() -> {
                layout(window);
                assertEquals(DealsService.Status.NOT_CONFIGURED, window.deals().state().status());
                assertTrue(window.root.lookup(".deals-source").isVisible(), "source panel offered");
                DealsView v = window.dealsView();
                v.sourceField().setText("http://insecure.example.org/feed.json");
                v.saveSource();
                assertEquals("", lib.setting(MainWindow.DEALS_FEED, ""), "http address refused and not saved");
                assertTrue(labels(window).stream().anyMatch(t -> t.contains("https")), labels(window).toString());
                Path broken = dir.resolve("broken.json");
                Files.writeString(broken, "{\"schemaVersion\":");
                v.sourceField().setText(broken.toString());
                v.saveSource();
                return null;
            });
            awaitLoaded(window);
            fx(() -> {
                layout(window);
                assertEquals(DealsService.Status.ERROR, window.deals().state().status());
                assertEquals(DealsService.Problem.INVALID_JSON, window.deals().state().problem());
                snapshot(window.stage.getScene(), "deals-en-error");
                return null;
            });
        } finally {
            fx(() -> { window.stop(); window.stage.hide(); NetworkPolicy.offline(false); return null; });
        }
    }

    private void realShots(MainWindow window, Library lib, String feed) throws Exception {
        NetworkPolicy.offline(false); // real artwork for a manual review run
        fx(() -> {
            window.stage.setWidth(1280);
            window.stage.setHeight(800);
            lib.settingValue(MainWindow.DEALS_FEED, feed);
            window.navigate(Page.DEALS);
            window.deals().load(true);
            return null;
        });
        awaitLoaded(window);
        Thread.sleep(6000); // artwork downloads
        for (String lang : List.of("pt", "en")) {
            for (boolean light : List.of(false, true)) {
                fx(() -> {
                    window.applyLanguage(lang.equals("pt") ? LanguagePreference.PT_BR : LanguagePreference.EN_US);
                    lib.settingValue("light", Boolean.toString(light));
                    window.applyTheme();
                    return null;
                });
                Thread.sleep(1500);
                fx(() -> { snapshot(window.stage.getScene(), "deals-real-" + lang + "-" + (light ? "light" : "dark")); return null; });
                fx(() -> { window.dealsView().showBox().setValue(DealsQuery.Show.PRICES); return null; });
                Thread.sleep(2500); // Steam artwork for the visible price rows
                fx(() -> {
                    snapshot(window.stage.getScene(), "deals-real-" + lang + "-" + (light ? "light" : "dark") + "-prices");
                    window.dealsView().showBox().setValue(DealsQuery.Show.ALL);
                    return null;
                });
            }
        }
    }

    /**
     * Opt-in measurement ({@code -Dgameorbit.dealsPerf=<feed>}): threads and heap before/after opening the page,
     * time to first rows, and parse time. Prints DEALS_PERF lines; asserts nothing about absolute timings.
     */
    @Test
    @EnabledIfSystemProperty(named = "gameorbit.dealsPerf", matches = ".+")
    void measureDealsPage() throws Exception {
        Path feed = Path.of(System.getProperty("gameorbit.dealsPerf"));
        byte[] bytes = Files.readAllBytes(feed);
        for (int i = 0; i < 20; i++) br.com.gameorbit.deals.FeedParser.parse(bytes); // warm-up
        long t0 = System.nanoTime();
        int runs = 50;
        var parsed = br.com.gameorbit.deals.FeedParser.parse(bytes);
        for (int i = 1; i < runs; i++) br.com.gameorbit.deals.FeedParser.parse(bytes);
        double parseMs = (System.nanoTime() - t0) / 1e6 / runs;

        Library lib = new Library(dir.resolve("library.properties"));
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        lib.settingValue(MainWindow.DEALS_FEED, feed.toString());
        NetworkPolicy.offline(true); // measure the page itself, not artwork downloads
        MainWindow window = fx(() -> new MainWindow(new Stage(), lib, dir));
        try {
            fx(() -> { window.stage.show(); window.navigate(Page.ALL_GAMES); return null; });
            Thread.sleep(1500);
            var namesBefore = threadNames();
            long[] before = fx(this::threadsAndHeap);
            long open = System.nanoTime();
            fx(() -> { window.navigate(Page.DEALS); return null; });
            awaitLoaded(window);
            fx(() -> { layout(window); return null; });
            double openMs = (System.nanoTime() - open) / 1e6;
            Thread.sleep(500);
            long[] after = fx(this::threadsAndHeap);
            var added = threadNames();
            added.removeAll(namesBefore);
            System.out.println("DEALS_PERF newThreads=" + added);
            int rows = fx(() -> window.dealsView().listView().getItems().size());
            long renderStart = System.nanoTime();
            fx(() -> {
                for (int i = 0; i < 20; i++) {
                    window.dealsView().searchField().setText(i % 2 == 0 ? "a" : "");
                }
                return null;
            });
            double filterMs = (System.nanoTime() - renderStart) / 1e6 / 20;
            System.out.printf(java.util.Locale.ROOT,
                    "DEALS_PERF feedBytes=%d prices=%d giveaways=%d parseMs=%.2f openToRowsMs=%.0f filterMs=%.2f rows=%d%n",
                    bytes.length, parsed.prices().size(), parsed.giveaways().size(), parseMs, openMs, filterMs, rows);
            System.out.printf(java.util.Locale.ROOT,
                    "DEALS_PERF threadsBefore=%d threadsAfter=%d dealsThreads=%d heapBeforeMiB=%.1f heapAfterMiB=%.1f%n",
                    before[0], after[0], Thread.getAllStackTraces().keySet().stream().filter(t -> t.getName().equals("gameorbit-deals")).count(),
                    before[1] / 1048576.0, after[1] / 1048576.0);
            assertTrue(added.contains("gameorbit-deals"), added.toString());
        } finally {
            fx(() -> { window.stop(); window.stage.hide(); NetworkPolicy.offline(false); return null; });
        }
    }

    private static java.util.Set<String> threadNames() {
        var s = new java.util.TreeSet<String>();
        for (Thread t : Thread.getAllStackTraces().keySet()) s.add(t.getName());
        return s;
    }

    private long[] threadsAndHeap() {
        System.gc();
        Runtime r = Runtime.getRuntime();
        return new long[]{Thread.activeCount() == 0 ? 0 : Thread.getAllStackTraces().size(), r.totalMemory() - r.freeMemory()};
    }

    private static boolean waitForThreadExit()throws InterruptedException {
        for (int i = 0; i < 200 && dealsThreadExists(); i++) Thread.sleep(25);
        return !dealsThreadExists();
    }

    private static List<String> labels(MainWindow w) {
        return w.root.lookupAll(".label").stream().filter(Node::isVisible)
                .filter(n -> n instanceof Label).map(n -> ((Label) n).getText()).filter(Objects::nonNull).toList();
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
