package br.com.gameorbit;

import br.com.gameorbit.service.i18n.LanguagePreference;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.*;
import javafx.stage.Stage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Walks every page of the real main window in both languages, switching the language at runtime from
 * different pages, and fails on any text, prompt, tooltip, combo item, menu item or accessible text that
 * belongs only to the other language's bundle (text left behind by a language switch, or never
 * translated). Game titles and brand names are the same in both bundles and are never flagged.
 */
@EnabledIfSystemProperty(named = "gameorbit.uiTest", matches = "true")
final class LocalizationAuditTest {
    @TempDir Path dir;

    @BeforeAll
    static void initFx() {
        FxToolkit.start();
    }

    private static <T> T fx(Callable<T> job) throws Exception {
        FutureTask<T> task = new FutureTask<>(job);
        Platform.runLater(task);
        return task.get(60, TimeUnit.SECONDS);
    }

    private static Properties bundle(String name) throws Exception {
        Properties p = new Properties();
        try (InputStream in = LocalizationAuditTest.class.getResourceAsStream("/i18n/" + name + ".properties");
             InputStreamReader r = new InputStreamReader(Objects.requireNonNull(in), StandardCharsets.UTF_8)) {
            p.load(r);
        }
        return p;
    }

    /** One message of the other language: how to recognise it in rendered text. */
    record Foreign(String key, String value, Pattern pattern) {}

    private static final Pattern FORMAT = Pattern.compile("%(\\d+\\$)?[-#+ 0,(]*\\d*(\\.\\d+)?[a-zA-Z%]");

    /** Messages of {@code foreign} that differ from {@code own} and are long enough to be recognised. */
    static List<Foreign> foreignMessages(Properties foreign, Properties own) {
        List<Foreign> out = new ArrayList<>();
        for (String key : foreign.stringPropertyNames()) {
            String value = foreign.getProperty(key).strip();
            String mine = own.getProperty(key, "").strip();
            if (value.isEmpty() || value.equalsIgnoreCase(mine)) continue;
            String[] parts = FORMAT.split(value, -1);
            StringBuilder regex = new StringBuilder();
            int letters = 0;
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) regex.append(".*?");
                regex.append(Pattern.quote(parts[i]));
                letters += parts[i].replaceAll("[^\\p{L}]", "").length();
            }
            boolean formatted = parts.length > 1;
            if (letters < (formatted ? 6 : 3)) continue; // "%s %s", "OK": not recognisable
            // Short plain words must match a whole text; longer ones may be part of a text.
            String whole = "^" + regex + "$";
            out.add(new Foreign(key, value, Pattern.compile(letters >= 12 || formatted ? regex.toString() : whole)));
        }
        return out;
    }

    /** Every user-visible string under {@code node}: texts, prompts, tooltips, items and accessible texts. */
    static void texts(Node node, List<String> out) {
        if (node == null || !node.isVisible()) return;
        if (node instanceof Labeled l) add(out, l.getText());
        if (node instanceof TextInputControl t) {
            add(out, t.getPromptText());
            if (!t.isEditable()) add(out, t.getText());
        }
        if (node instanceof Control c) {
            if (c.getTooltip() != null) add(out, c.getTooltip().getText());
            if (c.getContextMenu() != null) menu(c.getContextMenu().getItems(), out);
        }
        Object installed = node.getProperties().get("javafx.scene.control.Tooltip");
        if (installed instanceof Tooltip t) add(out, t.getText());
        if (node instanceof ComboBox<?> cb) for (Object o : cb.getItems()) add(out, cb.getConverter() != null ? cb.getConverter().toString(cast(o)) : String.valueOf(o));
        if (node instanceof ChoiceBox<?> cb) for (Object o : cb.getItems()) add(out, String.valueOf(o));
        if (node instanceof MenuButton mb) menu(mb.getItems(), out);
        if (node instanceof TabPane tp) for (Tab t : tp.getTabs()) add(out, t.getText());
        add(out, node.getAccessibleText());
        if (node instanceof ScrollPane sp) texts(sp.getContent(), out);
        if (node instanceof Parent p) for (Node child : p.getChildrenUnmodifiable()) texts(child, out);
    }

    @SuppressWarnings("unchecked")
    private static <T> T cast(Object o) {
        return (T) o;
    }

    private static void menu(List<MenuItem> items, List<String> out) {
        for (MenuItem i : items) {
            add(out, i.getText());
            if (i instanceof Menu m) menu(m.getItems(), out);
        }
    }

    private static void add(List<String> out, String s) {
        if (s != null && !s.isBlank()) out.add(s.strip());
    }

    /** "page: text  <- key" for every foreign message found on screen. */
    static List<String> findForeign(String where, List<String> shown, List<Foreign> foreign) {
        List<String> problems = new ArrayList<>();
        for (String text : new LinkedHashSet<>(shown)) {
            for (Foreign f : foreign) {
                Matcher m = f.pattern().matcher(text);
                if (m.find()) {
                    problems.add(where + ": \"" + text + "\"  <- " + f.key());
                    break;
                }
            }
        }
        return problems;
    }

    private Library fixture(Path data) throws Exception {
        Library lib = new Library(data.resolve("library.properties"));
        lib.settingValue("language", LanguagePreference.PT_BR.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("animations", "false");
        lib.settingValue("scanOnStart", "false");
        long day = 86_400;
        long now = System.currentTimeMillis() / 1000;
        Game a = new Game("local:aurora", "Aurora Quest", "Local", "", "", "", true, "", 0, true);
        Game b = new Game("steam:9100", "Borealis Run", "Steam", "", "", "steam://rungameid/9100", true, "", 0, false);
        Game c = new Game("steam:9200", "Cinder Vale", "Steam", "", "", "steam://rungameid/9200", false, "", 0, false);
        for (Game g : List.of(a, b, c)) lib.add(g);
        // Synthetic Deals fixture (never real provider data), with offers moved into the far future.
        String feed;
        try (InputStream in = getClass().getResourceAsStream("/deals/feed-valid.json")) {
            feed = new String(Objects.requireNonNull(in).readAllBytes(), StandardCharsets.UTF_8)
                    .replace("2026-12-07T13:00:00Z", "2099-01-01T00:00:00Z")
                    .replace("2026-12-10T23:59:00", "2099-12-10T23:59:00")
                    .replace("2026-12-09T18:00:00", "2099-12-09T18:00:00");
        }
        Path feedFile = data.resolve("feed-v1.json");
        Files.writeString(feedFile, feed, StandardCharsets.UTF_8);
        lib.settingValue(MainWindow.DEALS_FEED, feedFile.toString());
        lib.checkpoint(new Session("s1", a.id(), now - 2 * day, now - 2 * day + 5_400, 5_400), 5_400);
        lib.checkpoint(new Session("s2", b.id(), now - 40 * day, now - 40 * day + 1_800, 1_800), 1_800);
        lib.checkpoint(new Session("s3", c.id(), now - 70 * day, now - 70 * day + 600, 600), 600);
        return lib;
    }

    private static final List<Page> PAGES = List.of(Page.ALL_GAMES, Page.FAVORITES, Page.RECENT, Page.STATS, Page.STORAGE,
            Page.DEALS, Page.DIAGNOSTICS, Page.SETTINGS, Page.ABOUT, Page.platform("Steam"));

    /** Visits every page (and a game's details) and collects foreign texts. */
    private static List<String> audit(MainWindow w, Library lib, List<Foreign> foreign, String label) throws Exception {
        List<String> problems = new ArrayList<>();
        for (Page p : PAGES) {
            fx(() -> {
                w.navigate(p);
                return null;
            });
            if (p.kind() == Page.Kind.DEALS) awaitDeals(w);
            problems.addAll(fx(() -> {
                w.root.applyCss();
                w.root.layout();
                List<String> shown = new ArrayList<>();
                texts(w.root, shown);
                return findForeign(label + " " + p.kind() + (p.platform() == null ? "" : "/" + p.platform()), shown, foreign);
            }));
        }
        problems.addAll(fx(() -> {
            w.navigate(Page.ALL_GAMES);
            w.details(lib.get("local:aurora"));
            w.root.applyCss();
            w.root.layout();
            List<String> shown = new ArrayList<>();
            texts(w.root, shown);
            ContextMenu menu = w.actions.menu(lib.get("local:aurora"));
            menu(menu.getItems(), shown);
            // The tray menu follows the language too.
            var tray = new br.com.gameorbit.ui.TrayPopupMenu(w.i18n, () -> {}, () -> {});
            tray.updateTexts(w.i18n);
            add(shown, tray.openButton().getText());
            add(shown, tray.exitButton().getText());
            tray.dispose();
            return findForeign(label + " DETAILS+MENU+TRAY", shown, foreign);
        }));
        return problems;
    }

    private static void awaitDeals(MainWindow w) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < end) {
            var s = fx(() -> w.deals().state());
            if (!s.loading() && s.status() != br.com.gameorbit.deals.DealsService.Status.LOADING) {
                fx(() -> {
                    w.dealsView().render();
                    return null;
                });
                return;
            }
            Thread.sleep(25);
        }
        fail("feed did not load in time");
    }

    /** Every price on the Deals page is Brazilian currency ("R$ 1.299,90") in both languages. */
    private static void assertBrazilianPrices(MainWindow w, String label) throws Exception {
        fx(() -> {
            w.navigate(Page.DEALS);
            return null;
        });
        awaitDeals(w);
        List<String> prices = fx(() -> {
            w.root.applyCss();
            w.root.layout();
            List<String> shown = new ArrayList<>();
            texts(w.root, shown);
            return shown.stream().filter(s -> s.contains("R$")).toList();
        });
        assertFalse(prices.isEmpty(), label + ": the fixture shows prices");
        Pattern brl = Pattern.compile("R\\$\\u00a0\\d{1,3}(\\.\\d{3})*,\\d{2}");
        Pattern anyAmount = Pattern.compile("R\\$\\s?[\\d.,]+");
        for (String text : prices) {
            Matcher m = anyAmount.matcher(text);
            while (m.find()) assertTrue(brl.matcher(m.group()).matches(), label + ": not Brazilian currency: \"" + m.group() + "\" in \"" + text + "\"");
        }
    }

    /** Buttons, combo boxes and menu buttons whose own text is cut off with an ellipsis. */
    static List<String> truncatedControls(Node node) {
        List<String> out = new ArrayList<>();
        for (Node n : node.lookupAll(".button, .combo-box-base, .menu-button, .toggle-button, .page-title")) {
            if (!n.isVisible() || n.getScene() == null) continue;
            for (Node t : n.lookupAll(".text")) {
                if (t instanceof javafx.scene.text.Text text && text.getText() != null
                        && (text.getText().endsWith("…") || text.getText().endsWith("..."))) {
                    String full = n instanceof Labeled l ? l.getText() : n instanceof ComboBoxBase<?> c ? String.valueOf(c.getValue()) : "";
                    if (full != null && !full.endsWith("…")) out.add(full + " -> " + text.getText());
                }
            }
        }
        return out;
    }

    private static void snapshot(javafx.scene.Scene scene, String name) throws Exception {
        scene.getRoot().applyCss();
        scene.getRoot().layout();
        var image = scene.getRoot().snapshot(null, null);
        int width = (int) image.getWidth(), height = (int) image.getHeight();
        var png = new java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        int[] pixels = new int[width * height];
        image.getPixelReader().getPixels(0, 0, width, height, javafx.scene.image.PixelFormat.getIntArgbInstance(), pixels, 0, width);
        png.setRGB(0, 0, width, height, pixels, 0, width);
        Path path = Path.of("target", "ui-test", "l10n", name + ".png");
        Files.createDirectories(path.getParent());
        javax.imageio.ImageIO.write(png, "png", path.toFile());
    }

    /**
     * Both languages, both themes, normal and minimum window size: no control text is cut off.
     * Screenshots go to target/ui-test/l10n (never committed).
     */
    @Test
    void bothLanguagesAndThemesFitTheMinimumWindowWithoutCutControls() throws Exception {
        Path data = Files.createDirectories(dir.resolve("shots"));
        Library lib = fixture(data);
        MainWindow w = fx(() -> new MainWindow(new Stage(), lib, data));
        List<String> problems = new ArrayList<>();
        List<Page> pages = List.of(Page.ALL_GAMES, Page.STATS, Page.STORAGE, Page.DEALS, Page.SETTINGS, Page.DIAGNOSTICS);
        try {
            fx(() -> {
                w.stage.show();
                return null;
            });
            for (LanguagePreference lang : List.of(LanguagePreference.PT_BR, LanguagePreference.EN_US)) {
                for (boolean light : List.of(false, true)) {
                    for (double[] size : List.of(new double[]{1280, 800}, new double[]{720, 510})) {
                        fx(() -> {
                            lib.settingValue("light", Boolean.toString(light));
                            w.applyTheme();
                            w.applyLanguage(lang);
                            w.stage.setWidth(size[0]);
                            w.stage.setHeight(size[1]);
                            return null;
                        });
                        for (Page p : pages) {
                            fx(() -> {
                                w.navigate(p);
                                return null;
                            });
                            if (p.kind() == Page.Kind.DEALS) awaitDeals(w);
                            String name = (lang == LanguagePreference.PT_BR ? "pt" : "en") + "-" + (light ? "light" : "dark")
                                    + "-" + (int) size[0] + "x" + (int) size[1] + "-" + p.kind().name().toLowerCase(Locale.ROOT);
                            problems.addAll(fx(() -> {
                                w.root.applyCss();
                                w.root.layout();
                                snapshot(w.stage.getScene(), name);
                                return truncatedControls(w.root).stream().map(s -> name + ": " + s).toList();
                            }));
                        }
                    }
                }
            }
        } finally {
            fx(() -> {
                lib.settingValue("light", "false");
                w.stop();
                w.stage.close();
                return null;
            });
        }
        assertTrue(problems.isEmpty(), "Controls cut off:\n" + String.join("\n", problems));
    }

    @Test
    void theSplashSloganComesFromTheLanguageBundle() throws Exception {
        Properties pt = bundle("messages_pt_BR");
        String slogan = fx(() -> {
            var splash = new br.com.gameorbit.ui.SplashScreen(null, pt.getProperty("app.slogan"));
            String text = splash.sloganLabel().getText();
            splash.closeImmediately();
            return text;
        });
        assertEquals("Todo o seu universo de jogos.", slogan);
    }

    @Test
    void everyPageShowsOnlyTheSelectedLanguageInBothSwitchDirections() throws Exception {
        Properties pt = bundle("messages_pt_BR"), en = bundle("messages_en_US");
        List<Foreign> englishOnly = foreignMessages(en, pt), portugueseOnly = foreignMessages(pt, en);
        Path data = Files.createDirectories(dir.resolve("audit"));
        Library lib = fixture(data);
        MainWindow w = fx(() -> new MainWindow(new Stage(), lib, data));
        List<String> problems = new ArrayList<>();
        try {
            fx(() -> {
                w.stage.setWidth(1280);
                w.stage.setHeight(800);
                w.stage.show();
                return null;
            });
            problems.addAll(audit(w, lib, englishOnly, "PT"));
            assertBrazilianPrices(w, "PT");

            // Switch to English from Settings (the Library page is not on screen at that moment).
            fx(() -> {
                w.navigate(Page.SETTINGS);
                w.applyLanguage(LanguagePreference.EN_US);
                return null;
            });
            problems.addAll(audit(w, lib, portugueseOnly, "PT->EN"));
            assertBrazilianPrices(w, "EN");

            // And back to Portuguese from Statistics.
            fx(() -> {
                w.navigate(Page.STATS);
                w.applyLanguage(LanguagePreference.PT_BR);
                return null;
            });
            problems.addAll(audit(w, lib, englishOnly, "EN->PT"));

            // Switching while the Library itself is on screen.
            fx(() -> {
                w.navigate(Page.ALL_GAMES);
                w.applyLanguage(LanguagePreference.EN_US);
                return null;
            });
            problems.addAll(audit(w, lib, portugueseOnly, "PT->EN(library)"));
        } finally {
            fx(() -> {
                w.stop();
                w.stage.close();
                return null;
            });
        }
        assertTrue(problems.isEmpty(), "Texts in the wrong language:\n" + String.join("\n", problems));
    }
}
