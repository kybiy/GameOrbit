package br.com.gameshelf;

import br.com.gameshelf.service.i18n.LanguagePreference;
import br.com.gameshelf.service.i18n.LocalizationService;
import br.com.gameshelf.ui.GameOrbitDialog;
import br.com.gameshelf.ui.SplashScreen;
import javafx.animation.PauseTransition;
import javafx.application.*;
import javafx.scene.image.WritableImage;
import javafx.stage.Stage;
import javafx.util.Duration;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.List;
import java.util.Objects;

public final class GameShelfApp extends Application {
    private FileChannel channel;
    private FileLock lock;
    private Thread saveHook;
    private Library library;
    private MainWindow window;
    private Path directory;
    private String startupError;
    private boolean notified;
    private boolean animationDone;
    private boolean ioDone;
    private boolean startupFinished;
    private LocalizationService startupI18n;

    @Override
    public void init() {
        startupI18n = new LocalizationService(LanguagePreference.SYSTEM);
    }

    @Override
    public void start(Stage stage) {
        Platform.setImplicitExit(false);
        WritableImage fxIcon = toFxIcon(DesktopTray.logo());
        SplashScreen splash = new SplashScreen(fxIcon);

        splash.showAndPlay(() -> {
            animationDone = true;
            tryFinishStartup(stage, splash);
        });

        Thread.ofPlatform().daemon().name("gameorbit-startup").start(() -> {
            try {
                splash.setProgress(0.15);
                String base = System.getenv("LOCALAPPDATA");
                Path legacyDir = base == null
                        ? Path.of(System.getProperty("user.home"), ".gameshelf")
                        : Path.of(base, "GameShelf");
                directory = base == null
                        ? Path.of(System.getProperty("user.home"), ".gameorbit")
                        : Path.of(base, "GameOrbit");

                splash.setProgress(0.35);
                DataMigration.migrateIfNeeded(legacyDir, directory);
                Files.createDirectories(directory);

                splash.setProgress(0.55);
                channel = FileChannel.open(
                        directory.resolve("instance.lock"),
                        StandardOpenOption.CREATE,
                        StandardOpenOption.WRITE);
                lock = channel.tryLock();
                if (lock == null) {
                    try {
                        Files.createFile(directory.resolve("show-window.request"));
                    } catch (FileAlreadyExistsException pending) {
                    }
                    Platform.runLater(() -> {
                        notified = true;
                        splash.closeImmediately();
                        Platform.exit();
                    });
                    return;
                }

                library = new Library(directory.resolve("library.properties"));
                saveHook = new Thread(() -> {
                    try {
                        library.save();
                    } catch (java.io.IOException ignored) {
                        /* periodic checkpoints remain available */
                    }
                }, "gameorbit-final-checkpoint");
                Runtime.getRuntime().addShutdownHook(saveHook);
                LanguagePreference pref = LanguagePreference.fromCode(library.setting("language", "system"));
                startupI18n.setPreference(pref);

                splash.setProgress(0.80);
                Platform.runLater(() -> {
                    ioDone = true;
                    tryFinishStartup(stage, splash);
                });
            } catch (Exception e) {
                String error = startupI18n.t("startup.openError", e.getMessage());
                Platform.runLater(() -> {
                    startupError = error;
                    ioDone = true;
                    tryFinishStartup(stage, splash);
                });
            }
        });
    }

    private void tryFinishStartup(Stage stage, SplashScreen splash) {
        if (startupFinished || notified || !animationDone || !ioDone) {
            return;
        }
        startupFinished = true;
        if (startupError != null) {
            splash.closeImmediately();
            showStartupErrorDialog(startupError);
            Platform.exit();
            return;
        }

        try {
            splash.setProgress(0.92);
            window = new MainWindow(stage, library, directory);
            splash.setProgress(1.0);

            PauseTransition hold = new PauseTransition(Duration.millis(140));
            hold.setOnFinished(e -> {
                window.show();
                window.onInitialReveal();
                splash.fadeOutAndClose(() -> {
                    stage.toFront();
                    stage.requestFocus();
                    window.refreshWindowChrome();
                });
            });
            hold.play();
        } catch (Exception e) {
            splash.closeImmediately();
            showStartupErrorDialog(startupI18n.t("startup.openError", e.getMessage()));
            Platform.exit();
        }
    }

    private void showStartupErrorDialog(String message) {
        List<String> css = List.of(Objects.requireNonNull(getClass().getResource("/css/gameshelf.css")).toExternalForm());
        GameOrbitDialog.message(
                null, css, false, "", true,
                GameOrbitDialog.Kind.WARNING,
                startupI18n.t("app.name"),
                message,
                startupI18n.t("common.ok")
        );
    }

    private static WritableImage toFxIcon(java.awt.image.BufferedImage icon) {
        var fxIcon = new WritableImage(icon.getWidth(), icon.getHeight());
        for (int y = 0; y < icon.getHeight(); y++) {
            for (int x = 0; x < icon.getWidth(); x++) {
                fxIcon.getPixelWriter().setArgb(x, y, icon.getRGB(x, y));
            }
        }
        return fxIcon;
    }

    @Override
    public void stop() throws Exception {
        try {
            if (window != null) window.stop();
        } finally {
            if(saveHook!=null)try{Runtime.getRuntime().removeShutdownHook(saveHook);}catch(IllegalStateException shuttingDown){}
            if (lock != null) lock.release();
            if (channel != null) channel.close();
        }
    }
}
