package br.com.gameorbit;

import br.com.gameorbit.service.i18n.LanguagePreference;
import br.com.gameorbit.service.i18n.LocalizationService;
import br.com.gameorbit.ui.GameOrbitDialog;
import br.com.gameorbit.ui.SplashScreen;
import javafx.animation.PauseTransition;
import javafx.application.*;
import javafx.scene.image.WritableImage;
import javafx.stage.Stage;
import javafx.util.Duration;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.List;
import java.util.Objects;

public final class GameOrbitApp extends Application {
    private InstanceGuard guard;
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
    private StartupRegistration.Launch launch = StartupRegistration.Launch.of(List.of(), false);
    /** True when this process runs with an isolated test data folder ({@link #isolatedDataDirectory}). */
    static volatile boolean isolated;

    @Override
    public void init() {
        startupI18n = new LocalizationService(LanguagePreference.SYSTEM);
    }

    @Override
    public void start(Stage stage) {
        Platform.setImplicitExit(false);
        List<String> args = getParameters().getRaw();
        // Automatic start at Windows sign-in (--startup): no splash, and a second instance stays silent.
        boolean automatic = StartupRegistration.isStartupLaunch(args);
        // System language first; the saved preference replaces the slogan as soon as the library is open.
        SplashScreen splash = automatic ? null : new SplashScreen(toFxIcon(DesktopTray.logo()), startupI18n.t("app.slogan"));
        if (splash != null) {
            splash.showAndPlay(() -> {
                animationDone = true;
                tryFinishStartup(stage, splash);
            });
        } else {
            animationDone = true;
        }

        Thread.ofPlatform().daemon().name("gameorbit-startup").start(() -> {
            try {
                progress(splash, 0.15);
                String base = System.getenv("LOCALAPPDATA");
                Path normal = dataDirectory(base, System.getProperty("user.home"));
                Path test = isolatedDataDirectory(System.getProperty("gameorbit.dataDir"), System.getenv("GAMEORBIT_DATA_DIR"), normal);
                isolated = test != null;
                // An isolated test copy never migrates the GameShelf folder (the path below never exists).
                Path legacyDir = isolated ? test.resolve(".no-legacy-migration")
                        : base == null
                        ? Path.of(System.getProperty("user.home"), ".gameshelf")
                        : Path.of(base, "GameShelf");
                directory = isolated ? test : normal;

                progress(splash, 0.35);
                // Lock first: only the instance that owns the GameOrbit folder may migrate legacy data.
                guard = InstanceGuard.acquireAndMigrate(legacyDir, directory, !automatic);
                progress(splash, 0.55);
                if (guard == null) {
                    Platform.runLater(() -> {
                        notified = true;
                        if (splash != null) splash.closeImmediately();
                        Platform.exit();
                    });
                    return;
                }

                if (base != null && !isolated) {
                    try {
                        InstallerRecovery.finishLeftoverRemoval(Path.of(base),
                                StartupRegistration.packagedExecutable(System.getProperty("jpackage.app-path")).orElse(null));
                    } catch (RuntimeException ignored) {
                        // Best effort: leftover program files are not user data and are retried at the next start.
                    }
                }
                UpdateRestart.register(isolated);
                library = new Library(directory.resolve("library.properties"));
                Path logDir = directory;
                saveHook = new Thread(() -> {
                    // Runs when Windows ends the process (sign-out, shutdown, an installer through Restart Manager).
                    String result;
                    try {
                        library.save();
                        result = "final checkpoint saved";
                    } catch (java.io.IOException | RuntimeException e) {
                        result = "final checkpoint failed: " + e.getClass().getSimpleName(); // periodic checkpoints remain
                    }
                    try {
                        new br.com.gameorbit.service.diagnostics.AppLogger(logDir).info("App", "Shutdown requested by Windows: " + result);
                    } catch (RuntimeException ignored) {
                        // logging must never block the exit
                    }
                }, "gameorbit-final-checkpoint");
                Runtime.getRuntime().addShutdownHook(saveHook);
                LanguagePreference pref = LanguagePreference.fromCode(library.setting("language", "system"));
                startupI18n.setPreference(pref);
                if (splash != null) {
                    String slogan = startupI18n.t("app.slogan");
                    Platform.runLater(() -> splash.sloganLabel().setText(slogan));
                }
                launch = StartupRegistration.Launch.of(args, Boolean.parseBoolean(library.setting("startup.minimized", "false")));

                progress(splash, 0.80);
                Platform.runLater(() -> {
                    ioDone = true;
                    tryFinishStartup(stage, splash);
                });
            } catch (Exception e) {
                String error = e instanceof IsolatedDataException bad
                        ? startupI18n.t("startup.isolatedInvalid", bad.getMessage())
                        : e instanceof GameDatabase.UnsupportedSchemaException future
                        ? startupI18n.t("startup.schemaTooNew", Integer.toString(future.found))
                        : startupI18n.t("startup.openError", startupI18n.describe(e));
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
            failStartup(splash, startupError);
            return;
        }

        try {
            progress(splash, 0.92);
            window = new MainWindow(stage, library, directory);
            if (splash == null) {
                // Automatic start: straight to the tray (start minimized) or to the window, never the splash.
                window.show(!launch.hidden());
                if (!launch.hidden()) window.refreshWindowChrome();
                return;
            }
            progress(splash, 1.0);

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
            failStartup(splash, startupI18n.t("startup.openError", startupI18n.describe(e)));
        }
    }

    /**
     * Shows the startup error and exits. This can be reached from the splash animation's finish
     * handler, where a modal dialog is not allowed (showAndWait throws during animation/layout and
     * the app would stay alive without any window, holding the instance lock), so the dialog is
     * opened on a later turn of the FX event loop.
     */
    private void failStartup(SplashScreen splash, String message) {
        if (splash != null) splash.closeImmediately();
        Platform.runLater(() -> {
            try {
                showStartupErrorDialog(message);
            } finally {
                Platform.exit();
            }
        });
    }

    /**
     * The data folder depends only on the user profile, never on where the program runs from: the
     * installed copy and a portable copy share the same library, sessions and settings.
     */
    static Path dataDirectory(String localAppData, String userHome) {
        return localAppData == null ? Path.of(userHome, ".gameorbit") : Path.of(localAppData, "GameOrbit");
    }

    /** The value of GAMEORBIT_DATA_DIR (or -Dgameorbit.dataDir) cannot be used; startup stops instead of using the real data. */
    static final class IsolatedDataException extends Exception {
        IsolatedDataException(String value) {
            super(value);
        }
    }

    /**
     * Isolated test mode, for manual testing of unreleased builds: {@code -Dgameorbit.dataDir} or the
     * {@code GAMEORBIT_DATA_DIR} environment variable names an absolute folder used instead of the data folder.
     * Such a copy keeps library, sessions, settings, credentials, caches and logs there, never migrates
     * GameShelf data, never removes installer leftovers and never reads or writes the Windows startup entry.
     *
     * @return the isolated folder, or null when neither is set
     * @throws IsolatedDataException when the value is relative, invalid or names the normal data folder
     */
    static Path isolatedDataDirectory(String property, String env, Path normal) throws IsolatedDataException {
        String raw = property != null && !property.isBlank() ? property : env;
        if (raw == null || raw.isBlank()) return null;
        try {
            Path p = Path.of(raw.strip());
            if (!p.isAbsolute()) throw new IsolatedDataException(raw.strip());
            p = p.normalize();
            if (normal != null && p.toString().equalsIgnoreCase(normal.toAbsolutePath().normalize().toString())) {
                throw new IsolatedDataException(raw.strip());
            }
            return p;
        } catch (InvalidPathException e) {
            throw new IsolatedDataException(raw.strip());
        }
    }

    private static void progress(SplashScreen splash, double value) {
        if (splash != null) splash.setProgress(value);
    }

    private void showStartupErrorDialog(String message) {
        List<String> css = List.of(Objects.requireNonNull(getClass().getResource("/css/gameorbit.css")).toExternalForm());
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
            if (guard != null) guard.close();
        }
    }
}
