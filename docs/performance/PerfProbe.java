package br.com.gameorbit;

import javafx.animation.AnimationTimer;
import javafx.application.Platform;
import javafx.application.Preloader;
import javafx.scene.Node;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.skin.VirtualFlow;
import javafx.stage.Stage;

import javax.imageio.*;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.PrintWriter;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/**
 * Benchmark-only JavaFX preloader for Beta 5 and Beta 6 (docs/performance/beta6-measure.ps1). Compiled against the
 * copy of the app-image being measured and added to that copy only; never part of a build. Beta 6 features are
 * reached by reflection so the same file compiles against Beta 5.
 *
 * <p>Environment: GAMEORBIT_PROBE (results folder), GAMEORBIT_PROBE_SCENARIO, GAMEORBIT_PROBE_FIXTURES (images),
 * GAMEORBIT_DATA_DIR (isolated data folder; the app refuses to start on a bad value instead of using real data).
 */
public final class PerfProbe extends Preloader {
    static final int IDLE_SECONDS = Integer.getInteger("probe.idle", 45);

    // ---- fixtures (generated once, shared by every run) -------------------------------------------------

    public static final class Fixtures {
        public static void main(String[] args) throws Exception {
            Path dir = Files.createDirectories(Path.of(args[0]));
            writeJpeg(scene(1920, 1080, 0), dir.resolve("static-1080p.jpg"));
            writeJpeg(scene(1920, 1080, 17), dir.resolve("static-1080p-b.jpg"));
            writeJpeg(scene(3840, 2160, 0), dir.resolve("static-4k.jpg"));
            writeGif(dir.resolve("animated-1080p.gif"), 1920, 1080, 48, 2); // 48 frames at 20 ms (50 fps source)
            writeGif(dir.resolve("animated-1080p-b.gif"), 1920, 1080, 24, 4);
            BufferedImage cover = new BufferedImage(600, 900, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < 900; y++) for (int x = 0; x < 600; x++) cover.setRGB(x, y, 0x342160 + x * 256 + y);
            ImageIO.write(cover, "png", dir.resolve("cover.png").toFile());
        }

        static BufferedImage scene(int w, int h, int shift) {
            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setPaint(new GradientPaint(0, 0, new Color(20 + shift, 30, 80), w, h, new Color(200, 90 + shift, 60)));
            g.fillRect(0, 0, w, h);
            Random r = new Random(42 + shift);
            for (int i = 0; i < 160; i++) {
                g.setColor(new Color(r.nextInt(256), r.nextInt(256), r.nextInt(256), 90));
                int s = (w / 40) + r.nextInt(w / 8);
                g.fillOval(r.nextInt(w), r.nextInt(h), s, s);
            }
            g.dispose();
            return img;
        }

        static void writeJpeg(BufferedImage img, Path file) throws Exception {
            ImageWriter wr = ImageIO.getImageWritersByFormatName("jpeg").next();
            ImageWriteParam p = wr.getDefaultWriteParam();
            p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            p.setCompressionQuality(0.9f);
            try (ImageOutputStream out = ImageIO.createImageOutputStream(file.toFile())) {
                wr.setOutput(out);
                wr.write(null, new IIOImage(img, null, null), p);
            }
            wr.dispose();
        }

        /** Full-frame animated GIF with a fixed 6x6x6 palette (no quantization pass), looping forever. */
        static void writeGif(Path file, int w, int h, int frames, int delayCs) throws Exception {
            byte[] rr = new byte[256], gg = new byte[256], bb = new byte[256];
            for (int i = 0; i < 216; i++) { rr[i] = (byte) (i / 36 * 51); gg[i] = (byte) (i / 6 % 6 * 51); bb[i] = (byte) (i % 6 * 51); }
            IndexColorModel cm = new IndexColorModel(8, 256, rr, gg, bb);
            ImageWriter wr = ImageIO.getImageWritersByFormatName("gif").next();
            try (ImageOutputStream out = ImageIO.createImageOutputStream(file.toFile())) {
                wr.setOutput(out);
                wr.prepareWriteSequence(null);
                for (int f = 0; f < frames; f++) {
                    BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_INDEXED, cm);
                    Graphics2D g = img.createGraphics();
                    double t = f / (double) frames;
                    g.setPaint(new GradientPaint(0, 0, new Color(0, 51, 102), w, h, new Color(153, 51, 102)));
                    g.fillRect(0, 0, w, h);
                    g.setColor(new Color(255, 204, 51));
                    int cx = (int) (w * (0.1 + 0.8 * t)), cy = (int) (h * (0.5 + 0.3 * Math.sin(t * 2 * Math.PI)));
                    g.fillOval(cx - h / 8, cy - h / 8, h / 4, h / 4);
                    g.setColor(new Color(102, 204, 255));
                    g.fillRect((int) (w * (1 - t)) - 80, h / 6, 160, 160);
                    g.dispose();
                    ImageWriteParam p = wr.getDefaultWriteParam();
                    IIOMetadata meta = wr.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(img), p);
                    String fmt = meta.getNativeMetadataFormatName();
                    IIOMetadataNode root = (IIOMetadataNode) meta.getAsTree(fmt);
                    IIOMetadataNode gce = child(root, "GraphicControlExtension");
                    gce.setAttribute("disposalMethod", "none");
                    gce.setAttribute("userInputFlag", "FALSE");
                    gce.setAttribute("transparentColorFlag", "FALSE");
                    gce.setAttribute("delayTime", Integer.toString(delayCs));
                    gce.setAttribute("transparentColorIndex", "0");
                    if (f == 0) {
                        IIOMetadataNode apps = child(root, "ApplicationExtensions");
                        IIOMetadataNode app = new IIOMetadataNode("ApplicationExtension");
                        app.setAttribute("applicationID", "NETSCAPE");
                        app.setAttribute("authenticationCode", "2.0");
                        app.setUserObject(new byte[] {1, 0, 0});
                        apps.appendChild(app);
                    }
                    meta.setFromTree(fmt, root);
                    wr.writeToSequence(new IIOImage(img, null, meta), p);
                }
                wr.endWriteSequence();
            }
            wr.dispose();
        }

        private static IIOMetadataNode child(IIOMetadataNode root, String name) {
            for (int i = 0; i < root.getLength(); i++) if (root.item(i).getNodeName().equalsIgnoreCase(name)) return (IIOMetadataNode) root.item(i);
            IIOMetadataNode n = new IIOMetadataNode(name);
            root.appendChild(n);
            return n;
        }
    }

    // ---- seeding (before each run, in its own JVM) -------------------------------------------------------

    public static final class Seed {
        public static void main(String[] args) throws Exception {
            String scenario = args[0];
            Path fixtures = Path.of(args[1]);
            Path fixtureGame = Path.of(args[2]);
            Path data = Files.createDirectories(Path.of(System.getenv("GAMEORBIT_DATA_DIR")));
            boolean large = scenario.equals("large");
            int count = large ? 2000 : 200;
            Library library = new Library(data.resolve("library.properties"));
            Path cover = Files.copy(fixtures.resolve("cover.png"), data.resolve("cover.png"));
            List<String> ids = new ArrayList<>();
            String[] platforms = {"Steam", "Epic Games", "Xbox", "EA app", "Ubisoft Connect"};
            for (int i = 0; i < count; i++) {
                String id = "bench:" + i;
                ids.add(id);
                Path folder = data.resolve("games").resolve("game-" + i);
                String exe = i == 0 ? fixtureGame.toString() : folder.resolve("game.exe").toString();
                library.add(new Game(id, "Game %04d".formatted(i), platforms[i % platforms.length],
                        folder.toString(), exe, "", true, "", 0, false));
                if (i % 40 != 39) library.settingValue("cover." + id, cover.toString());
            }
            library.settingValue("offline", "true");
            library.settingValue("scanOnStart", "false");
            library.settingValue("update.auto", "false");
            library.settingValue("language", "en-US");
            String wallpaper = switch (scenario) {
                case "static1080" -> "static-1080p.jpg";
                case "static4k" -> "static-4k.jpg";
                case "gifEconomy", "gifBalanced", "gifQuality", "gifMinimized", "gifTray", "gifGame" -> "animated-1080p.gif";
                default -> null;
            };
            if (wallpaper != null) {
                Class<?> store = Class.forName("br.com.gameorbit.appearance.WallpaperStore");
                Object s = store.getConstructor(Path.class).newInstance(data);
                Object stored = store.getMethod("importFile", Path.class).invoke(s, fixtures.resolve(wallpaper));
                String name = (String) stored.getClass().getMethod("name").invoke(stored);
                library.settingValue("appearance.wallpaper", name);
                // What the app suggests for a first wallpaper.
                library.settingValue("appearance.sidebarOpacity", "75");
                library.settingValue("appearance.cardOpacity", "85");
                library.settingValue("appearance.profile", switch (scenario) {
                    case "gifEconomy" -> "ECONOMY";
                    case "gifQuality" -> "QUALITY";
                    default -> "BALANCED";
                });
            }
            if (large && hasCollections()) {
                Class<?> kind = Class.forName("br.com.gameorbit.GameCollection$Kind");
                Object manual = Enum.valueOf(kind.asSubclass(Enum.class), "MANUAL");
                Object smart = Enum.valueOf(kind.asSubclass(Enum.class), "SMART");
                Method create = Library.class.getMethod("createCollection", String.class, kind, String.class, String.class, String.class);
                Method add = Library.class.getMethod("addToCollection", String.class, Collection.class);
                Random r = new Random(7);
                for (int c = 0; c < 40; c++) {
                    Object k = create.invoke(library, "Collection " + c, manual, "folder", "", "");
                    String id = (String) k.getClass().getMethod("id").invoke(k);
                    List<String> members = new ArrayList<>();
                    int size = 50 + r.nextInt(250);
                    for (int i = 0; i < size; i++) members.add(ids.get(r.nextInt(ids.size())));
                    add.invoke(library, id, members);
                }
                Class<?> preset = Class.forName("br.com.gameorbit.SmartRules$Preset");
                for (Object p : preset.getEnumConstants()) {
                    Object rules = preset.getField("rules").get(p);
                    String encoded = (String) rules.getClass().getMethod("encode").invoke(rules);
                    create.invoke(library, "Smart " + ((Enum<?>) p).name(), smart, "chart", "", encoded);
                }
            }
            library.save();
        }
    }

    static boolean hasCollections() {
        try { Class.forName("br.com.gameorbit.GameCollection"); return true; } catch (ClassNotFoundException e) { return false; }
    }

    // ---- the run ----------------------------------------------------------------------------------------

    private static final Path OUT = Path.of(System.getenv("GAMEORBIT_PROBE"));
    private static final String SCENARIO = System.getenv("GAMEORBIT_PROBE_SCENARIO");
    private final Map<String, String> summary = new LinkedHashMap<>();
    private PrintWriter phases;

    @Override public void start(Stage stage) {}

    @Override public void handleStateChangeNotification(StateChangeNotification event) {
        if (event.getType() != StateChangeNotification.Type.BEFORE_START) return;
        Object app = event.getApplication();
        Thread.ofPlatform().daemon().name("perf-probe").start(() -> {
            try {
                run(app);
            } catch (Throwable e) {
                try (var log = new PrintWriter(OUT.resolve("failure.txt").toFile())) { e.printStackTrace(log); }
                catch (Exception ignored) {}
            } finally {
                try { Files.write(OUT.resolve("summary.properties"), summaryLines()); } catch (Exception ignored) {}
                Platform.exit();
                // Platform.exit runs Application.stop (the app saves there); AWT threads (tray icon) can keep the
                // JVM alive afterwards, so the measurement ends the process if it is still running 5 s later.
                try { Thread.sleep(5000); } catch (InterruptedException ignored) {}
                Runtime.getRuntime().halt(0);
            }
        });
    }

    private List<String> summaryLines() {
        List<String> l = new ArrayList<>();
        summary.forEach((k, v) -> l.add(k + "=" + v));
        return l;
    }

    private static <T> T fx(java.util.concurrent.Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        Platform.runLater(task);
        return task.get(60, TimeUnit.SECONDS);
    }

    private static Object field(Object o, String name) throws Exception {
        Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    private static Object call(Object o, String name, Object... args) throws Exception {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass())
            for (Method m : c.getDeclaredMethods())
                if (m.getName().equals(name) && m.getParameterCount() == args.length) {
                    m.setAccessible(true);
                    return m.invoke(o, args);
                }
        throw new NoSuchMethodException(name);
    }

    private void phase(String name, long start, long end) {
        phases.printf(Locale.ROOT, "%s,%d,%d%n", name, start, end);
        phases.flush();
    }

    private void run(Object app) throws Exception {
        Field wf = app.getClass().getDeclaredField("window");
        wf.setAccessible(true);
        MainWindow w;
        long t0 = System.nanoTime();
        do {
            Thread.sleep(10);
            w = fx(() -> (MainWindow) wf.get(app));
        } while ((w == null || !fx(w.stage::isShowing)) && System.nanoTime() - t0 < 120_000_000_000L);
        if (w == null) throw new IllegalStateException("window never shown");
        final MainWindow window = w;
        var runtime = ManagementFactory.getRuntimeMXBean();
        long reveal = runtime.getUptime();
        summary.put("scenario", SCENARIO);
        summary.put("revealMs", Long.toString(reveal));
        summary.put("startEpochMs", Long.toString(runtime.getStartTime()));
        phases = new PrintWriter(OUT.resolve("phases.csv").toFile());
        phases.println("phase,startEpochMs,endEpochMs");
        phase("startup", runtime.getStartTime(), System.currentTimeMillis());

        Object appearance = hasField(window, "appearance") ? field(window, "appearance") : null;
        boolean wallpaper = appearance != null && !SCENARIO.equals("none") && !SCENARIO.equals("large");
        if (wallpaper) {
            long deadline = System.currentTimeMillis() + 60_000;
            while (!(Boolean) fx(() -> call(appearance, "wallpaperShown")) && System.currentTimeMillis() < deadline) Thread.sleep(5);
            summary.put("wallpaperShownMs", Long.toString(runtime.getUptime() - reveal));
            summary.put("wallpaperShown", fx(() -> call(appearance, "wallpaperShown")).toString());
        }

        Sampler sampler = new Sampler(OUT.resolve("jvm.csv"), appearance);
        sampler.start();
        try {
            long settleStart = System.currentTimeMillis();
            Thread.sleep(10_000);
            phase("settle", settleStart, System.currentTimeMillis());

            Process fixture = null;
            switch (SCENARIO) {
                case "gifMinimized", "minimized" -> fx(() -> { window.stage.setIconified(true); return null; });
                case "gifTray", "tray" -> fx(() -> { window.stage.hide(); return null; });
                case "gifGame", "game" -> {
                    Path exe = Path.of(System.getenv("GAMEORBIT_PROBE_GAME"));
                    fixture = new ProcessBuilder(exe.toString(), "-n", String.valueOf(IDLE_SECONDS + 40), "127.0.0.1")
                            .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
                    long deadline = System.currentTimeMillis() + 20_000;
                    while (window.tracker.sessions().isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(100);
                    summary.put("gameTracked", Boolean.toString(!window.tracker.sessions().isEmpty()));
                }
                default -> {}
            }
            // Let the state change settle (pause reasons, tray icon). Away states (minimized, tray, game) wait past
            // the 20 s after which Beta 6 releases paused animation frames, so "idle" is the steady state.
            boolean away = SCENARIO.matches("(?i)(gif)?(minimized|tray|game)");
            Thread.sleep(away ? 25_000 : 3_000);
            long changesBefore = sampler.frameChanges();
            long idleStart = System.currentTimeMillis();
            Thread.sleep(IDLE_SECONDS * 1000L);
            long idleEnd = System.currentTimeMillis();
            phase("idle", idleStart, idleEnd);
            if (appearance != null) {
                summary.put("idleFrameChanges", Long.toString(sampler.frameChanges() - changesBefore));
                summary.put("idleFps", String.format(Locale.ROOT, "%.2f", (sampler.frameChanges() - changesBefore) * 1000.0 / (idleEnd - idleStart)));
                summary.put("pauses", String.valueOf(fx(() -> call(appearance, "effectivePauses"))));
            }
            if (fixture != null) fixture.destroy();
            fx(() -> {
                window.stage.setIconified(false);
                if (!window.stage.isShowing()) call(window, "show");
                return null;
            });
            Thread.sleep(3_000);

            long scrollStart = System.currentTimeMillis();
            scrolling(window);
            phase("scroll", scrollStart, System.currentTimeMillis());

            long switchStart = System.currentTimeMillis();
            switching(window);
            phase("switch", switchStart, System.currentTimeMillis());

            if (wallpaper && (SCENARIO.equals("static1080") || SCENARIO.equals("gifBalanced"))) {
                long wpStart = System.currentTimeMillis();
                wallpaperChanges(window, appearance);
                phase("wallpaperChanges", wpStart, System.currentTimeMillis());
            }
            System.gc();
            Thread.sleep(500);
            var mem = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
            summary.put("heapAfterGcMB", String.format(Locale.ROOT, "%.1f", mem.getUsed() / 1048576.0));
            summary.put("threadsEnd", Integer.toString(ManagementFactory.getThreadMXBean().getThreadCount()));
        } finally {
            sampler.stop();
            phases.close();
        }
    }

    private static boolean hasField(Object o, String name) {
        try { o.getClass().getDeclaredField(name); return true; } catch (NoSuchFieldException e) { return false; }
    }

    /** Frame intervals while the library list scrolls by 30 px every frame, down then up (about 4 s). */
    private void scrolling(MainWindow window) throws Exception {
        fx(() -> { window.navigate(Page.ALL_GAMES); return null; });
        Thread.sleep(1500);
        @SuppressWarnings("unchecked")
        VirtualFlow<ListCell<?>> flow = fx(() -> {
            for (Node n : window.stage.getScene().getRoot().lookupAll(".list-view"))
                if (n instanceof ListView<?> lv && lv.isVisible() && lv.getScene() != null && lv.getItems().size() > 5)
                    for (Node f : lv.lookupAll(".virtual-flow")) if (f instanceof VirtualFlow<?> v) return (VirtualFlow<ListCell<?>>) v;
            return null;
        });
        if (flow == null) { summary.put("scroll", "no list"); return; }
        List<Long> intervals = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch done = new CountDownLatch(1);
        long[] last = {0};
        int[] step = {0};
        AnimationTimer timer = new AnimationTimer() {
            @Override public void handle(long now) {
                if (last[0] != 0) intervals.add(now - last[0]);
                last[0] = now;
                int s = step[0]++;
                if (s >= 240) { stop(); done.countDown(); return; }
                flow.scrollPixels(s < 120 ? 30 : -30);
            }
        };
        fx(() -> { timer.start(); return null; });
        done.await(30, TimeUnit.SECONDS);
        stats("scrollFrame", intervals);
    }

    /** Time from a page change to the end of the next rendered frame. */
    private void switching(MainWindow window) throws Exception {
        List<Page> platforms = List.of(Page.platform("Steam"), Page.platform("Epic Games"), Page.platform("Xbox"), Page.ALL_GAMES);
        List<Long> times = new ArrayList<>();
        for (int i = 0; i < 20; i++) times.add(switchTo(window, platforms.get(i % platforms.size())));
        stats("platformSwitch", times);
        if (!hasCollections()) return;
        List<?> collections = (List<?>) call(window.library, "collections");
        if (collections.isEmpty()) return;
        Method page = Page.class.getMethod("collection", String.class);
        times.clear();
        for (int i = 0; i < 20; i++) {
            Object k = collections.get(i % collections.size());
            String id = (String) k.getClass().getMethod("id").invoke(k);
            times.add(switchTo(window, (Page) page.invoke(null, id)));
        }
        stats("collectionSwitch", times);
        summary.put("collections", Integer.toString(collections.size()));
        fx(() -> { window.navigate(Page.ALL_GAMES); return null; });
    }

    private long switchTo(MainWindow window, Page p) throws Exception {
        CountDownLatch pulse = new CountDownLatch(2);
        long start = System.nanoTime();
        fx(() -> {
            window.navigate(p);
            new AnimationTimer() {
                @Override public void handle(long now) { pulse.countDown(); if (pulse.getCount() == 0) stop(); }
            }.start();
            return null;
        });
        pulse.await(10, TimeUnit.SECONDS);
        long t = System.nanoTime() - start;
        Thread.sleep(150);
        return t;
    }

    /** Alternates between two wallpapers six times (preview, as the settings panel does), then reverts. */
    private void wallpaperChanges(MainWindow window, Object appearance) throws Exception {
        Path fixtures = Path.of(System.getenv("GAMEORBIT_PROBE_FIXTURES"));
        boolean gif = SCENARIO.startsWith("gif");
        Object store = field(appearance, "store");
        String other = (String) call(call(store, "importFile", fixtures.resolve(gif ? "animated-1080p-b.gif" : "static-1080p-b.jpg")), "name");
        Object saved = fx(() -> call(appearance, "saved"));
        String original = (String) call(saved, "wallpaper");
        System.gc();
        Thread.sleep(300);
        long before = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
        List<Long> times = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            Object next = call(saved, "withWallpaper", i % 2 == 0 ? other : original);
            long start = System.nanoTime();
            fx(() -> call(appearance, "preview", next));
            long deadline = System.currentTimeMillis() + 30_000;
            while ((Boolean) fx(() -> call(appearance, "decoding")) && System.currentTimeMillis() < deadline) Thread.sleep(5);
            times.add(System.nanoTime() - start);
        }
        fx(() -> call(appearance, "revert"));
        Thread.sleep(2000);
        System.gc();
        Thread.sleep(300);
        long after = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
        stats("wallpaperChange", times);
        summary.put("wallpaperChangeHeapDeltaMB", String.format(Locale.ROOT, "%.1f", (after - before) / 1048576.0));
    }

    private void stats(String name, List<Long> nanos) {
        if (nanos.isEmpty()) return;
        List<Long> s = new ArrayList<>(nanos);
        Collections.sort(s);
        summary.put(name + "Count", Integer.toString(s.size()));
        summary.put(name + "MedianMs", String.format(Locale.ROOT, "%.2f", s.get(s.size() / 2) / 1e6));
        summary.put(name + "P95Ms", String.format(Locale.ROOT, "%.2f", s.get(Math.min(s.size() - 1, (int) Math.ceil(s.size() * 0.95) - 1)) / 1e6));
        summary.put(name + "MaxMs", String.format(Locale.ROOT, "%.2f", s.getLast() / 1e6));
    }

    /** One JVM sample a second: heap, threads, CPU, GC, and the wallpaper frame counter (Beta 6). */
    private static final class Sampler {
        private final Path file;
        private final Object appearance;
        private volatile boolean stop;
        private volatile long changes;
        private Thread thread;

        Sampler(Path file, Object appearance) { this.file = file; this.appearance = appearance; }

        long frameChanges() {
            try {
                Object layer = field(appearance, "layer");
                Object player = call(layer, "player");
                return player == null ? changes : (long) call(player, "changes");
            } catch (Exception e) {
                return changes;
            }
        }

        void start() {
            thread = Thread.ofPlatform().daemon().name("perf-sampler").start(() -> {
                var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
                var heap = ManagementFactory.getMemoryMXBean();
                var threads = ManagementFactory.getThreadMXBean();
                var gcs = ManagementFactory.getGarbageCollectorMXBeans();
                try (var csv = new PrintWriter(file.toFile())) {
                    csv.println("epochMs,heapUsed,heapCommitted,threads,cpuNs,gcCount,gcMs,frameChanges,processors");
                    while (!stop) {
                        var u = heap.getHeapMemoryUsage();
                        long gcCount = 0, gcMs = 0;
                        for (var gc : gcs) { gcCount += gc.getCollectionCount(); gcMs += gc.getCollectionTime(); }
                        if (appearance != null) changes = frameChanges();
                        csv.printf(Locale.ROOT, "%d,%d,%d,%d,%d,%d,%d,%d,%d%n", System.currentTimeMillis(), u.getUsed(), u.getCommitted(),
                                threads.getThreadCount(), os.getProcessCpuTime(), gcCount, gcMs, changes, os.getAvailableProcessors());
                        csv.flush();
                        Thread.sleep(1000);
                    }
                } catch (Exception ignored) {
                }
            });
        }

        void stop() throws InterruptedException {
            stop = true;
            thread.join(3000);
        }
    }
}
