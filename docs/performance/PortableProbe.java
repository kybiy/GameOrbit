package br.com.gameshelf;

import java.awt.image.BufferedImage;
import java.io.PrintWriter;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.FutureTask;
import javax.imageio.ImageIO;
import javafx.application.Platform;
import javafx.application.Preloader;
import javafx.stage.Stage;

/** Benchmark-only JavaFX preloader, compiled into the temporary copy of the portable image. */
public final class PortableProbe extends Preloader {
    private static final Path OUT = Path.of(System.getenv("GAMEORBIT_PROBE"));

    public static final class Seed {
        public static void main(String[] args) throws Exception { seed(); }
    }

    private static void seed() throws Exception {
        Path data = Files.createDirectories(OUT.resolve("profile/GameOrbit"));
        Library library = new Library(data.resolve("library.properties"));
        Path cover = data.resolve("cover.png");
        BufferedImage image = new BufferedImage(600, 900, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 900; y++)
            for (int x = 0; x < 600; x++) image.setRGB(x, y, 0x342160 + x * 256 + y);
        ImageIO.write(image, "png", cover.toFile());
        for (int i = 0; i < 200; i++) {
            Path folder = data.resolve("game-" + i);
            String id = "bench:" + i;
            String exe = i == 0 ? OUT.resolve("FixtureGame.exe").toString() : folder.resolve("game.exe").toString();
            library.add(new Game(id, "Game %03d".formatted(i), i % 2 == 0 ? "Steam" : "Epic Games",
                    folder.toString(), exe, "", true, "", 0, false));
            if (i < 195) library.settingValue("cover." + id, cover.toString());
        }
        library.settingValue("offline", "true");
        library.settingValue("scanOnStart", "false");
        library.settingValue("update.auto", "false");
        library.save();
    }

    @Override public void start(Stage stage) {}

    @Override public void handleStateChangeNotification(StateChangeNotification event) {
        if (event.getType() != StateChangeNotification.Type.BEFORE_START) return;
        GameShelfApp app = (GameShelfApp) event.getApplication();
        Thread.ofPlatform().daemon().name("portable-probe").start(() -> {
            try {
                run(app);
            } catch (Exception e) {
                try (var log = new PrintWriter(OUT.resolve("failure.txt").toFile())) { e.printStackTrace(log); }
                catch (Exception ignored) {}
            } finally {
                Platform.exit();
            }
        });
    }

    private static <T> T fx(java.util.concurrent.Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        Platform.runLater(task);
        return task.get();
    }

    private static void run(GameShelfApp app) throws Exception {
        var field = GameShelfApp.class.getDeclaredField("window");
        field.setAccessible(true);
        MainWindow ready;
        do {
            Thread.sleep(50);
            ready = fx(() -> (MainWindow) field.get(app));
        } while (ready == null || !fx(ready.stage::isShowing));
        final MainWindow window = ready;
        var runtime = ManagementFactory.getRuntimeMXBean();
        var gc = ManagementFactory.getGarbageCollectorMXBeans();
        var heap = ManagementFactory.getMemoryMXBean();
        var threads = ManagementFactory.getThreadMXBean();
        var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        long reveal = runtime.getUptime();
        Files.writeString(OUT.resolve("reveal-ms.txt"), Long.toString(reveal));
        String phase = "";
        long action = 0;
        Process fixture = null;
        try (var csv = new PrintWriter(OUT.resolve("jvm.csv").toFile())) {
            csv.println("uptimeMs,phase,used,committed,javaThreads,gc,cpuNs,scanMs,playedSeconds,processors");
            while (true) {
                long elapsed = (runtime.getUptime() - reveal) / 1000;
                String next = elapsed < 300 ? "library5" : elapsed < 900 ? "library15"
                        : elapsed < 930 ? "tray" : elapsed < 962 ? "game"
                        : elapsed < 982 ? "navigation" : elapsed < 1002 ? "covers"
                        : elapsed < 1032 ? "diagnostics" : elapsed < 1052 ? "reopen" : "end";
                if (next.equals("end")) break;
                if (!next.equals(phase)) {
                    phase = next;
                    switch (phase) {
                        case "tray" -> fx(() -> { window.stage.hide(); return null; });
                        case "game" -> fixture = new ProcessBuilder(OUT.resolve("FixtureGame.exe").toString(),
                                "-n", "31", "127.0.0.1").redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
                        case "navigation" -> fx(() -> { window.stage.show(); return null; });
                        case "covers" -> fx(() -> { window.actions.fetchMissingCovers(); return null; });
                        case "diagnostics" -> fx(() -> { window.navigate("Diagnóstico"); return null; });
                    }
                }
                if (phase.equals("navigation") || phase.equals("reopen")) {
                    String page = action++ % 2 == 0 ? "Steam" : phase.equals("reopen") ? "Diagnóstico" : "Epic Games";
                    fx(() -> { window.navigate(page); return null; });
                }
                var usage = heap.getHeapMemoryUsage();
                long count = gc.stream().mapToLong(b -> b.getCollectionCount()).sum();
                csv.printf(Locale.ROOT, "%d,%s,%d,%d,%d,%d,%d,%.4f,%d,%d%n", runtime.getUptime(), phase,
                        usage.getUsed(), usage.getCommitted(), threads.getThreadCount(), count, os.getProcessCpuTime(),
                        window.tracker.meanScanMillis(), window.library.get("bench:0").seconds(), os.getAvailableProcessors());
                csv.flush();
                Thread.sleep(2000);
            }
        } finally {
            if (fixture != null && fixture.isAlive()) fixture.destroy();
        }
    }
}
