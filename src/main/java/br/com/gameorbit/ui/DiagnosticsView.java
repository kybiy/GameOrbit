package br.com.gameorbit.ui;

import br.com.gameorbit.service.diagnostics.*;
import br.com.gameorbit.service.i18n.LocalizationService;
import br.com.gameorbit.service.update.AppVersion;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.awt.Desktop;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static br.com.gameorbit.ui.Ui.*;

/**
 * Technical Diagnostics view showing system info, platform detector details,
 * process monitoring, storage integrity, live performance, logs, and sanitized report export.
 */
public final class DiagnosticsView extends ScrollPane {
    private final Stage owner;
    private final DiagnosticsService service;
    private final AppLogger logger;
    private final LocalizationService i18n;
    private final Supplier<Boolean> monitorActiveSupplier;
    private final Supplier<String> lastScanSupplier;
    private final Supplier<Collection<String>> secretsSupplier;
    private final Consumer<String> statusNotifier;

    private final VBox content = new VBox(16);
    private final ProgressIndicator spinner = new ProgressIndicator();
    private final VBox body = new VBox(16);
    private final Timeline perfTimeline;
    private final javafx.animation.PauseTransition cpuFollowUp = new javafx.animation.PauseTransition(Duration.millis(1000));

    private Label heapCardValue, ramCardValue, cpuCardValue, uptimeCardValue;
    private Label perfHeapUsedLbl, perfRamLbl, perfCpuLbl, perfThreadsLbl, perfUptimeLbl;
    private VBox procPanelContainer;
    private final Map<String, HBox> processValues = new HashMap<>();
    private final VBox inspectedRows = new VBox(6), gameRows = new VBox(6);
    private final Label inspectionTitle = new Label(), gamesTitle = new Label();
    private ProcessDiagnostics.Snapshot previousProcesses;
    private Label privateValue, committedValue, monitorCardValue;
    private boolean disposed;
    private TextArea logArea;
    private ComboBox<String> logLevelFilter;
    private TextField logSearch;
    private final Runnable logListener;
    private DiagnosticReport currentReport;

    public DiagnosticsView(
            Stage owner,
            DiagnosticsService service,
            AppLogger logger,
            LocalizationService i18n,
            Supplier<Boolean> monitorActiveSupplier,
            Supplier<String> lastScanSupplier,
            Supplier<Collection<String>> secretsSupplier,
            Consumer<String> statusNotifier
    ) {
        this.owner = owner;
        this.service = service;
        this.logger = logger;
        this.i18n = i18n;
        this.monitorActiveSupplier = monitorActiveSupplier;
        this.lastScanSupplier = lastScanSupplier;
        this.secretsSupplier = secretsSupplier;
        this.statusNotifier = statusNotifier;

        setFitToWidth(true);
        setHbarPolicy(ScrollBarPolicy.NEVER);
        getStyleClass().add("activity-scroll");
        content.getStyleClass().add("page");
        setContent(content);

        spinner.setMaxSize(20, 20);
        spinner.setVisible(false);
        spinner.setManaged(false);

        Label title = label(i18n.t("diag.title"), "page-title");
        Label subtitle = label(i18n.t("diag.subtitle"), "muted");
        subtitle.setWrapText(true);

        Button runAllBtn = button(i18n.t("diag.btn.runAll"), "refresh", "primary", this::runAllAsync);
        Button platformsBtn = button(i18n.t("diag.btn.scanPlatforms"), null, "quiet", this::runPlatformsAsync);
        Button dbBtn = button(i18n.t("diag.btn.checkDb"), "database", "quiet", this::runDbCheckAsync);
        Button copyBtn = button(i18n.t("diag.btn.copyReport"), "copy", "quiet", () -> openPreview(true));
        Button exportBtn = button(i18n.t("diag.btn.exportReport"), "export", "quiet", () -> openPreview(false));
        Button logsBtn = button(i18n.t("diag.btn.openLogs"), "folder", "quiet", this::openLogsFolder);
        Button bugBtn = button(i18n.t("diag.btn.reportBug"), "external", "quiet", () -> UpdateDialog.openUrl(AppVersion.REPO_ISSUES_NEW));

        HBox headerRow = row(10, title, spring(), spinner, runAllBtn);
        FlowPane tools = new FlowPane(8, 8, platformsBtn, dbBtn, copyBtn, exportBtn, logsBtn, bugBtn);
        content.getChildren().addAll(headerRow, subtitle, tools, body);

        this.logListener = () -> Platform.runLater(() -> { if (!disposed && perfVisible()) refreshLogsArea(); });
        this.logger.addListener(logListener);

        this.perfTimeline = new Timeline(new KeyFrame(Duration.seconds(3), e -> {
            if (owner == null || (owner.isShowing() && !owner.isIconified())) {
                refreshLivePerformance();
                refreshLiveMonitoring();
            }
        }));
        this.perfTimeline.setCycleCount(Timeline.INDEFINITE);
        this.cpuFollowUp.setOnFinished(e -> { if (!disposed && perfVisible()) refreshLivePerformance(); });

        refreshSnapshot();
        setLive(perfVisible());
    }

    private boolean perfVisible() { return owner == null || (owner.isShowing() && !owner.isIconified()); }

    public void setLive(boolean visible) {
        if (visible && !disposed) {
            // Immediate values on entry/return (cheap counters only), then the regular 3 s cadence.
            refreshLivePerformance();
            perfTimeline.playFromStart();
            refreshLogsArea();
        } else {
            perfTimeline.stop();
            cpuFollowUp.stop();
        }
    }

    /** While the first CPU interval is open, a single short follow-up replaces "Calculating...". */
    private void followUpCpuSample(double cpuLoad) {
        if (cpuLoad == DiagnosticsService.CPU_CALCULATING && !disposed && perfVisible()) cpuFollowUp.playFromStart();
    }

    private String cpuText(double load) {
        if (load == DiagnosticsService.CPU_CALCULATING) return i18n.t("diag.perf.calculating");
        return load >= 0 ? i18n.formatDecimal(load * 100.0, 1) + "%" : i18n.t("common.unavailable");
    }

    public void dispose() {
        disposed = true;
        perfTimeline.stop();
        cpuFollowUp.stop();
        logger.removeListener(logListener);
    }

    public void refreshSnapshot() {
        double v = getVvalue();
        currentReport = service.snapshot(monitorActiveSupplier.get(), lastScanSupplier.get());
        render(currentReport);
        Platform.runLater(() -> setVvalue(v));
    }

    private void runAllAsync() {
        runAsync(() -> service.runFullDiagnostics(monitorActiveSupplier.get(), lastScanSupplier.get()));
    }

    private void runPlatformsAsync() {
        runAsync(() -> {
            service.runPlatformCheck();
            return service.snapshot(monitorActiveSupplier.get(), lastScanSupplier.get());
        });
    }

    private void runDbCheckAsync() {
        runAsync(() -> {
            service.runIntegrityCheck();
            return service.snapshot(monitorActiveSupplier.get(), lastScanSupplier.get());
        });
    }

    private void runAsync(Supplier<DiagnosticReport> job) {
        spinner.setVisible(true);
        spinner.setManaged(true);
        Thread.ofPlatform().daemon().name("gameorbit-diag").start(() -> {
            DiagnosticReport r = job.get();
            Platform.runLater(() -> {
                if (disposed) return;
                spinner.setVisible(false);
                spinner.setManaged(false);
                currentReport = r;
                double v = getVvalue();
                render(r);
                Platform.runLater(() -> setVvalue(v));
            });
        });
    }

    private void render(DiagnosticReport report) {
        body.getChildren().clear();

        var perf = report.performance();
        var gen = report.general();
        heapCardValue = label(i18n.formatBytes(perf.jvmHeapUsedBytes()), "metric-value");
        ramCardValue = label(perf.processRamBytes() >= 0 ? i18n.formatBytes(perf.processRamBytes()) : i18n.t("common.unavailable"), "metric-value");
        cpuCardValue = label(cpuText(perf.processCpuLoad()), "metric-value");
        Label dbCardValue = label("ok".equalsIgnoreCase(report.storage().integrityCheckResult()) ? i18n.t("diag.db.operational") : integrityText(report.storage().integrityCheckResult()), "metric-value");
        monitorCardValue = label(i18n.t(report.processes().monitorActive() ? "diag.monitor.active" : "diag.monitor.unavailable"), "metric-value");
        uptimeCardValue = label(i18n.formatDurationClock(perf.uptimeMillis() / 1000L), "metric-value");

        FlowPane summaryCards = new FlowPane(10, 10,
                summaryMetric(i18n.t("diag.card.processRam"), "memory", ramCardValue),
                summaryMetric(i18n.t("diag.card.cpu"), "cpu", cpuCardValue),
                summaryMetric(i18n.t("diag.card.heap"), "memory", heapCardValue),
                summaryMetric(i18n.t("diag.card.db"), "database", dbCardValue),
                summaryMetric(i18n.t("diag.card.monitor"), "diagnostics", monitorCardValue),
                summaryMetric(i18n.t("diag.card.uptime"), "clock", uptimeCardValue)
        );
        body.getChildren().add(summaryCards);

        // 3.1 General Information
        VBox generalPanel = panel(i18n.t("diag.general.title"));
        generalPanel.getChildren().addAll(
                kv(i18n.t("diag.general.appVersion"), "v" + gen.appVersion()),
                kv(i18n.t("diag.general.java"), gen.javaVersion()),
                kv(i18n.t("diag.general.javafx"), gen.javafxVersion()),
                kv(i18n.t("diag.general.os"), gen.osName() + " " + gen.osVersion()),
                kv(i18n.t("diag.general.arch"), gen.osArch()),
                kv(i18n.t("diag.general.games"), "%s / %s / %s / %s".formatted(
                        i18n.formatInt(gen.totalGames()), i18n.formatInt(gen.autoDetectedGames()),
                        i18n.formatInt(gen.manualGames()), i18n.formatInt(gen.runningGames()))),
                kv(i18n.t("diag.general.lastScan"), gen.lastLibraryScanStatus().isBlank() ? "—" : gen.lastLibraryScanStatus())
        );
        body.getChildren().add(generalPanel);

        // 3.2 - 3.4 Platforms
        VBox platformsBox = new VBox(8, label(i18n.t("diag.platforms.title"), "section-title"));
        if (report.platforms().isEmpty()) platformsBox.getChildren().add(label(i18n.t("diag.notChecked"), "muted"));
        for (var p : report.platforms()) {
            platformsBox.getChildren().add(platformCard(p));
        }
        body.getChildren().add(platformsBox);

        // 3.5 Process Monitoring
        procPanelContainer = panel(i18n.t("diag.processes.title"));
        processValues.clear();
        previousProcesses = null;
        inspectedRows.getChildren().clear();
        gameRows.getChildren().clear();
        renderProcessMonitoringContent(procPanelContainer, report.processes());
        body.getChildren().add(procPanelContainer);

        // 3.5b Artwork Resolution
        VBox artPanel = panel(i18n.t("diag.artwork.title"));
        List<Artwork.LookupRecord> artLookups = report.artworkLookups() == null ? List.of() : report.artworkLookups();
        if (artLookups.isEmpty()) {
            artPanel.getChildren().add(label(i18n.t("diag.artwork.empty"), "muted"));
        } else {
            long okCount = artLookups.stream().filter(r -> r.result().startsWith("HIT")).count();
            artPanel.getChildren().add(label(i18n.t("diag.artwork.summary", okCount, artLookups.size()), "muted"));
            for (var r : artLookups) {
                String value = "%s · %s · %s · cache=%s · HTTP %d · %s".formatted(
                        r.result(),
                        DiagnosticSanitizer.sanitize(r.source()),
                        DiagnosticSanitizer.sanitize(r.identifier()),
                        r.cacheUsed(),
                        r.httpStatus(),
                        DiagnosticSanitizer.sanitize(r.reason()));
                artPanel.getChildren().add(kv(r.gameName() + " [" + r.kind() + "]", value));
            }
        }
        body.getChildren().add(artPanel);

        // 3.5b Game Launching
        VBox launchPanel = panel(i18n.t("diag.launches.title"));
        List<DiagnosticReport.LaunchInfo> launches = report.launches() == null ? List.of() : report.launches();
        if (launches.isEmpty()) {
            launchPanel.getChildren().add(label(i18n.t("diag.launches.empty"), "muted"));
        } else {
            for (var l : launches) {
                if (launchPanel.getChildren().size() > 1) launchPanel.getChildren().add(new Separator());
                String title = (l.gameName() == null || l.gameName().isBlank() ? l.gameId() : l.gameName())
                        + "  ·  " + i18n.formatTimeWithSeconds(l.timestamp());
                launchPanel.getChildren().add(label(title, "game-title"));
                launchPanel.getChildren().add(kv(i18n.t("diag.launches.platform"), i18n.platformName(l.platform())));
                launchPanel.getChildren().add(kv(i18n.t("diag.launches.gameId"), l.gameId()));
                launchPanel.getChildren().add(kv(i18n.t("diag.launches.method"), l.launchKind() + " · " + l.method()));
                launchPanel.getChildren().add(kv(i18n.t("diag.launches.executable"),
                        l.executableFound() == null || l.executableFound().isBlank()
                                ? "—"
                                : DiagnosticSanitizer.sanitize(l.executableFound())));
                String resultText = l.success()
                        ? i18n.t("diag.launches.result.ok")
                        : i18n.t("diag.launches.result.error",
                                l.errorMessage() == null || l.errorMessage().isBlank() ? "—" : DiagnosticSanitizer.sanitize(l.errorMessage()));
                launchPanel.getChildren().add(kv(i18n.t("diag.launches.result"), resultText));
                if (l.windowsErrorCode() != 0) {
                    launchPanel.getChildren().add(kv(i18n.t("diag.launches.winError"), Integer.toString(l.windowsErrorCode())));
                }
                String monitoredText = l.monitoredProcesses() == null || l.monitoredProcesses().isEmpty()
                        ? i18n.t("diag.launches.noProcess")
                        : String.join("\n", l.monitoredProcesses().stream().map(DiagnosticSanitizer::sanitize).toList());
                launchPanel.getChildren().add(kv(i18n.t("diag.launches.monitoredProcess"), monitoredText));
            }
        }
        body.getChildren().add(launchPanel);

        // 3.6 Database & Storage
        var st = report.storage();
        VBox storagePanel = panel(i18n.t("diag.storage.title"));
        storagePanel.getChildren().addAll(
                kv(i18n.t("diag.storage.location"), DiagnosticSanitizer.sanitize(st.databasePath())),
                kv(i18n.t("diag.storage.dbSize"), i18n.formatBytes(st.databaseSizeBytes())),
                kv(i18n.t("diag.storage.schema"), st.schemaVersion()),
                kv(i18n.t("diag.storage.games"), i18n.formatInt(st.gamesCount())),
                kv(i18n.t("diag.storage.sessions"), i18n.formatInt(st.sessionsCount())),
                kv(i18n.t("diag.storage.cacheSize"), i18n.formatBytes(st.imageCacheBytes())),
                kv(i18n.t("diag.storage.cacheLimit"), i18n.formatInt(st.imageCacheLimitMb()) + " MB"),
                kv(i18n.t("diag.storage.diskFree"), i18n.formatBytes(st.diskFreeBytes())),
                kv(i18n.t("diag.storage.integrity"), integrityText(st.integrityCheckResult()))
        );
        body.getChildren().add(storagePanel);

        // 3.7 Performance
        VBox perfPanel = panel(i18n.t("diag.perf.title"));
        perfHeapUsedLbl = label(i18n.formatBytes(perf.jvmHeapUsedBytes()), "muted");
        perfRamLbl = label(perf.processRamBytes() >= 0 ? i18n.formatBytes(perf.processRamBytes()) : i18n.t("common.unavailable"), "muted");
        perfCpuLbl = label(cpuText(perf.processCpuLoad()), "muted");
        perfThreadsLbl = label(i18n.formatInt(perf.threadCount()), "muted");
        perfUptimeLbl = label(i18n.formatDurationClock(perf.uptimeMillis() / 1000L), "muted");
        committedValue = label(i18n.formatBytes(perf.jvmHeapCommittedBytes()), "muted");
        privateValue = label(memoryText(perf.privateBytes()), "muted");
        perfPanel.getChildren().addAll(
                kvLabel(i18n.t("diag.perf.private"), privateValue),
                kvLabel(i18n.t("diag.perf.committed"), committedValue),
                kvLabel(i18n.t("diag.perf.heapUsed"), perfHeapUsedLbl),
                kv(i18n.t("diag.perf.heapMax"), i18n.formatBytes(perf.jvmHeapMaxBytes())),
                kvLabel(i18n.t("diag.perf.processRam"), perfRamLbl),
                kvLabel(i18n.t("diag.perf.cpu"), perfCpuLbl),
                kvLabel(i18n.t("diag.perf.threads"), perfThreadsLbl),
                kv(i18n.t("diag.perf.detectionTime"), i18n.formatInt(perf.lastDetectionMs()) + " ms"),
                kvLabel(i18n.t("diag.perf.uptime"), perfUptimeLbl)
        );
        body.getChildren().add(perfPanel);

        // 3.8 Logs
        VBox logsPanel = panel(i18n.t("diag.logs.title"));
        logLevelFilter = new ComboBox<>();
        logLevelFilter.getItems().addAll(i18n.t("diag.logs.allLevels"), "INFO", "WARNING", "ERROR", "DEBUG");
        logLevelFilter.getSelectionModel().selectFirst();
        logLevelFilter.setOnAction(e -> refreshLogsArea());

        logSearch = new TextField();
        logSearch.setPromptText(i18n.t("diag.logs.searchPlaceholder"));
        logSearch.textProperty().addListener((o, a, b) -> refreshLogsArea());
        HBox.setHgrow(logSearch, Priority.ALWAYS);

        Button copyLogsBtn = button(i18n.t("diag.logs.copyVisible"), "copy", "quiet", () -> {
            copyToClipboard(logArea.getText());
            statusNotifier.accept(i18n.t("diag.logs.copied"));
        });

        logArea = new TextArea();
        logArea.setEditable(false);
        logArea.setWrapText(false);
        logArea.setPrefRowCount(9);
        logArea.getStyleClass().addAll("mono", "log-box");

        logsPanel.getChildren().addAll(row(8, logLevelFilter, logSearch, copyLogsBtn), logArea);
        body.getChildren().add(logsPanel);
        refreshLogsArea();
    }

    public void refreshLiveMonitoring() {
        if (procPanelContainer == null) return;
        renderProcessMonitoringContent(procPanelContainer, service.liveProcesses(monitorActiveSupplier.get()));
    }

    private void renderProcessMonitoringContent(VBox procPanel, ProcessDiagnostics.Snapshot procs) {

        String saveStatusText;
        String saveStyle = "muted";
        if (procs.lastSaveOk() == null) {
            saveStatusText = i18n.t("diag.processes.savePending");
        } else if (procs.lastSaveOk()) {
            String when = procs.lastSaveAt() == null ? "—" : i18n.formatDateTime(procs.lastSaveAt());
            saveStatusText = i18n.t("diag.processes.saveOk", when);
            saveStyle = "status-text-green";
        } else {
            saveStatusText = i18n.t("diag.processes.saveError", DiagnosticSanitizer.sanitize(procs.lastSaveError()));
            saveStyle = "status-text-red";
        }

        processValue(procPanel, "diag.card.monitor", i18n.t(procs.monitorActive() ? "diag.monitor.active" : "diag.monitor.unavailable"));
        processValue(procPanel, "diag.processes.interval", procs.intervalSeconds() + " " + i18n.t("unit.second.short"));
        processValue(procPanel, "diag.processes.lastPoll", procs.lastPollAt() == null ? "—" : i18n.formatTimeWithSeconds(procs.lastPollAt()));
        processValue(procPanel, "diag.scanMs", i18n.formatDecimal(procs.meanScanMillis(), 2) + " ms");
        processValue(procPanel, "settings.offline", i18n.t(procs.offline() ? "common.yes" : "common.no"));
        processValue(procPanel, "diag.processes.scanned", i18n.formatInt(procs.processesScanned()));
        processValue(procPanel, "diag.processes.recovered", i18n.formatInt(procs.recoveredRestricted()));
        processValue(procPanel, "diag.processes.accessErrors", i18n.formatInt(procs.accessErrors()));
        processValue(procPanel, "diag.processes.saveStatus", saveStatusText, saveStyle);
        processValue(procPanel, "diag.processes.conflicts", procs.conflicts().isEmpty()
                        ? i18n.t("diag.none")
                        : String.join(" | ", procs.conflicts().stream().map(DiagnosticSanitizer::sanitize).toList()));

        List<br.com.gameorbit.Playtime.ProcessInspection> inspections = procs.inspections() == null ? List.of() : procs.inspections();
        if (previousProcesses == null) {
            inspectionTitle.getStyleClass().setAll("label", "game-title");
            gamesTitle.getStyleClass().setAll("label", "game-title");
            Label tftNote = label(i18n.t("diag.artwork.tftNote"), "muted");
            tftNote.setWrapText(true);
            procPanel.getChildren().addAll(new Separator(), inspectionTitle, inspectedRows, gamesTitle, gameRows, tftNote);
        }
        monitorCardValue.setText(i18n.t(procs.monitorActive() ? "diag.monitor.active" : "diag.monitor.unavailable"));
        if (previousProcesses == null || !inspections.equals(previousProcesses.inspections())) {
            inspectionTitle.setText(i18n.t("diag.processes.inspected", inspections.size()));
            inspectedRows.getChildren().clear();
            if (inspections.isEmpty()) {
                inspectedRows.getChildren().add(label(i18n.t("diag.processes.inspectedEmpty"), "muted"));
            } else {
                for (var ins : inspections) {
                    String pathStr = ins.executablePath() == null || ins.executablePath().isBlank()
                            ? i18n.t("diag.processes.pathRestricted", ins.resolutionSource())
                            : DiagnosticSanitizer.sanitize(ins.executablePath()) + " [" + ins.resolutionSource() + "]";
                    String statusBadge = switch (ins.status()) {
                        case "MATCHED" -> i18n.t("diag.processes.statusMatched", ins.associatedGameName());
                        case "CONFLICT" -> i18n.t("diag.processes.statusConflict", ins.associatedGameName());
                        default -> i18n.t("diag.processes.statusIgnored")
                                + (ins.associatedGameName() == null || ins.associatedGameName().isBlank() ? "" : " (" + ins.associatedGameName() + ")");
                    };
                    String style = switch (ins.status()) {
                        case "MATCHED" -> "status-text-green";
                        case "CONFLICT" -> "status-text-yellow";
                        default -> "muted";
                    };
                    String detail = statusBadge + "  ·  " + pathStr
                            + (ins.reason() == null || ins.reason().isBlank() ? "" : "  ·  " + DiagnosticSanitizer.sanitize(ins.reason()));
                    inspectedRows.getChildren().add(kvLabel(ins.processName() + " (PID " + ins.pid() + ")", label(detail, style)));
                }
            }
        }
        if (previousProcesses == null || !procs.monitoredGames().equals(previousProcesses.monitoredGames())) {
            var games = procs.monitoredGames();
            gamesTitle.setText(i18n.t("diag.processes.monitored", games.size()));
            gamesTitle.setManaged(!games.isEmpty());
            gamesTitle.setVisible(!games.isEmpty());
            if (gameRows.getChildren().size() > games.size())
                gameRows.getChildren().remove(games.size(), gameRows.getChildren().size());
            for (int i = 0; i < games.size(); i++) {
                var g = games.get(i);
                if (previousProcesses != null && i < previousProcesses.monitoredGames().size()
                        && g.equals(previousProcesses.monitoredGames().get(i))) continue;
                String procNames = g.matchedExecutables() == null || g.matchedExecutables().isEmpty()
                        ? ""
                        : " · " + String.join(", ", g.matchedExecutables().stream().map(DiagnosticsView::fileNameOnly).toList());
                String pids = g.pids().isEmpty() ? "" : " · PID: " + g.pids();
                String statusStr = g.activeSession() && g.sessionStart() != null
                        ? i18n.t("diag.processes.activeSession", i18n.formatTimeWithSeconds(g.sessionStart()))
                        + " (" + i18n.formatDurationClock(g.activeSessionSeconds()) + ")" + procNames + pids
                        : i18n.t("diag.processes.idle") + pids;
                String rowStyle = g.activeSession() ? "status-text-green" : "muted";
                setGameValue(i,
                        g.name() + " (" + i18n.platformName(g.platform()) + ")",
                        (g.targetExecutable().isBlank() ? "—" : DiagnosticSanitizer.sanitize(g.targetExecutable())) + "  ·  " + statusStr, rowStyle);
            }
        }
        previousProcesses = procs;
    }

    private String integrityText(String value) { return value.isBlank() ? i18n.t("diag.notChecked") : value; }
    private String memoryText(long value) { return value < 0 ? i18n.t("common.unavailable") : i18n.formatBytes(value); }

    private void processValue(VBox panel, String key, String value) { processValue(panel, key, value, "muted"); }
    private void processValue(VBox panel, String key, String value, String style) {
        var row = processValues.computeIfAbsent(key, k -> {
            HBox box = kv(i18n.t(k), "");
            panel.getChildren().add(box);
            return box;
        });
        updateValue(row, value, style);
    }

    private void setGameValue(int i, String key, String value, String style) {
        if (i == gameRows.getChildren().size()) gameRows.getChildren().add(kv(key, ""));
        HBox row = (HBox) gameRows.getChildren().get(i);
        ((Label) row.getChildren().get(0)).setText(key);
        updateValue(row, value, style);
    }

    private static void updateValue(HBox row, String value, String style) {
        Label label = (Label) row.getChildren().get(1);
        if (!value.equals(label.getText())) label.setText(value);
        if (!label.getStyleClass().contains(style)) label.getStyleClass().setAll("label", style);
    }

    private void refreshLivePerformance() {
        if (heapCardValue == null) return;
        var perf = service.measurePerformance();
        heapCardValue.setText(i18n.formatBytes(perf.jvmHeapUsedBytes()));
        ramCardValue.setText(perf.processRamBytes() >= 0 ? i18n.formatBytes(perf.processRamBytes()) : i18n.t("common.unavailable"));
        cpuCardValue.setText(cpuText(perf.processCpuLoad()));
        uptimeCardValue.setText(i18n.formatDurationClock(perf.uptimeMillis() / 1000L));

        if (perfHeapUsedLbl != null) perfHeapUsedLbl.setText(heapCardValue.getText());
        privateValue.setText(memoryText(perf.privateBytes()));
        committedValue.setText(i18n.formatBytes(perf.jvmHeapCommittedBytes()));
        if (perfRamLbl != null) perfRamLbl.setText(ramCardValue.getText());
        if (perfCpuLbl != null) perfCpuLbl.setText(cpuCardValue.getText());
        if (perfThreadsLbl != null) perfThreadsLbl.setText(i18n.formatInt(perf.threadCount()));
        if (perfUptimeLbl != null) perfUptimeLbl.setText(uptimeCardValue.getText());
        followUpCpuSample(perf.processCpuLoad());
    }

    private void refreshLogsArea() {
        if (logArea == null) return;
        AppLogger.Level lvl = switch (logLevelFilter.getSelectionModel().getSelectedIndex()) {
            case 1 -> AppLogger.Level.INFO;
            case 2 -> AppLogger.Level.WARNING;
            case 3 -> AppLogger.Level.ERROR;
            case 4 -> AppLogger.Level.DEBUG;
            default -> null;
        };
        var entries = logger.filter(lvl, logSearch.getText());
        if (entries.isEmpty()) {
            logArea.setText(i18n.t("diag.logs.empty"));
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (var e : entries) {
            sb.append(i18n.formatTimeWithSeconds(e.time())).append("  ")
                    .append(String.format("%-7s", e.level().name())).append("  ")
                    .append("[").append(e.service()).append("] ")
                    .append(e.message());
            if (!e.details().isBlank()) sb.append(" — ").append(e.details());
            sb.append('\n');
        }
        logArea.setText(sb.toString());
    }

    private VBox platformCard(PlatformDiagnostics.PlatformReport p) {
        Region dot = new Region();
        dot.getStyleClass().add("status-dot");
        dot.getStyleClass().add(switch (p.health()) {
            case SUCCESS -> "status-green";
            case WARNING -> "status-yellow";
            case ERROR -> "status-red";
            case INACTIVE -> "status-gray";
        });

        String summary = switch (p.detectorKind()) {
            case NOT_IMPLEMENTED -> i18n.t("diag.platforms.notImplemented");
            case EXPERIMENTAL -> p.launcherFound()
                    ? i18n.plural("diag.platforms.experimental", p.gamesCount(), p.gamesCount())
                    : i18n.t("diag.platforms.notInstalled");
            case IMPLEMENTED -> {
                if (!p.launcherFound()) yield i18n.t("diag.platforms.notInstalled");
                if (p.gamesCount() == 0) yield i18n.t("diag.platforms.noneFound");
                yield p.gamesCount() == 1 ? i18n.t("diag.platforms.detectedOne") : i18n.t("diag.platforms.detectedMany", p.gamesCount());
            }
        };

        Label sub = label(summary, switch (p.health()) {
            case SUCCESS -> "status-text-green";
            case WARNING -> "status-text-yellow";
            case ERROR -> "status-text-red";
            case INACTIVE -> "muted";
        });

        Label chevron = label("›", "muted");
        VBox titleCol = new VBox(2, label(i18n.platformName(p.canonicalName()), "game-title"), sub);
        HBox header = row(12, dot, titleCol, spring(), chevron);
        header.setAlignment(Pos.CENTER_LEFT);
        header.setStyle("-fx-cursor: hand;");
        // Keyboard and screen readers: the header is a button that expands the platform details.
        header.getStyleClass().add("expander");
        header.setFocusTraversable(true);
        header.setAccessibleRole(javafx.scene.AccessibleRole.BUTTON);
        header.setAccessibleText(i18n.platformName(p.canonicalName()) + " · " + summary);
        header.setAccessibleHelp(i18n.t("a11y.expand.help"));

        VBox details = new VBox(6);
        details.setVisible(false);
        details.setManaged(false);
        details.setPadding(new Insets(10, 0, 0, 21));
        details.getChildren().addAll(
                kv(i18n.t("diag.platforms.detectorStatus"), p.detectorKind().name()),
                kv(i18n.t("diag.platforms.launcherFound"), i18n.t(p.launcherFound() ? "diag.yes" : "diag.no")),
                kv(i18n.t("diag.platforms.gamesDetected"), i18n.t(p.gamesDetected() ? "diag.yes" : "diag.no")),
                kv(i18n.t("diag.platforms.gamesCount"), i18n.formatInt(p.gamesCount())),
                kv(i18n.t("diag.platforms.lastCheck"), i18n.formatDateTime(p.checkedAt())),
                kv(i18n.t("diag.platforms.duration"), i18n.formatInt(p.durationMs()) + " ms"),
                kv(i18n.t("diag.platforms.searchedDirs"), listOrNone(p.searchedDirs())),
                kv(i18n.t("diag.platforms.installPaths"), listOrNone(p.installPathsFound())),
                kv(i18n.t("diag.platforms.manifests"), listOrNone(p.manifestFilesFound())),
                kv(i18n.t("diag.platforms.warnings"), listOrNone(p.warnings())),
                kv(i18n.t("diag.platforms.errors"), listOrNone(p.errors()))
        );

        if (p.steamDetails() != null) {
            var s = p.steamDetails();
            details.getChildren().addAll(
                    new Separator(),
                    label(i18n.t("diag.platforms.steam.title"), "game-title"),
                    kv(i18n.t("diag.platforms.steam.roots"), listOrNone(s.mainRoots())),
                    kv(i18n.t("diag.platforms.steam.vdf"), listOrNone(s.vdfFiles())),
                    kv(i18n.t("diag.platforms.steam.libs"), listOrNone(s.libraryFolders())),
                    kv(i18n.t("diag.platforms.steam.acfs"), listOrNone(s.acfFiles())),
                    kv(i18n.t("diag.platforms.steam.appIds"), listOrNone(s.appIds())),
                    kv(i18n.t("diag.platforms.steam.invalid"), listOrNone(s.invalidManifests())),
                    kv(i18n.t("diag.platforms.steam.ignored"), ignoredOrNone(s.ignoredGames()))
            );
        }
        if (p.epicDetails() != null) {
            var e = p.epicDetails();
            details.getChildren().addAll(
                    new Separator(),
                    label(i18n.t("diag.platforms.epic.title"), "game-title"),
                    kv(i18n.t("diag.platforms.epic.dirs"), listOrNone(e.manifestDirs())),
                    kv(i18n.t("diag.platforms.epic.items"), listOrNone(e.itemFiles())),
                    kv(i18n.t("diag.platforms.epic.games"), listOrNone(e.gameNames())),
                    kv(i18n.t("diag.platforms.epic.exes"), listOrNone(e.executables())),
                    kv(i18n.t("diag.platforms.epic.invalid"), listOrNone(e.invalidManifests())),
                    kv(i18n.t("diag.platforms.epic.ignored"), ignoredOrNone(e.ignoredGames()))
            );
        }
        if (p.riotDetails() != null) {
            var r = p.riotDetails();
            details.getChildren().addAll(
                    new Separator(),
                    label(i18n.t("diag.platforms.riot.title"), "game-title"),
                    kv(i18n.t("diag.platforms.riot.client"), r.clientPath().isBlank() ? i18n.t("diag.none") : DiagnosticSanitizer.sanitize(r.clientPath())),
                    kv(i18n.t("diag.platforms.riot.metadata"), listOrNone(r.metadataDirs())),
                    kv(i18n.t("diag.platforms.riot.products"), listOrNone(r.productIds())),
                    kv(i18n.t("diag.platforms.riot.exes"), listOrNone(r.executables())),
                    kv(i18n.t("diag.platforms.riot.ignored"), ignoredOrNone(r.ignoredGames()))
            );
        }
        if (p.loadingBayDetails() != null) {
            var lb = p.loadingBayDetails();
            details.getChildren().addAll(
                    new Separator(),
                    label(i18n.t("diag.platforms.loadingBay.title"), "game-title"),
                    kv(i18n.t("diag.platforms.loadingBay.launcher"), lb.launcherPath().isBlank() ? i18n.t("diag.none") : DiagnosticSanitizer.sanitize(lb.launcherPath())),
                    kv(i18n.t("diag.platforms.loadingBay.dirs"), listOrNone(lb.libraryDirs())),
                    kv(i18n.t("diag.platforms.loadingBay.ids"), listOrNone(lb.gameIds())),
                    kv(i18n.t("diag.platforms.loadingBay.games"), listOrNone(lb.gameNames())),
                    kv(i18n.t("diag.platforms.loadingBay.exes"), listOrNone(lb.executables())),
                    kv(i18n.t("diag.platforms.loadingBay.ignored"), ignoredOrNone(lb.ignoredGames()))
            );
        }
        if (p.xboxDetails() != null) {
            var xb = p.xboxDetails();
            details.getChildren().addAll(
                    new Separator(),
                    label(i18n.t("diag.platforms.xbox.title"), "game-title"),
                    kv(i18n.t("diag.platforms.xbox.packages"), listOrNone(xb.packagesFound())),
                    kv(i18n.t("diag.platforms.xbox.appIds"), listOrNone(xb.appIds())),
                    kv(i18n.t("diag.platforms.xbox.exes"), listOrNone(xb.executables())),
                    kv(i18n.t("diag.platforms.xbox.ignored"), ignoredOrNone(xb.ignoredApps()))
            );
        }

        VBox card = new VBox(header, details);
        card.getStyleClass().add("panel");
        Runnable toggle = () -> {
            boolean show = !details.isVisible();
            details.setVisible(show);
            details.setManaged(show);
            chevron.setText(show ? "⌄" : "›");
        };
        header.setOnMouseClicked(e -> toggle.run());
        header.setOnKeyPressed(e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ENTER || e.getCode() == javafx.scene.input.KeyCode.SPACE) {
                toggle.run();
                e.consume();
            }
        });
        return card;
    }

    private void openPreview(boolean copyMode) {
        DiagnosticReport report = service.snapshot(monitorActiveSupplier.get(), lastScanSupplier.get());
        Collection<String> secrets = secretsSupplier.get();

        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle(i18n.t("diag.preview.title"));
        var pane = dialog.getDialogPane();
        if (getScene() != null) pane.getStylesheets().setAll(getScene().getStylesheets());
        if (getParent() != null && getParent().getStyleClass().contains("light")) pane.getStyleClass().add("light");

        ComboBox<String> format = new ComboBox<>();
        format.getItems().addAll("TXT", "JSON");
        format.setValue("TXT");

        TextArea preview = new TextArea(report.toSanitizedText(i18n, secrets));
        preview.setEditable(false);
        preview.getStyleClass().add("mono");
        preview.setPrefWidth(680);
        preview.setPrefHeight(380);

        format.setOnAction(e -> preview.setText("JSON".equals(format.getValue())
                ? report.toSanitizedJson(secrets)
                : report.toSanitizedText(i18n, secrets)));

        Label note = label(i18n.t("diag.preview.note"), "muted");
        note.setWrapText(true);
        VBox box = new VBox(10, note, row(8, label(i18n.t("diag.preview.format"), "setting-name"), format), preview);
        pane.setContent(box);

        ButtonType primary = new ButtonType(
                i18n.t(copyMode ? "diag.preview.copy" : "diag.preview.save"),
                ButtonBar.ButtonData.OK_DONE
        );
        pane.getButtonTypes().setAll(ButtonType.CANCEL, primary);

        if (dialog.showAndWait().orElse(ButtonType.CANCEL) == primary) {
            if (copyMode) {
                copyToClipboard(preview.getText());
                statusNotifier.accept(i18n.t("diag.reportCopied"));
            } else {
                boolean json = "JSON".equals(format.getValue());
                FileChooser fc = new FileChooser();
                fc.setTitle(i18n.t("diag.btn.exportReport"));
                fc.setInitialFileName(json ? "gameorbit-diagnostics.json" : "gameorbit-diagnostics.txt");
                fc.getExtensionFilters().add(new FileChooser.ExtensionFilter(
                        json ? "JSON" : "Text", json ? "*.json" : "*.txt"));
                File dest = fc.showSaveDialog(owner);
                if (dest != null) {
                    try {
                        Files.writeString(dest.toPath(), preview.getText(), StandardCharsets.UTF_8);
                        statusNotifier.accept(i18n.t("diag.reportSaved", dest.getName()));
                    } catch (Exception ex) {
                        statusNotifier.accept(i18n.t("status.error", i18n.describe(ex)));
                    }
                }
            }
        }
    }

    private void openLogsFolder() {
        try {
            Files.createDirectories(logger.logsDirectory());
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(logger.logsDirectory().toFile());
            }
        } catch (Exception ex) {
            statusNotifier.accept(i18n.t("status.error", i18n.describe(ex)));
        }
    }

    private static void copyToClipboard(String text) {
        ClipboardContent content = new ClipboardContent();
        content.putString(text == null ? "" : text);
        Clipboard.getSystemClipboard().setContent(content);
    }

    private String listOrNone(List<String> items) {
        return items == null || items.isEmpty() ? i18n.t("diag.none") : String.join("\n", items);
    }

    private String ignoredOrNone(List<PlatformDiagnostics.IgnoredEntry> items) {
        if (items == null || items.isEmpty()) return i18n.t("diag.none");
        StringJoiner j = new StringJoiner("\n");
        for (var item : items) j.add(item.name() + " — " + item.reason());
        return j.toString();
    }

    private static String fileNameOnly(String path) {
        if (path == null || path.isBlank()) return "";
        String norm = path.replace('\\', '/');
        int idx = norm.lastIndexOf('/');
        return idx >= 0 ? norm.substring(idx + 1) : norm;
    }

    private static Node summaryMetric(String title, String iconName, Label value) {
        HBox top = row(6, icon(iconName), label(title, "muted"));
        VBox box = new VBox(6, top, value);
        box.getStyleClass().add("metric");
        box.setMinWidth(185);
        return box;
    }

    private static VBox panel(String title) {
        VBox box = new VBox(10, label(title, "section-title"));
        box.getStyleClass().add("panel");
        return box;
    }

    private static HBox kv(String key, String value) {
        return kvLabel(key, label(value, "muted"));
    }

    private static HBox kvLabel(String key, Label val) {
        Label k = label(key, "setting-name");
        k.setMinWidth(210);
        val.setWrapText(true);
        HBox.setHgrow(val, Priority.ALWAYS);
        HBox row = new HBox(12, k, val);
        row.setAlignment(Pos.TOP_LEFT);
        return row;
    }
}
