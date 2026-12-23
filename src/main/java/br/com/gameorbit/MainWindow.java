package br.com.gameorbit;

import br.com.gameorbit.service.diagnostics.AppLogger;
import br.com.gameorbit.service.diagnostics.DiagnosticsService;
import br.com.gameorbit.service.i18n.LanguagePreference;
import br.com.gameorbit.service.i18n.LocalizationService;
import br.com.gameorbit.service.update.AppVersion;
import br.com.gameorbit.service.update.ReleaseInfo;
import br.com.gameorbit.service.update.UpdateChannel;
import br.com.gameorbit.service.update.UpdateService;
import br.com.gameorbit.ui.*;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.*;
import javafx.animation.*;
import javafx.geometry.*;
import javafx.scene.*;
import javafx.scene.control.*;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.*;
import javafx.scene.shape.Circle;
import javafx.stage.*;
import javafx.util.Duration;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import static br.com.gameorbit.ui.Ui.*;

public final class MainWindow {
    static final List<String> PLATFORMS = List.of(
            "Steam", "Epic Games", "Riot Games", "Loading Bay", "Xbox", "GOG",
            "Ubisoft Connect", "EA App", "Battle.net", "Rockstar Games", "Local", "Outros"
    );

    final Stage stage;
    final Library library;
    final Playtime tracker;
    final Artwork art;
    final LocalizationService i18n;
    final AppLogger logger;
    final DiagnosticsService diagnosticsService;
    final UpdateService updateService = new UpdateService();
    final GameActions actions;
    final BorderPane root = new BorderPane();
    final DesktopTray tray = new DesktopTray();
    /** Theme, accent, translucency and wallpaper (Beta 6); its shell is the scene's root, behind {@link #root}. */
    final AppearanceController appearance;
    /** Collections in the sidebar and their actions (Beta 6). */
    final CollectionsUi collections;

    private final ScheduledExecutorService monitor = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("gameorbit-monitor").factory());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("gameorbit-library").factory());

    final StatusMessageManager statusManager;
    private final Label monitorLabel;
    private final LibraryView shelf;
    private final BooleanProperty compactMenu = new SimpleBooleanProperty();
    private final BooleanProperty updateBadgeVisible = new SimpleBooleanProperty(false);
    private final Map<Page, Button> navigation = new HashMap<>();
    private final List<Runnable> i18nUpdaters = new ArrayList<>();

    private ActivityView activity;
    private DiagnosticsView diagnosticsView;
    private StorageView storageView;
    private br.com.gameorbit.storage.StorageService storage;
    private final Path dataDir;
    /** Creates the Storage page's service on first use; replaceable so tests never measure real folders. */
    java.util.function.Function<Path, br.com.gameorbit.storage.StorageService> storageFactory =
            br.com.gameorbit.storage.StorageService::systemWithCaches;
    private DealsView dealsView;
    /** Local game detection used by Settings and the review dialog; replaceable so tests never scan the real computer. */
    java.util.function.Supplier<br.com.gameorbit.localgames.LocalGameService> localGamesFactory;

    br.com.gameorbit.localgames.LocalGameService localGames() {
        if (localGamesFactory != null) return localGamesFactory.get();
        return new br.com.gameorbit.localgames.LocalGameService(library, new br.com.gameorbit.localgames.WindowsLocalGameSources(customSearchDirs()),
                new br.com.gameorbit.localgames.WindowsMetadataReader());
    }
    private br.com.gameorbit.deals.DealsService deals;
    private DealImages dealImages;
    /** Setting with the Deals feed location (local file or https URL); empty = not configured. */
    static final String DEALS_FEED = "deals.feed";
    private Page page = Page.ALL_GAMES;
    private String gameId;
    private volatile Set<String> playing = Set.of(); // written by the monitor thread, read for the storage pause
    private volatile boolean visualsVisible;
    private volatile boolean monitorOk = true;
    private volatile boolean scanning;
    private boolean closing, checkingUpdates;
    /** Drive and launcher-folder changes that start a reconciliation (replaced in tests). */
    InstallWatch installWatch = InstallWatch.system();
    private String scanStatus;
    private int lastDetectedCount = -1;
    private List<String> lastScanWarnings = List.of();
    private String lastScanError;
    private ReleaseInfo availableUpdate;

    private final Path showRequest;
    /** The installer's request to close before it replaces the program ({@link InstanceGuard#CLOSE_FOR_UPDATE_REQUEST}). */
    private final Path closeRequest;
    private volatile boolean closingForUpdate;
    /** How the application ends; replaced in tests, where the JavaFX toolkit must keep running. */
    Runnable exitAction = Platform::exit;
    /** This program's executable; a close request names the installation it is for. */
    String ownExecutable = System.getProperty("jpackage.app-path");
    private boolean revealed;
    /** Windows startup entry; package-private and replaceable so tests never touch the real Run key. */
    /** Isolated test copies ({@link GameOrbitApp#isolated}) never read or write the Windows startup entry. */
    StartupRegistration startup = GameOrbitApp.isolated ? StartupRegistration.disabled() : StartupRegistration.forCurrentProcess();
    /** Clock of the Statistics page (local time zone); replaceable in tests. */
    java.time.Clock clock = java.time.Clock.systemDefaultZone();
    /** Experimental direct launch (setting "directLaunch.minecraft", off by default); replaceable in tests. */
    br.com.gameorbit.directlaunch.DirectLaunchService directLaunch;
    /** The official Minecraft Launcher's settings file; replaceable so tests never touch the real one. */
    br.com.gameorbit.directlaunch.MinecraftLauncherSettings minecraftLauncherSettings;
    MainWindow(Stage stage, Library library, Path data) {
        showRequest=data.resolve("show-window.request");
        closeRequest=data.resolve(InstanceGuard.CLOSE_FOR_UPDATE_REQUEST);
        // A request left from an installation that ran while GameOrbit was closed must not close this start.
        try { Files.deleteIfExists(closeRequest); } catch (java.io.IOException ignored) { /* checked again by the monitor */ }
        dataDir = data;
        minecraftLauncherSettings = br.com.gameorbit.directlaunch.MinecraftLauncherSettings.forDataDir(
                br.com.gameorbit.directlaunch.MinecraftLauncherSettings.defaultFile(), data, MainWindow::minecraftLauncherRunning);
        this.stage = stage;
        this.library = library;
        // Settings changed by Alpha 5 kept no owner record: derive it once (reads only the launcher file).
        minecraftLauncherSettings.migrateLegacyOwner(flag(DIRECT_LAUNCH_MINECRAFT, false) || flag(DIRECT_LAUNCH_CLEANUP, false));
        this.i18n = new LocalizationService(LanguagePreference.fromCode(library.setting("language", "system")));
        this.tracker = new Playtime(library);
        this.directLaunch = new br.com.gameorbit.directlaunch.DirectLaunchService(() -> tracker.sessions().keySet(),
                () -> minecraftLauncherSettings == null ? "" : minecraftLauncherSettings.locale());
        NetworkPolicy.offline(Boolean.parseBoolean(library.setting("offline","false")));
        this.art = new Artwork(data);
        this.art.limit(Integer.parseInt(library.setting("cacheMb", "256")));
        this.art.setGridDbKeySupplier(() -> library.setting("gridDbKey", ""));
        this.art.setSteamRootsSupplier(() -> SteamDetector.steamRoots(customSearchDirs()));
        this.art.setTitleFunction(library::title);
        this.logger = new AppLogger(data);
        directLaunch.log(step -> logger.info("DirectLaunch", step));
        this.logger.info("App", "GameOrbit initialized (v" + AppVersion.CURRENT + ")");
        this.diagnosticsService = new DiagnosticsService(library, tracker, art, logger, PLATFORMS);
        this.diagnosticsService.setCustomSearchDirs(this::customSearchDirs);
        this.statusManager = new StatusMessageManager(i18n, () -> flag("animations", true));
        this.statusManager.showInfo(() -> i18n.t("status.preparing")); // re-translated on a language switch
        this.monitorLabel = label(i18n.t("monitor.active"), "monitor-label");
        this.scanStatus = i18n.t("status.localLibrary");
        this.actions = new GameActions(this);
        this.shelf = new LibraryView(this);

        this.collections = new CollectionsUi(this, compactMenu);
        this.appearance = new AppearanceController(this, root, data);
        Scene scene = new Scene(appearance.shell);
        root.getStyleClass().add("main-shell");
        java.util.Optional<String> devBuild = DevBuild.label();
        if (GameOrbitApp.isolated || devBuild.isPresent()) {
            // Unmistakable in screenshots: the system title bar alone is easy to miss. A development package also names
            // its build (R1, R2...), because every development package carries the same version number.
            String text = GameOrbitApp.isolated ? i18n.t("app.isolated.banner", AppVersion.CURRENT, data.toString()) : "";
            if (devBuild.isPresent()) text = i18n.t("app.dev.build", devBuild.get()) + (text.isEmpty() ? "" : " — " + text);
            Label banner = label(text, "isolated-banner");
            banner.setMaxWidth(Double.MAX_VALUE);
            banner.setId("isolated-banner");
            root.setTop(banner);
        }
        scene.getStylesheets().add(Objects.requireNonNull(getClass().getResource("/css/gameorbit.css")).toExternalForm());
        stage.setScene(scene);
        String title = GameOrbitApp.isolated ? i18n.t("app.isolated.title", i18n.t("app.name")) : i18n.t("app.name");
        stage.setTitle(devBuild.map(id -> title + " — " + i18n.t("app.dev.build", id)).orElse(title));

        var icon = DesktopTray.logo();
        var fxIcon = new WritableImage(48, 48);
        for (int y = 0; y < 48; y++)
            for (int x = 0; x < 48; x++)
                fxIcon.getPixelWriter().setArgb(x, y, icon.getRGB(x, y));
        stage.getIcons().add(fxIcon);

        var bounds = Screen.getPrimary().getVisualBounds();
        stage.setWidth(Math.min(1280, bounds.getWidth()));
        stage.setHeight(Math.min(820, bounds.getHeight()));
        // The first layout uses the preferred size: without this, a sidebar with many collections makes it thousands of
        // pixels tall and the library list keeps the rows it built for that height, restyled on every page switch.
        appearance.shell.setPrefSize(stage.getWidth(), stage.getHeight());
        stage.setMinWidth(Math.min(720, bounds.getWidth()));
        stage.setMinHeight(Math.min(510, bounds.getHeight()));

        stage.widthProperty().addListener((o, old, width) -> {
            if ((old.doubleValue() < 940) != (width.doubleValue() < 940)
                    && library.setting("compact", "auto").equals("auto")) {
                sidebar();
            }
        });
        stage.focusedProperty().addListener((o, was, focused) -> {
            if (focused) refreshVisibleCenter();
        });

        HBox.setHgrow(statusManager.node(), Priority.ALWAYS);
        HBox footer = row(10, statusManager.node(), monitorLabel);
        footer.getStyleClass().add("footer");
        root.setBottom(footer);

        stage.setOnCloseRequest(e -> {
            e.consume();
            if (tray.available() && flag("tray", true)) stage.hide();
            else exit();
        });
        stage.showingProperty().addListener((o, a, b) -> visibilityChanged());
        stage.iconifiedProperty().addListener((o, a, b) -> visibilityChanged());
        stage.setOnShown(e -> Platform.runLater(this::themeCaption));

        applyTheme();
        sidebar();
        navigate(page);
    }

    private void visibilityChanged() {
        visualsVisible = stage.isShowing() && !stage.isIconified();
        appearance.windowState(stage.isIconified(), !stage.isShowing());
        art.background(!visualsVisible);
        if (!visualsVisible && dealImages != null) dealImages.clearMemory();
        if (diagnosticsView != null) diagnosticsView.setLive(visualsVisible);
        updateStoragePause();
        if (visualsVisible) {
            monitorLabel.setText(i18n.t(monitorOk ? "monitor.active" : "monitor.unavailable"));
            refreshVisibleCenter();
        }
    }

    private void refreshVisibleCenter() {
        if (root.getCenter() == shelf) shelf.refresh();
        else if (activity != null) activity.update();
        else if (storageView != null && root.getCenter() == storageView) storageView.render();
        else if (dealsView != null && root.getCenter() == dealsView) dealsView.render(); // drops giveaways that ended meanwhile
        else if (diagnosticsView != null && root.getCenter() == diagnosticsView) diagnosticsView.refreshLiveMonitoring();
    }

    void show() {
        show(true);
    }

    /**
     * @param visible false for an automatic start minimized: the window stays in the tray (or
     *                minimized on the taskbar when there is no tray) while monitoring runs normally
     */
    void show(boolean visible) {
        tray.install(i18n, this::reveal, this::exit);
        tray.applyTheme(root.getScene().getStylesheets(), flag("light", false), root.getStyle());
        Platform.setImplicitExit(false);
        if (visible) {
            reveal();
        } else if (!tray.available()) {
            stage.setIconified(true);
            stage.show();
            revealed = true;
        } else {
            art.background(true); // nothing on screen: no artwork decoding until the window opens
        }
        work(this::repairStartupEntry);
        monitor.scheduleWithFixedDelay(() -> {
            try {
                if(Files.deleteIfExists(showRequest))Platform.runLater(this::reveal);
                if(!closingForUpdate&&InstanceGuard.takeCloseRequest(closeRequest, ownExecutable, java.time.Instant.now()))Platform.runLater(this::closeForUpdate);
                tracker.poll();
                appearance.pollLock();
                monitorFinished(true);
            } catch (Exception e) {
                monitorFinished(false);
            }
        }, 0, 2, TimeUnit.SECONDS);
        monitor.scheduleWithFixedDelay(() -> {
            try {
                library.save();
            } catch (Exception e) {
                report(e);
            }
            notifyCredentialStatus();
            pollInstallWatch();
        }, 5, 5, TimeUnit.SECONDS);
        notifyCredentialStatus();
        // Drives first (no launcher scan): games on a disconnected drive leave the installed list at once.
        work(() -> {
            library.refreshAvailability();
            Platform.runLater(this::availabilityChanged);
        });
        if (flag("scanOnStart", true)) scan();
        else statusManager.showTemporaryInfo(() -> scanStatus);

        monitor.scheduleAtFixedRate(() -> Platform.runLater(() -> {
            collections.forceRefresh();
            if (root.getCenter() == shelf && page.kind() == Page.Kind.COLLECTION) shelf.refresh();
        }), 1, 1, TimeUnit.HOURS);
        if (flag("update.auto", true)) {
            monitor.schedule(() -> checkUpdatesAsync(false, null), 2, TimeUnit.SECONDS);
        }
    }

    /** Opens the window from the tray or a second launch; the first reveal of a start in the tray centers it. */
    void reveal() {
        boolean first = !revealed;
        revealed = true;
        stage.show();
        stage.setIconified(false);
        if (first) stage.centerOnScreen();
        stage.toFront();
        themeCaption();
    }

    private void repairStartupEntry() {
        try {
            if (startup.repair() == StartupRegistration.Repair.REWRITTEN)
                logger.info("Startup", "Windows startup entry now points to this GameOrbit executable");
        } catch (java.io.IOException e) {
            logger.warn("Startup", "Windows startup entry could not be checked: " + e.getMessage());
        }
    }

    boolean flag(String key, boolean fallback) {
        return Boolean.parseBoolean(library.setting(key, Boolean.toString(fallback)));
    }

    static final String DIRECT_LAUNCH_MINECRAFT = "directLaunch.minecraft";
    /** Set when the option was turned off while the launcher was open (it rewrites its settings on exit). */
    static final String DIRECT_LAUNCH_CLEANUP = "directLaunch.minecraft.cleanup";

    /** The official Minecraft Launcher process (not the game, which is javaw.exe). */
    static boolean minecraftLauncherRunning() {
        return DirectLaunchUninstall.minecraftLauncherRunning();
    }

    /**
     * Finishes turning direct launch off: removes GameOrbit's launcher option again if the launcher
     * wrote it back when it closed. Only while the option is off and the launcher is not running.
     */
    void finishDirectLaunchCleanup() {
        if (!flag(DIRECT_LAUNCH_CLEANUP, false) || flag(DIRECT_LAUNCH_MINECRAFT, false) || minecraftLauncherSettings == null) return;
        if (minecraftLauncherRunning()) return;
        try {
            var removal = minecraftLauncherSettings.disable();
            prefer(DIRECT_LAUNCH_CLEANUP, "false");
            logger.info("DirectLaunch", "Pending launcher option cleanup finished: " + removal);
        } catch (br.com.gameorbit.directlaunch.MinecraftLauncherSettings.LauncherOpenException e) {
            // Still open: stays pending until the next check.
        } catch (java.io.IOException e) {
            logger.warn("DirectLaunch", "Launcher option not removed: " + e.getClass().getSimpleName());
        }
    }

    /** The direct-launch integration for this game, only when the user turned it on (Windows only). */
    Optional<br.com.gameorbit.directlaunch.LauncherAutomation> directLaunchFor(Game g) {
        if (g == null || !com.sun.jna.Platform.isWindows() || !flag(DIRECT_LAUNCH_MINECRAFT, false)) return Optional.empty();
        return directLaunch.automationFor(g.id());
    }

    void prefer(String key, String value) {
        library.settingValue(key, value);
        save();
    }

    private static double linear(double c){return c<=.04045?c/12.92:Math.pow((c+.055)/1.055,2.4);}
    /** Shows the stored appearance (theme, accent, translucency, wallpaper). */
    void applyTheme() {
        appearance.applySaved();
        themeChanged();
    }

    /** Title bar and tray menu follow the theme on screen (including Settings' preview). */
    void themeChanged() {
        themeCaption();
        if (root.getScene() != null) {
            tray.applyTheme(root.getScene().getStylesheets(), appearance.shown().light(), root.getStyle());
        }
    }

    void onInitialReveal() {
        if (root.getCenter() == shelf && flag("animations", true)) {
            shelf.replayEntranceWave(110.0);
        }
    }

    void refreshWindowChrome() {
        themeCaption();
    }

    void applyLanguage(LanguagePreference pref) {
        prefer("language", pref.code());
        i18n.setPreference(pref);
        i18nUpdaters.forEach(Runnable::run);
        collections.texts();
        tray.updateTexts(i18n);
        monitorLabel.setText(i18n.t(monitorOk ? "monitor.active" : "monitor.unavailable"));
        refreshScanStatusText();
        statusManager.refreshLanguage();
        // The library view is kept between pages: re-translate it even when another page is shown, or its
        // toolbar, filters and tiles would keep the previous language until a restart.
        if (root.getCenter() != shelf) shelf.refreshLanguage();

        if (gameId != null) {
            Game g = library.get(gameId);
            if (g != null) {
                double v = activity != null ? activity.getVvalue() : 0;
                showDetails(g);
                ActivityView target = activity;
                if (target != null) Platform.runLater(() -> target.setVvalue(v));
                return;
            }
        }

        if (root.getCenter() == shelf) {
            shelf.refreshLanguage();
        } else if (page.kind() == Page.Kind.STATS && activity != null) {
            double v = activity.getVvalue();
            activity = new ActivityView(this, null);
            ActivityView target = activity;
            root.setCenter(activity);
            Platform.runLater(() -> target.setVvalue(v));
        } else if (page.kind() == Page.Kind.STORAGE && storageView != null) {
            String volume = storageView.selectedVolume();
            storageView.dispose();
            storageView = new StorageView(this, storage(), volume);
            root.setCenter(storageView);
        } else if (page.kind() == Page.Kind.DEALS && dealsView != null) {
            var criteria = dealsView.criteria();
            dealsView.dispose();
            dealsView = new DealsView(this, deals(), dealImages(), criteria);
            root.setCenter(dealsView);
        } else if (page.kind() == Page.Kind.DIAGNOSTICS && diagnosticsView != null) {
            double v = diagnosticsView.getVvalue();
            diagnosticsView.dispose();
            diagnosticsView = buildDiagnosticsView();
            DiagnosticsView target = diagnosticsView;
            root.setCenter(diagnosticsView);
            Platform.runLater(() -> target.setVvalue(v));
        } else if (page.kind() == Page.Kind.SETTINGS || page.kind() == Page.Kind.ABOUT) {
            double v = root.getCenter() instanceof ScrollPane sp ? sp.getVvalue() : 0;
            root.setCenter(page.kind() == Page.Kind.SETTINGS ? SettingsView.build(this) : SettingsView.about(this));
            if (root.getCenter() instanceof ScrollPane sp) {
                Platform.runLater(() -> sp.setVvalue(v));
            }
        }
    }

    private void refreshScanStatusText() {
        if (scanning) {
            scanStatus = i18n.t("status.scanning");
        } else if (lastScanError != null) {
            scanStatus = i18n.t("status.updateFailed", lastScanError);
        } else if (lastDetectedCount >= 0) {
            scanStatus = lastScanWarnings.isEmpty()
                    ? i18n.plural("status.updated", lastDetectedCount, lastDetectedCount)
                    : String.join("  ·  ", lastScanWarnings);
        } else {
            scanStatus = i18n.t("status.localLibrary");
        }
    }

    UpdateChannel updateChannel() {
        return UpdateChannel.fromCode(library.setting("update.channel", ""), AppVersion.CURRENT);
    }

    ReleaseInfo availableUpdate() {
        return availableUpdate;
    }

    void checkUpdatesAsync(boolean manual, Consumer<UpdateService.CheckResult> onFinished) {
        if (closing || checkingUpdates) return;
        checkingUpdates = true;
        work(() -> {
            UpdateService.CheckResult result;
            try {
                result = updateService.check(updateChannel(), library.setting("update.ignored", ""), manual);
            } finally {
                checkingUpdates = false;
            }
            Platform.runLater(() -> {
                if (closing) return;
                if (result.checkedAt() != null && (result.status() == UpdateService.Status.UP_TO_DATE
                        || result.status() == UpdateService.Status.UPDATE_AVAILABLE)) {
                    prefer("update.lastCheck", Long.toString(result.checkedAt().getEpochSecond()));
                }
                if (result.status() == UpdateService.Status.UPDATE_AVAILABLE && result.update().isPresent()) {
                    availableUpdate = result.update().get();
                    updateBadgeVisible.set(true);
                    message(i18n.t("update.availableStatus", availableUpdate.tagName()));
                    if (manual || stage.isShowing()) {
                        showUpdateDialog(availableUpdate);
                    }
                } else if (result.status() == UpdateService.Status.UP_TO_DATE) {
                    availableUpdate = null;
                    updateBadgeVisible.set(false);
                    if (manual) {
                        actions.message(GameOrbitDialog.Kind.INFO, i18n.t("update.section"),
                                i18n.t("update.upToDate", "v" + AppVersion.CURRENT));
                    }
                } else if (manual) {
                    String key = result.status() == UpdateService.Status.RATE_LIMITED ? "update.rateLimited" : "update.error";
                    actions.message(GameOrbitDialog.Kind.WARNING, i18n.t("update.section"), i18n.t(key));
                }
                if (onFinished != null) onFinished.accept(result);
            });
        });
    }

    void showUpdateDialog(ReleaseInfo release) {
        if (release == null) return;
        UpdateDialog.show(
                stage,
                root.getScene().getStylesheets(),
                flag("light", false),
                root.getStyle(),
                flag("animations", true),
                i18n,
                release,
                ignoredVer -> {
                    prefer("update.ignored", ignoredVer);
                    availableUpdate = null;
                    updateBadgeVisible.set(false);
                }
        );
    }

    void restoreIgnoredUpdates() {
        prefer("update.ignored", "");
        message(i18n.t("update.ignoredRestored"));
    }

    Instant lastUpdateCheckInstant() {
        String raw = library.setting("update.lastCheck", "");
        if (raw.isBlank()) return null;
        try {
            return Instant.ofEpochSecond(Long.parseLong(raw));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void themeCaption() {
        if (stage.isShowing()) WindowsCaption.apply(stage.getTitle(), appearance.shown().light(), appearance.shown().accent());
    }

    Page page() {
        return page;
    }

    LibraryView shelfView() {
        return shelf;
    }

    void navigate(Page name) {
        if (diagnosticsView != null) {
            diagnosticsView.dispose();
            diagnosticsView = null;
        }
        disposeStorageView();
        disposeDealsView();
        // An appearance preview that was not applied ends when Settings is left, and its listener is released.
        if (name.kind() != Page.Kind.SETTINGS) appearance.leaveSettings();
        Button prev = navigation.get(page);
        if (prev != null) prev.getStyleClass().remove("selected");
        page = name;
        gameId = null;
        activity = null;
        Button next = navigation.get(page);
        if (next != null) next.getStyleClass().add("selected");
        collections.select(page);
        switch (name.kind()) {
            case DIAGNOSTICS -> {
                diagnosticsView = buildDiagnosticsView();
                root.setCenter(diagnosticsView);
            }
            case SETTINGS -> root.setCenter(SettingsView.build(this));
            case ABOUT -> root.setCenter(SettingsView.about(this));
            case STATS -> {
                activity = new ActivityView(this, null);
                root.setCenter(activity);
            }
            case STORAGE -> {
                storageView = new StorageView(this, storage(), "");
                root.setCenter(storageView);
            }
            case DEALS -> {
                dealsView = new DealsView(this, deals(), dealImages(), br.com.gameorbit.deals.DealsQuery.Criteria.DEFAULT);
                root.setCenter(dealsView);
            }
            default -> {
                root.setCenter(shelf);
                shelf.open(name);
            }
        }
    }

    /** The Storage page's service, created on first use (nothing is measured before the page opens). */
    br.com.gameorbit.storage.StorageService storage() {
        if (storage == null) {
            storage = storageFactory.apply(dataDir);
            storage.logger((level, text) -> {
                if (level.equals("warn")) logger.warn("Storage", text);
                else logger.info("Storage", text);
            });
            updateStoragePause();
        }
        return storage;
    }

    /**
     * Folder walks run only while the window is visible and no game is being played: a walk reads many
     * files and must never compete with a running game for the disk.
     */
    private void updateStoragePause() {
        var s = storage;
        if (s == null) return;
        try {
            s.setPaused(!visualsVisible || !playing.isEmpty());
        } catch (RuntimeException e) {
            // Called from the monitor thread: a storage failure must never stop playtime monitoring.
            logger.warn("Storage", "pause update failed: " + e.getClass().getSimpleName());
        }
    }

    private void disposeStorageView() {
        if (storageView != null) {
            storageView.dispose();
            storageView = null;
        }
    }

    /**
     * The Deals service, created when the page first opens: before that no thread, cache read or request
     * exists. There is no timer; data refreshes only when the page opens (at most every 15 min) or on "Refresh".
     */
    br.com.gameorbit.deals.DealsService deals() {
        if (deals == null) {
            deals = br.com.gameorbit.deals.DealsService.inDataDir(dataDir, this::dealsFeedSource, Platform::runLater);
            deals.logger((level, text) -> {
                if (level.equals("warn")) logger.warn("Deals", text);
                else logger.info("Deals", text);
            });
        }
        return deals;
    }

    /** The open Deals page, or null (tests). */
    DealsView dealsView() {
        return dealsView;
    }

    /** True when the Deals service exists (only after the page was opened). */
    boolean dealsStarted() {
        return deals != null && deals.started();
    }

    DealImages dealImages() {
        if (dealImages == null) dealImages = new DealImages(dataDir, job -> deals().background(job));
        return dealImages;
    }

    /**
     * Where the feed comes from: the {@code gameorbit.deals.feed} system property or the
     * {@code GAMEORBIT_DEALS_FEED} environment variable (development), otherwise the user's setting.
     */
    String dealsFeedSource() {
        String override = dealsFeedOverride();
        return override != null ? override : library.setting(DEALS_FEED, "").strip();
    }

    /** The development override, or null when the setting applies. */
    static String dealsFeedOverride() {
        String p = System.getProperty("gameorbit.deals.feed");
        if (p != null && !p.isBlank()) return p.strip();
        String e = System.getenv("GAMEORBIT_DEALS_FEED");
        return e != null && !e.isBlank() ? e.strip() : null;
    }

    private void disposeDealsView() {
        if (dealsView != null) {
            dealsView.dispose();
            dealsView = null;
        }
    }

    private DiagnosticsView buildDiagnosticsView() {
        return new DiagnosticsView(
                stage,
                diagnosticsService,
                logger,
                i18n,
                () -> monitorOk,
                () -> scanStatus,
                () -> {
                    String k = library.setting("gridDbKey", "");
                    return k.isBlank() ? List.of() : List.of(k);
                },
                this::message
        );
    }

    void details(Game g) {
        showDetails(g);
        enter();
    }

    private void showDetails(Game g) {
        disposeStorageView();
        disposeDealsView();
        gameId = g.id();
        activity = new ActivityView(this, g);
        root.setCenter(activity);
    }

    private ParallelTransition entry;

    void enter() {
        if (entry != null) {
            entry.stop();
            Node old = entry.getNode();
            old.setOpacity(1);
            old.setScaleX(1);
            old.setScaleY(1);
            entry = null;
        }
        if (!flag("animations", true)) return;
        Node target = root.getCenter();
        if (target == shelf) {
            // LibraryView animates its game cards individually in a sequential cascade; keep header & filters steady.
            return;
        }
        Duration duration = Duration.millis(180);
        FadeTransition fade = new FadeTransition(duration);
        fade.setFromValue(0.65);
        fade.setToValue(1);
        ScaleTransition zoom = new ScaleTransition(duration);
        zoom.setFromX(0.985);
        zoom.setFromY(0.985);
        zoom.setToX(1);
        zoom.setToY(1);
        entry = new ParallelTransition(target, fade, zoom);
        entry.setInterpolator(Interpolator.EASE_OUT);
        entry.setOnFinished(e -> entry = null);
        entry.play();
    }

    void back() {
        navigate(page);
        enter();
    }

    void sidebar() {
        compactMenu.set(flag("compact", stage.getWidth() < 940));
        if (root.getLeft() != null) return;

        VBox links = new VBox(3);
        var logo = icon("orbit");
        StackPane mark = new StackPane(logo);
        mark.getStyleClass().add("brand-mark");
        HBox brand = row(11, mark);
        Label wordmark = label(i18n.t("app.name"), "brand");
        expandedOnly(wordmark);
        brand.getChildren().add(wordmark);
        brand.getStyleClass().add("brand-row");
        VBox top = new VBox(brand);

        group(links, "nav.section.library");
        nav(links, Page.ALL_GAMES, "library", () -> i18n.t("nav.allGames"), false);
        nav(links, Page.FAVORITES, "heart", () -> i18n.t("nav.favorites"), false);
        nav(links, Page.RECENT, "clock", () -> i18n.t("nav.recent"), false);
        nav(links, Page.STATS, "chart", () -> i18n.t("nav.stats"), false);
        nav(links, Page.STORAGE, "storage", () -> i18n.t("nav.storage"), false);
        nav(links, Page.DEALS, "tag", () -> i18n.t("nav.deals"), false);

        links.getChildren().add(collections.node());

        group(links, "nav.section.platforms");
        for (String p : PLATFORMS) {
            nav(links, Page.platform(p), p.equals("Local") ? "folder" : "platform", () -> i18n.platformName(p), false);
        }

        ScrollPane scrolling = new ScrollPane(links);
        scrolling.setFitToWidth(true);
        scrolling.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        VBox.setVgrow(scrolling, Priority.ALWAYS);

        VBox bottom = new VBox(3);
        bottom.getStyleClass().add("side-bottom");
        nav(bottom, Page.DIAGNOSTICS, "diagnostics", () -> i18n.t("nav.diagnostics"), false);
        nav(bottom, Page.SETTINGS, "settings", () -> i18n.t("nav.settings"), false);
        nav(bottom, Page.ABOUT, "info", () -> i18n.t("nav.about"), true);

        StringProperty collapseText = new SimpleStringProperty(i18n.t("nav.collapse"));
        StringProperty expandText = new SimpleStringProperty(i18n.t("nav.expand"));
        Button collapse = button(collapseText.get(), "menu", "nav", () -> {
            prefer("compact", Boolean.toString(!compactMenu.get()));
            sidebar();
        });
        collapse.textProperty().bind(Bindings.when(compactMenu).then("").otherwise(collapseText));
        Tooltip hint = new Tooltip();
        hint.textProperty().bind(Bindings.when(compactMenu).then(expandText).otherwise(collapseText));
        collapse.setTooltip(hint);
        // Screen readers: the button always has a name, also when the collapsed menu shows only the icon.
        collapse.accessibleTextProperty().bind(hint.textProperty());
        i18nUpdaters.add(() -> {
            collapseText.set(i18n.t("nav.collapse"));
            expandText.set(i18n.t("nav.expand"));
        });
        bottom.getChildren().add(collapse);

        VBox side = new VBox(top, scrolling, bottom);
        side.getStyleClass().add("sidebar");
        side.prefWidthProperty().bind(Bindings.when(compactMenu).then(70).otherwise(205));
        side.setMinWidth(Region.USE_PREF_SIZE);
        root.setLeft(side);
    }

    private void expandedOnly(Node node) {
        node.visibleProperty().bind(compactMenu.not());
        node.managedProperty().bind(node.visibleProperty());
    }

    private void group(VBox box, String textKey) {
        Separator separator = new Separator();
        separator.visibleProperty().bind(compactMenu);
        separator.managedProperty().bind(compactMenu);
        VBox.setMargin(separator, new Insets(12, 4, 7, 4));
        Label title = label(i18n.t(textKey), "section-label");
        expandedOnly(title);
        VBox.setMargin(title, new Insets(17, 0, 5, 10));
        i18nUpdaters.add(() -> title.setText(i18n.t(textKey)));
        box.getChildren().addAll(separator, title);
    }

    private void nav(VBox box, Page name, String glyph, Supplier<String> titleSupplier, boolean withUpdateDot) {
        String initialTitle = titleSupplier.get();
        Button b = button(initialTitle, glyph, "nav", () -> {
            navigate(name);
            enter();
        });
        ScaleTransition press = new ScaleTransition(Duration.millis(85), b);
        b.armedProperty().addListener((o, was, armed) -> {
            press.stop();
            double scale = armed ? 0.98 : 1;
            if (flag("animations", true)) {
                press.setToX(scale);
                press.setToY(scale);
                press.play();
            } else {
                b.setScaleX(1);
                b.setScaleY(1);
            }
        });
        Node graphicNode;
        if (glyph.equals("platform")) {
            String code = switch (name.platform()) {
                case "Epic Games" -> "EP";
                case "Riot Games" -> "RI";
                case "Loading Bay" -> "LB";
                case "Battle.net" -> "B";
                case "Rockstar Games" -> "R★";
                case "Ubisoft Connect" -> "U";
                case "Outros" -> "···";
                default -> name.platform().substring(0, 1);
            };
            Label monogram = label(code, "platform-mark");
            monogram.getStyleClass().add("store-" + PLATFORMS.indexOf(name.platform()));
            graphicNode = monogram;
        } else {
            graphicNode = b.getGraphic();
        }
        if (withUpdateDot && graphicNode != null) {
            Circle dot = new Circle(3.5);
            dot.getStyleClass().add("update-dot");
            dot.visibleProperty().bind(updateBadgeVisible);
            dot.managedProperty().bind(updateBadgeVisible);
            StackPane badged = new StackPane(graphicNode, dot);
            StackPane.setAlignment(dot, Pos.TOP_RIGHT);
            graphicNode = badged;
        }
        b.setGraphic(graphicNode);
        navigation.put(name, b);

        StringProperty titleProp = new SimpleStringProperty(initialTitle);
        b.textProperty().bind(Bindings.when(compactMenu).then("").otherwise(titleProp));
        b.setMaxWidth(Double.MAX_VALUE);
        b.setAccessibleText(initialTitle);
        Tooltip tip = new Tooltip(initialTitle);
        b.tooltipProperty().bind(Bindings.when(compactMenu).then(tip).otherwise((Tooltip) null));
        i18nUpdaters.add(() -> {
            String updated = titleSupplier.get();
            titleProp.set(updated);
            tip.setText(updated);
            b.setAccessibleText(updated);
        });
        box.getChildren().add(b);
    }

    /** A collection was created, changed or deleted: the library page and sidebar follow. */
    void collectionsChanged() {
        collections.refresh();
        if (root.getCenter() == shelf) shelf.refresh();
    }

    void changed() {
        save();
        collections.refresh();
        if (gameId != null) {
            Game g = library.get(gameId);
            if (g != null) showDetails(g);
            else back();
        } else if (root.getCenter() == shelf) {
            shelf.refresh();
        }
    }

    private void monitorFinished(boolean ok) {
        boolean healthChanged = monitorOk != ok;
        monitorOk = ok;
        Set<String> active = tracker.sessions().keySet();
        boolean changed = !playing.equals(active);
        if (changed) {
            for (String id : active) if (!playing.contains(id)) logSession(id, "started");
            boolean ended = false;
            for (String id : playing) if (!active.contains(id)) {
                logSession(id, "ended");
                ended = true;
            }
            if (ended) {
                try { library.save(); } catch (java.io.IOException e) { report(e); }
            }
            playing = active;
            updateStoragePause();
            boolean anyGame = !active.isEmpty();
            Platform.runLater(collections::refresh); // smart collections follow sessions (no polling)
            Platform.runLater(() -> appearance.gameRunning(anyGame));
        }
        var launchers = tracker.activeLauncherPlatforms();
        if (visualsVisible && (healthChanged || changed || !active.isEmpty() || !launchers.isEmpty()))
            Platform.runLater(() -> {
                if (closing || !visualsVisible) return;
                if (healthChanged) monitorLabel.setText(i18n.t(ok ? "monitor.active" : "monitor.unavailable"));
                statusManager.onMonitorTick(active, launchers);
                if (!changed && active.isEmpty()) return;
                if (activity != null) activity.tick(changed);
                if (root.getCenter() == shelf) shelf.monitorTick(active);
                // A session started or ended: the Storage page's "last session" must not stay stale.
                else if (changed && storageView != null && root.getCenter() == storageView) storageView.render();
            });
    }

    private void logSession(String id, String action) {
        Game g = library.get(id);
        logger.info("Monitor", "Session " + action + ": " + (g == null ? id : g.name()) + " (" + id + ")");
    }

    List<Path> customSearchDirs() {
        String raw = library.setting("customSearchDirs", "");
        if (raw == null || raw.isBlank()) return List.of();
        List<Path> dirs = new ArrayList<>();
        for (String line : raw.split("\\R")) {
            if (line.isBlank()) continue;
            try {
                Path p = Path.of(line.strip()).toAbsolutePath().normalize();
                if (Files.isDirectory(p) && !dirs.contains(p)) dirs.add(p);
            } catch (InvalidPathException ignored) {
            }
        }
        return List.copyOf(dirs);
    }

    /** Monitor thread, every 5 s: a settled drive or launcher-folder change starts one reconciliation. */
    private void pollInstallWatch() {
        try {
            if (!scanning && !closing && installWatch.poll(System.currentTimeMillis())) {
                logger.info("Detector", "Drives or launcher folders changed: reconciling the library");
                Platform.runLater(this::scan);
            }
        } catch (RuntimeException e) {
            logger.warn("Detector", "Drive watch: " + e.getMessage());
        }
    }

    /** JavaFX thread: views that show installation state follow a new availability snapshot. */
    void availabilityChanged() {
        shelf.refresh();
        if (activity != null) activity.update();
        if (storageView != null && root.getCenter() == storageView) storageView.refresh(false);
    }

    private String availabilitySummary() {
        var counts = library.stateCounts();
        int unavailable = counts.getOrDefault(InstallState.UNAVAILABLE, 0), unknown = counts.getOrDefault(InstallState.UNKNOWN, 0);
        return unavailable == 0 && unknown == 0 ? "" : " (" + unavailable + " unavailable, " + unknown + " unverified)";
    }

    void scan() {
        if (scanning || closing) return;
        scanning = true;
        statusManager.showLoading(() -> i18n.t("status.scanning"));
        shelf.scanning(true);
        List<Path> customDirs = customSearchDirs();
        work(() -> {
            try {
                Detector.Result result = Detector.scan(customDirs);
                library.reconcile(result);
                library.save();
                installWatch.watch(InstallWatch.launcherFolders(library.snapshot(), SteamDetector.steamRoots(customDirs)));
                lastDetectedCount = result.games().size();
                lastScanWarnings = result.warnings();
                lastScanError = null;
                logger.info("Detector", "Library scan finished: " + lastDetectedCount + " detected"
                        + availabilitySummary());
                for (String w : lastScanWarnings) logger.warn("Detector", w);
                br.com.gameorbit.service.diagnostics.DiagnosticsService.logNewDetectionIssues(logger);
            } catch (Exception e) {
                lastScanError = i18n.describe(e);
                logger.error("Detector", "Library scan failed", e);
            } finally {
                Platform.runLater(() -> {
                    scanning = false;
                    refreshScanStatusText();
                    shelf.scanning(false);
                    statusManager.showTemporaryInfo(() -> scanStatus);
                    shelf.refresh();
                    if (activity != null) activity.update();
                });
            }
        });
    }

    interface Work {
        void run() throws Exception;
    }

    void work(Work job) {
        if (!closing) worker.execute(() -> {
            try {
                job.run();
            } catch (Exception e) {
                report(e);
            }
        });
    }

    void save() {
        work(library::save);
    }

    void shelfArtworkChanged() {
        shelf.invalidate();
    }

    private volatile long credentialNotified;

    /** SteamGridDB key problems are shown once per status change, never on every 5 s save. */
    private void notifyCredentialStatus() {
        long version = library.credentialStatusVersion();
        if (version == credentialNotified) return;
        credentialNotified = version;
        String key = switch (library.credentialStatus()) {
            case PROTECT_FAILED -> "credential.protectFailed";
            case UNLOCK_FAILED -> "credential.unlockFailed";
            case OK -> null;
        };
        if (key != null) Platform.runLater(() -> statusManager.showError(() -> i18n.t(key)));
    }

    void report(Exception e) {
        Platform.runLater(() -> statusManager.showError(() -> i18n.t("status.error", i18n.describe(e))));
    }

    void message(String text) {
        statusManager.showTemporaryInfo(text);
    }

    void exit() {
        if (GameOrbitDialog.confirmExit(
                stage,
                root.getScene().getStylesheets(),
                flag("light", false),
                root.getStyle(),
                flag("animations", true),
                i18n)) {
            Platform.exit();
        }
    }

    /**
     * The installer asked GameOrbit to close before it replaces the program: the normal exit (no
     * confirmation), which stops tracking, closes the services and saves the library in {@link #stop}.
     */
    void closeForUpdate() {
        closingForUpdate = true;
        logger.info("App", "Closing for an update (requested by the installer)");
        exitAction.run();
    }

    boolean closingForUpdate() {
        return closingForUpdate;
    }

    void stop() throws Exception {
        closing = true;
        statusManager.dispose();
        if (diagnosticsView != null) diagnosticsView.dispose();
        disposeStorageView();
        if (storage != null) storage.close();
        disposeDealsView();
        if (deals != null) deals.close();
        tray.close();
        art.close();
        appearance.close();
        monitor.shutdownNow();
        worker.shutdown();
        worker.awaitTermination(6, TimeUnit.SECONDS);
        monitor.awaitTermination(3, TimeUnit.SECONDS);
        library.save();
        // Only after the save succeeded: the installer lifecycle test reads this line as proof.
        logger.info("App", closingForUpdate ? "Closed for an update: final checkpoint saved" : "Closed: final checkpoint saved");
    }
}
