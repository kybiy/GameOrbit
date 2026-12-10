package br.com.gameorbit;

import br.com.gameorbit.service.i18n.LanguagePreference;
import br.com.gameorbit.service.update.AppVersion;
import br.com.gameorbit.service.update.UpdateChannel;
import br.com.gameorbit.ui.UpdateDialog;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.util.StringConverter;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import static br.com.gameorbit.ui.Ui.*;

final class SettingsView {
    private SettingsView() {}

    static Node build(MainWindow app) {
        VBox page = new VBox(17, label(app.i18n.t("settings.title"), "page-title"));
        page.getStyleClass().add("page");

        VBox look = panel(app.i18n.t("settings.appearance"));

        ComboBox<LanguagePreference> language = new ComboBox<>();
        language.getItems().addAll(LanguagePreference.SYSTEM, LanguagePreference.PT_BR, LanguagePreference.EN_US);
        language.setValue(app.i18n.preference());
        language.setConverter(new StringConverter<>() {
            @Override
            public String toString(LanguagePreference pref) {
                if (pref == null) return "";
                return switch (pref) {
                    case SYSTEM -> app.i18n.t("settings.language.system");
                    case PT_BR -> app.i18n.t("settings.language.ptBR");
                    case EN_US -> app.i18n.t("settings.language.enUS");
                };
            }

            @Override
            public LanguagePreference fromString(String s) {
                return LanguagePreference.SYSTEM;
            }
        });
        language.setOnAction(e -> {
            LanguagePreference chosen = language.getValue();
            if (chosen != null && chosen != app.i18n.preference()) {
                app.applyLanguage(chosen);
            }
        });

        var accent = new ComboBox<String>();
        var colors = List.of("#929cff", "#63b7aa", "#da98c1");
        accent.getItems().addAll(
                app.i18n.t("settings.accent.lavender"),
                app.i18n.t("settings.accent.mint"),
                app.i18n.t("settings.accent.pink")
        );
        accent.getSelectionModel().select(Math.max(0, colors.indexOf(app.library.setting("accent", colors.getFirst()))));
        accent.setOnAction(e -> {
            app.prefer("accent", colors.get(accent.getSelectionModel().getSelectedIndex()));
            app.applyTheme();
        });

        ComboBox<String> size = new ComboBox<>();
        size.getItems().addAll(
                app.i18n.t("settings.coverSize.small"),
                app.i18n.t("settings.coverSize.medium"),
                app.i18n.t("settings.coverSize.large")
        );
        var widths = List.of("134", "176", "222");
        size.getSelectionModel().select(Math.max(0, widths.indexOf(app.library.setting("coverSize", "176"))));
        var preview = new br.com.gameorbit.ui.Poster(1);
        Runnable resizePreview = () -> {
            double w = Integer.parseInt(widths.get(size.getSelectionModel().getSelectedIndex())) * 0.26;
            preview.setMinSize(w, w * 1.5);
            preview.setMaxSize(w, w * 1.5);
        };
        resizePreview.run();
        size.setOnAction(e -> {
            app.prefer("coverSize", widths.get(size.getSelectionModel().getSelectedIndex()));
            resizePreview.run();
        });

        look.getChildren().addAll(
                line(app.i18n.t("settings.language"), language),
                line(app.i18n.t("settings.lightTheme"), toggle(app, "light", false, app::applyTheme)),
                line(app.i18n.t("settings.accent"), accent),
                line(app.i18n.t("settings.coverSize"), row(10, preview, size)),
                line(app.i18n.t("settings.animations"), toggle(app, "animations", true, () -> {})),
                line(app.i18n.t("settings.compactMenu"), toggle(app, "compact", false, app::sidebar))
        );

        VBox library = panel(app.i18n.t("settings.library"));
        CheckBox tray = toggle(app, "tray", true, () -> {});
        tray.setDisable(!app.tray.available());
        VBox customDirsBox = new VBox(6);
        Runnable rebuildCustomDirs = () -> {
            customDirsBox.getChildren().clear();
            String raw = app.library.setting("customSearchDirs", "");
            List<String> current = new ArrayList<>();
            for (String line : raw.split("\\R")) {
                if (!line.isBlank()) current.add(line.strip());
            }
            if (current.isEmpty()) {
                customDirsBox.getChildren().add(label(app.i18n.t("settings.customDirs.empty"), "muted"));
            } else {
                for (String dirPath : current) {
                    Label pathLbl = label(dirPath, "muted");
                    pathLbl.setWrapText(true);
                    HBox.setHgrow(pathLbl, Priority.ALWAYS);
                    Button removeBtn = button(app.i18n.t("settings.customDirs.remove"), null, "quiet", () -> {
                        List<String> next = current.stream().filter(d -> !d.equalsIgnoreCase(dirPath)).toList();
                        app.prefer("customSearchDirs", String.join("\n", next));
                        app.navigate(Page.SETTINGS);
                    });
                    customDirsBox.getChildren().add(row(8, pathLbl, removeBtn));
                }
            }
        };
        rebuildCustomDirs.run();
        Button addDirBtn = button(app.i18n.t("settings.customDirs.add"), "folder", "quiet", () -> {
            DirectoryChooser dc = new DirectoryChooser();
            dc.setTitle(app.i18n.t("settings.customDirs.chooseTitle"));
            File chosen = dc.showDialog(app.stage);
            if (chosen != null && chosen.isDirectory()) {
                String normalized = chosen.toPath().toAbsolutePath().normalize().toString();
                String raw = app.library.setting("customSearchDirs", "");
                Set<String> updated = new LinkedHashSet<>();
                for (String line : raw.split("\\R")) {
                    if (!line.isBlank()) updated.add(line.strip());
                }
                if (updated.add(normalized)) {
                    app.prefer("customSearchDirs", String.join("\n", updated));
                    rebuildCustomDirs.run();
                    app.scan();
                }
            }
        });
        library.getChildren().addAll(
                line(app.i18n.t("settings.offline"),toggle(app,"offline",false,()->{NetworkPolicy.offline(app.flag("offline",false));app.art.retry();})),
                line(app.i18n.t("settings.scanOnStart"), toggle(app, "scanOnStart", true, () -> {})),
                line(app.i18n.t("settings.tray"), tray),
                line(app.i18n.t("settings.steamArtwork"), button(app.i18n.t("settings.retryArtwork"), "refresh", "quiet", () -> {
                    app.art.retry();
                    app.shelfArtworkChanged();
                    app.message(app.i18n.t("settings.artworkRetried"));
                })),
                line(app.i18n.t("settings.customDirs"), addDirBtn),
                customDirsBox,
                localDetection(app)
        );

        VBox updates = panel(app.i18n.t("update.section"));
        ComboBox<UpdateChannel> channel = new ComboBox<>();
        channel.getItems().addAll(UpdateChannel.STABLE, UpdateChannel.EXPERIMENTAL);
        channel.setValue(app.updateChannel());
        channel.setConverter(new StringConverter<>() {
            @Override
            public String toString(UpdateChannel ch) {
                if (ch == null) return "";
                return app.i18n.t(ch == UpdateChannel.STABLE ? "update.channel.stable" : "update.channel.experimental");
            }

            @Override
            public UpdateChannel fromString(String s) {
                return UpdateChannel.EXPERIMENTAL;
            }
        });
        channel.setOnAction(e -> {
            if (channel.getValue() != null) app.prefer("update.channel", channel.getValue().code());
        });

        Instant lastCheck = app.lastUpdateCheckInstant();
        Label lastCheckValue = label(lastCheck == null ? app.i18n.t("update.lastCheck.never") : app.i18n.formatDateTime(lastCheck), "muted");
        Button checkNowBtn = button(app.i18n.t("update.checkNow"), "update", "quiet", null);
        checkNowBtn.setOnAction(e -> {
            checkNowBtn.setDisable(true);
            checkNowBtn.setText(app.i18n.t("update.checking"));
            app.checkUpdatesAsync(true, res -> {
                checkNowBtn.setDisable(false);
                checkNowBtn.setText(app.i18n.t("update.checkNow"));
                Instant refreshed = app.lastUpdateCheckInstant();
                lastCheckValue.setText(refreshed == null ? app.i18n.t("update.lastCheck.never") : app.i18n.formatDateTime(refreshed));
            });
        });
        Button restoreIgnored = button(app.i18n.t("update.restoreIgnored"), null, "quiet", app::restoreIgnoredUpdates);

        updates.getChildren().addAll(
                line(app.i18n.t("update.auto"), toggle(app, "update.auto", true, () -> {})),
                line(app.i18n.t("update.channel"), channel),
                line(app.i18n.t("update.lastCheck"), lastCheckValue),
                new FlowPane(8, 8, checkNowBtn, restoreIgnored)
        );

        VBox data = panel(app.i18n.t("settings.localData"));
        ComboBox<Integer> limit = new ComboBox<>();
        limit.getItems().addAll(64, 128, 256, 512);
        limit.setValue(Integer.valueOf(app.library.setting("cacheMb", "256")));
        limit.setOnAction(e -> {
            app.prefer("cacheMb", limit.getValue().toString());
            app.art.limit(limit.getValue());
        });
        data.getChildren().addAll(
                line(app.i18n.t("settings.cacheLimit"), limit),
                button(app.i18n.t("settings.clearCache"), null, "quiet", () -> app.work(() -> {
                    app.art.trim(0);
                    javafx.application.Platform.runLater(() -> {
                        app.art.retry();
                        app.message(app.i18n.t("settings.cacheCleared"));
                    });
                }))
        );
        FlowPane exports = new FlowPane(8, 8,
                button(app.i18n.t("settings.backupDb"), "folder", "quiet", () -> export(app, "db")),
                button(app.i18n.t("settings.exportGames"), null, "quiet", () -> export(app, "games")),
                button(app.i18n.t("settings.exportHistory"), null, "quiet", () -> export(app, "sessions"))
        );
        exports.getChildren().add(button(app.i18n.t("settings.restore"),"folder","quiet",()->{
            FileChooser chooser=new FileChooser();var source=chooser.showOpenDialog(app.stage);if(source==null)return;
            if(!app.actions.confirm(br.com.gameorbit.ui.GameOrbitDialog.Kind.WARNING,"warning",app.i18n.t("settings.restore"),app.i18n.t("settings.restoreConfirm"),app.i18n.t("settings.restore.confirmAction"),false))return;
            app.work(()->{var safety=app.tracker.restore(source.toPath());javafx.application.Platform.runLater(()->{
                NetworkPolicy.offline(app.flag("offline",false));app.art.retry();app.applyTheme();app.navigate(Page.ALL_GAMES);app.message(safety.toString());
            });});
        }));
        data.getChildren().add(exports);

        VBox catalog = panel(app.i18n.t("settings.steamGridDb"));
        PasswordField key = new PasswordField();
        key.setPromptText(app.i18n.t("settings.steamGridDb.prompt"));
        key.setText(app.library.setting("gridDbKey", ""));
        HBox.setHgrow(key, Priority.ALWAYS);
        Label note = label(app.i18n.t("settings.steamGridDb.note"), "muted");
        note.setWrapText(true);
        Label connStatus = label("", "muted");
        connStatus.setWrapText(true);
        Button saveKeyBtn = button(app.i18n.t("settings.steamGridDb.save"), null, "quiet", () -> {
            String cleaned = GridDb.cleanKey(key.getText());
            key.setText(cleaned);
            app.prefer("gridDbKey", cleaned);
            app.art.retry();
            app.shelfArtworkChanged();
            if (!cleaned.isBlank()) {
                app.actions.fetchMissingCovers();
            } else {
                app.message(app.i18n.t("settings.steamGridDb.saved"));
            }
        });
        Button testConnBtn = button(app.i18n.t("settings.steamGridDb.test"), "update", "quiet", null);
        testConnBtn.setOnAction(e -> {
            testConnBtn.setDisable(true);
            connStatus.getStyleClass().setAll("label", "muted");
            connStatus.setText(app.i18n.t("settings.steamGridDb.testing"));
            String rawKey = key.getText();
            app.work(() -> {
                GridDb.ConnectionResult res = new GridDb(rawKey).testConnection();
                javafx.application.Platform.runLater(() -> {
                    testConnBtn.setDisable(false);
                    String statusKey = switch (res.status()) {
                        case SUCCESS -> "settings.steamGridDb.status.success";
                        case INVALID_KEY -> "settings.steamGridDb.status.invalid";
                        case NOT_CONFIGURED -> "settings.steamGridDb.status.notConfigured";
                        case RATE_LIMITED -> "settings.steamGridDb.status.rateLimited";
                        case OFFLINE -> "settings.steamGridDb.status.offline";
                        case CONNECTION_ERROR -> "settings.steamGridDb.status.connError";
                    };
                    String styleClass = switch (res.status()) {
                        case SUCCESS -> "status-text-green";
                        case RATE_LIMITED, OFFLINE, NOT_CONFIGURED -> "status-text-yellow";
                        case INVALID_KEY, CONNECTION_ERROR -> "status-text-red";
                    };
                    String text = app.i18n.t(statusKey);
                    connStatus.getStyleClass().setAll("label", styleClass);
                    connStatus.setText(text);
                    if (res.status() == GridDb.ConnectionStatus.SUCCESS) {
                        app.statusManager.showSuccess(() -> text);
                    } else if (res.status() == GridDb.ConnectionStatus.INVALID_KEY
                            || res.status() == GridDb.ConnectionStatus.CONNECTION_ERROR) {
                        app.statusManager.showError(() -> text);
                    } else {
                        app.statusManager.showWarning(() -> text);
                    }
                });
            });
        });
        catalog.getChildren().addAll(
                note,
                row(8, key, testConnBtn, saveKeyBtn),
                connStatus
        );

        page.getChildren().addAll(look, startupPanel(app), library, directLaunchPanel(app), updates, catalog, data, backupsPanel(app), button(app.i18n.t("settings.exit"), null, "quiet", app::exit));
        return scroll(page);
    }

    /**
     * Automatic backups next to the database ({@link Backups}): counts, space and a confirmed
     * cleanup that only removes pre-restore copies beyond the most recent ones.
     */
    static VBox backupsPanel(MainWindow app) {
        VBox box = panel(app.i18n.t("settings.backups"));
        box.setId("backups-panel");
        Label policy = label(app.i18n.t("settings.backups.policy", Backups.KEEP_ROUTINE), "muted");
        policy.setWrapText(true);
        Label routine = label(app.i18n.t("settings.backups.loading"), "");
        routine.setId("backups-routine");
        routine.setWrapText(true);
        Label kept = label("", "muted");
        kept.setId("backups-kept");
        kept.setWrapText(true);
        var last = new java.util.concurrent.atomic.AtomicReference<Backups.Summary>();
        Button clean = button(app.i18n.t("settings.backups.clean"), null, "quiet", () -> {});
        clean.setId("backups-clean");
        clean.setDisable(true);
        Runnable refresh = () -> app.work(() -> {
            Backups.Summary s = app.library.backups();
            javafx.application.Platform.runLater(() -> {
                last.set(s);
                routine.setText(app.i18n.t("settings.backups.routine", s.count(Backups.Kind.ROUTINE),
                        app.i18n.formatBytes(s.bytes(Backups.Kind.ROUTINE))));
                int critical = s.count(Backups.Kind.MIGRATION) + s.count(Backups.Kind.RECOVERY);
                long criticalBytes = s.bytes(Backups.Kind.MIGRATION) + s.bytes(Backups.Kind.RECOVERY);
                int other = s.count(Backups.Kind.OTHER);
                kept.setText(app.i18n.t("settings.backups.kept",
                        app.i18n.plural("settings.backups.keptCritical", critical, critical, app.i18n.formatBytes(criticalBytes)),
                        app.i18n.plural("settings.backups.keptOther", other, other, app.i18n.formatBytes(s.bytes(Backups.Kind.OTHER)))));
                clean.setDisable(s.removable().isEmpty());
            });
        });
        clean.setOnAction(e -> {
            Backups.Summary s = last.get();
            if (s == null || s.removable().isEmpty()) return;
            if (!app.actions.confirm(br.com.gameorbit.ui.GameOrbitDialog.Kind.WARNING, "warning",
                    app.i18n.t("settings.backups.clean"),
                    app.i18n.plural("settings.backups.cleanConfirm", s.removable().size(), s.removable().size(), app.i18n.formatBytes(s.removableBytes()), Backups.KEEP_ROUTINE),
                    app.i18n.t("settings.backups.cleanAction"), false)) return;
            clean.setDisable(true);
            app.work(() -> {
                Backups.Cleanup r = app.library.pruneBackups();
                javafx.application.Platform.runLater(() -> app.message(r.failed() == 0
                        ? app.i18n.plural("settings.backups.cleaned", r.removed(), r.removed(), app.i18n.formatBytes(r.bytes()))
                        : app.i18n.t("settings.backups.cleanedPartial",
                                app.i18n.plural("settings.backups.cleanedPartial.removed", r.removed(), r.removed()),
                                app.i18n.plural("settings.backups.cleanedPartial.failed", r.failed(), r.failed()))));
                refresh.run();
            });
        });
        refresh.run();
        box.getChildren().addAll(policy, routine, kept, clean);
        return box;
    }

    private static void export(MainWindow app, String type) {
        FileChooser fc = new FileChooser();
        boolean db = type.equals("db");
        fc.setTitle(app.i18n.t("settings.saveCopyTitle"));
        fc.setInitialFileName(db ? "gameorbit-backup.db" : "gameorbit-" + type + ".csv");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter(
                app.i18n.t(db ? "settings.filter.sqlite" : "settings.filter.csv"),
                db ? "*.db" : "*.csv"
        ));
        File dest = fc.showSaveDialog(app.stage);
        if (dest == null) return;
        app.work(() -> {
            if (db) {
                app.library.backup(dest.toPath());
            } else {
                try (var out = Files.newBufferedWriter(dest.toPath(), StandardCharsets.UTF_8)) {
                    if (type.equals("games")) {
                        out.write(app.i18n.t("settings.csv.gamesHeader"));
                        out.newLine();
                        for (Game g : app.library.snapshot())
                            csv(out, g.id(), g.name(), g.platform(), g.installed(), g.favorite(), g.seconds());
                    } else {
                        out.write(app.i18n.t("settings.csv.sessionsHeader"));
                        out.newLine();
                        for (Session s : app.library.history(null))
                            csv(out, s.gameId(), Instant.ofEpochSecond(s.start()), Instant.ofEpochSecond(s.end()), s.seconds());
                    }
                }
            }
            javafx.application.Platform.runLater(() -> app.message(app.i18n.t("settings.copySaved", dest)));
        });
    }

    private static void csv(BufferedWriter out, Object... fields) throws IOException {
        StringJoiner line = new StringJoiner(",");
        for (Object f : fields) line.add("\"" + f.toString().replace("\"", "\"\"") + "\"");
        out.write(line.toString());
        out.newLine();
    }

    static Node about(MainWindow app) {
        VBox page = new VBox(18, label(app.i18n.t("about.title"), "page-title"));
        page.getStyleClass().add("page");

        VBox card = panel(app.i18n.t("app.name"));
        Label slogan = label(app.i18n.t("app.slogan"), "accent-text");
        Label summary = label(app.i18n.t("about.summary"), "muted");
        summary.setWrapText(true);
        Button checkBtn = button(app.i18n.t("about.checkUpdates"), "update", "primary", null);
        checkBtn.setOnAction(e -> {
            checkBtn.setDisable(true);
            checkBtn.setText(app.i18n.t("update.checking"));
            app.checkUpdatesAsync(true, res -> {
                checkBtn.setDisable(false);
                checkBtn.setText(app.i18n.t("about.checkUpdates"));
            });
        });
        FlowPane updateActions = new FlowPane(8, 8, checkBtn);
        if (app.availableUpdate() != null) {
            updateActions.getChildren().add(button(
                    app.i18n.t("about.openUpdate", app.availableUpdate().tagName()),
                    "external", "quiet", () -> app.showUpdateDialog(app.availableUpdate())
            ));
        }
        card.getChildren().addAll(slogan, summary, label(app.i18n.t("about.tech", AppVersion.CURRENT), "muted"), updateActions);
        page.getChildren().add(card);

        VBox support = panel(app.i18n.t("about.detection"));
        Label note = label(app.i18n.t("about.detection.note"), "muted");
        note.setWrapText(true);
        support.getChildren().add(note);
        page.getChildren().add(support);

        VBox links = panel(app.i18n.t("about.links"));
        FlowPane linkButtons = new FlowPane(8, 8,
                button(app.i18n.t("about.link.releases"), "external", "quiet", () -> UpdateDialog.openUrl(AppVersion.REPO_RELEASES_WEB)),
                button(app.i18n.t("about.link.privacy"), "external", "quiet", () -> UpdateDialog.openUrl(AppVersion.REPO_PRIVACY_URL)),
                button(app.i18n.t("about.link.signing"), "external", "quiet", () -> UpdateDialog.openUrl(AppVersion.REPO_CODE_SIGNING_URL))
        );
        links.getChildren().add(linkButtons);
        page.getChildren().add(links);
        return scroll(page);
    }

    private static Node scroll(VBox page) {
        var s = new ScrollPane(page);
        s.setFitToWidth(true);
        s.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        return s;
    }

    /** Local game detection: mode and the review dialog (the scan runs only when asked). */
    private static javafx.scene.Node localDetection(MainWindow app) {
        ComboBox<br.com.gameorbit.localgames.LocalGameService.Mode> mode = new ComboBox<>();
        mode.getItems().addAll(br.com.gameorbit.localgames.LocalGameService.Mode.values());
        mode.setValue(br.com.gameorbit.localgames.LocalGameService.Mode.parse(app.library.setting(br.com.gameorbit.localgames.LocalGameService.MODE_SETTING, "review")));
        mode.setConverter(new StringConverter<>() {
            @Override public String toString(br.com.gameorbit.localgames.LocalGameService.Mode m) {
                if (m == null) return "";
                return switch (m) {
                    case OFF -> app.i18n.t("local.detect.mode.off");
                    case REVIEW -> app.i18n.t("local.detect.mode.review");
                    case AUTO_HIGH -> app.i18n.t("local.detect.mode.auto");
                };
            }

            @Override public br.com.gameorbit.localgames.LocalGameService.Mode fromString(String s) {
                return br.com.gameorbit.localgames.LocalGameService.Mode.REVIEW;
            }
        });
        mode.setOnAction(e -> {
            if (mode.getValue() != null) app.prefer(br.com.gameorbit.localgames.LocalGameService.MODE_SETTING, mode.getValue().code());
        });
        mode.setTooltip(new Tooltip(app.i18n.t("local.detect.setting.tip")));
        mode.setAccessibleText(app.i18n.t("local.detect.setting"));
        Button open = button(app.i18n.t("local.detect.open"), "search", "quiet", () -> new LocalGamesDialog(app, app.localGames()).show());
        return line(app.i18n.t("local.detect.setting"), new HBox(8, mode, open));
    }

    private static HBox line(String name, Node control) {
        Label l = label(name, "setting-name");
        l.setMinWidth(Region.USE_PREF_SIZE);
        l.setLabelFor(control);
        // Screen readers announce the visible setting name, not the internal preference key.
        if (control instanceof CheckBox c) c.setAccessibleText(name);
        return row(12, l, spring(), control);
    }

    /**
     * "Startup": start with Windows (the real HKCU Run value, read every time the page opens) and
     * start minimized to the tray (a preference used only by automatic starts). Both off by default.
     */
    static VBox startupPanel(MainWindow app) {
        VBox box = panel(app.i18n.t("settings.startup"));
        StartupRegistration registration = app.startup;
        CheckBox withWindows = new CheckBox();
        withWindows.setId("startup-with-windows");
        Label note = label("", "muted");
        note.setWrapText(true);
        note.managedProperty().bind(note.visibleProperty());
        Runnable refresh = () -> {
            StartupRegistration.State state = registration.state();
            // Checked only when Windows will really start GameOrbit (an entry turned off in Task Manager shows unchecked).
            withWindows.setSelected(state == StartupRegistration.State.ENABLED || state == StartupRegistration.State.ENABLED_UNVERIFIED);
            // Another existing copy (installed or portable) keeps its entry; it is turned off there first.
            withWindows.setDisable(state == StartupRegistration.State.UNSUPPORTED || state == StartupRegistration.State.OTHER_COPY);
            String text = switch (state) {
                case UNSUPPORTED -> app.i18n.t("settings.startup.unsupported");
                case DISABLED_BY_WINDOWS -> app.i18n.t("settings.startup.disabledByWindows");
                case ENABLED_UNVERIFIED -> app.i18n.t("settings.startup.approvalUnknown");
                case OTHER_COPY -> app.i18n.t("settings.startup.otherCopy",
                        registration.registeredExecutable().map(Path::toString).orElse("—"));
                case STALE -> app.i18n.t("settings.startup.stale");
                case ERROR -> app.i18n.t("settings.startup.readError");
                case ENABLED, DISABLED -> "";
            };
            note.setText(text);
            note.setVisible(!text.isEmpty());
        };
        refresh.run();
        withWindows.setOnAction(e -> {
            boolean wanted = withWindows.isSelected();
            try {
                if (wanted) registration.enable();
                else registration.disable();
                app.logger.info("Startup", "Start with Windows " + (wanted ? "enabled" : "disabled"));
            } catch (IOException | RuntimeException ex) {
                app.logger.warn("Startup", "Start with Windows could not be changed: " + ex.getMessage());
                app.message(app.i18n.t("settings.startup.writeError"));
            }
            refresh.run();
        });
        CheckBox minimized = toggle(app, "startup.minimized", false, () -> {});
        minimized.setId("startup-minimized");
        Label hint = label(app.i18n.t("settings.startup.minimizedHint"), "muted");
        hint.setWrapText(true);
        box.getChildren().addAll(
                line(app.i18n.t("settings.startup.withWindows"), withWindows),
                note,
                line(app.i18n.t("settings.startup.minimized"), minimized),
                hint
        );
        return box;
    }

    /**
     * "Direct game launch" (experimental, off by default): Minecraft only. Turning it on adds one CEF
     * option to the official launcher's settings (kept backed up) and asks before doing it; turning
     * it off removes only that option. No option exists for other launchers.
     */
    static VBox directLaunchPanel(MainWindow app) {
        VBox box = panel(app.i18n.t("settings.directLaunch"));
        box.setId("direct-launch-panel");
        app.finishDirectLaunchCleanup();
        var settings = app.minecraftLauncherSettings;
        CheckBox minecraft = new CheckBox();
        minecraft.setId("direct-launch-minecraft");
        boolean supported = com.sun.jna.Platform.isWindows() && settings != null && settings.available();
        minecraft.setSelected(supported && app.flag(MainWindow.DIRECT_LAUNCH_MINECRAFT, false));
        minecraft.setDisable(!supported && !minecraft.isSelected());
        Label note = label(app.i18n.t("settings.directLaunch.unavailable"), "muted");
        note.setWrapText(true);
        note.managedProperty().bind(note.visibleProperty());
        note.setVisible(!supported);
        minecraft.setOnAction(e -> {
            boolean wanted = minecraft.isSelected();
            if (wanted && !app.actions.confirm(br.com.gameorbit.ui.GameOrbitDialog.Kind.WARNING, "warning",
                    app.i18n.t("settings.directLaunch.minecraft"), app.i18n.t("settings.directLaunch.confirm"),
                    app.i18n.t("settings.directLaunch.confirmAction"), false)) {
                minecraft.setSelected(false);
                return;
            }
            try {
                if (wanted) {
                    // An open launcher writes its in-memory options back when it closes: an edit now would be lost.
                    settings.enable();
                    app.prefer(MainWindow.DIRECT_LAUNCH_MINECRAFT, "true");
                    app.prefer(MainWindow.DIRECT_LAUNCH_CLEANUP, "false");
                    app.logger.info("DirectLaunch", "Minecraft direct launch enabled (option owner " + settings.owner() + ")");
                    app.message(app.i18n.t("settings.directLaunch.reopen"));
                } else {
                    String key;
                    try {
                        var removal = settings.disable();
                        app.prefer(MainWindow.DIRECT_LAUNCH_MINECRAFT, "false");
                        app.prefer(MainWindow.DIRECT_LAUNCH_CLEANUP, "false");
                        app.logger.info("DirectLaunch", "Minecraft direct launch disabled: " + removal);
                        key = switch (removal) {
                            case KEPT_PREEXISTING -> "settings.directLaunch.keptPreexisting";
                            case KEPT_UNKNOWN_OWNER -> "settings.directLaunch.keptUnknown";
                            default -> "settings.directLaunch.removed";
                        };
                    } catch (br.com.gameorbit.directlaunch.MinecraftLauncherSettings.LauncherOpenException open) {
                        // Finished after the launcher closes (finishDirectLaunchCleanup).
                        app.prefer(MainWindow.DIRECT_LAUNCH_MINECRAFT, "false");
                        app.prefer(MainWindow.DIRECT_LAUNCH_CLEANUP, "true");
                        app.logger.info("DirectLaunch", "Minecraft direct launch disabled; option removal pending (launcher open)");
                        key = "settings.directLaunch.closeLauncher";
                    }
                    app.message(app.i18n.t(key));
                }
            } catch (br.com.gameorbit.directlaunch.MinecraftLauncherSettings.LauncherOpenException ex) {
                minecraft.setSelected(false);
                app.message(app.i18n.t("settings.directLaunch.launcherOpen"));
            } catch (IOException | RuntimeException ex) {
                app.logger.warn("DirectLaunch", "Launcher settings not changed: " + ex.getClass().getSimpleName());
                minecraft.setSelected(!wanted);
                app.message(app.i18n.t("settings.directLaunch.writeError"));
            }
        });
        Label hint = label(app.i18n.t("settings.directLaunch.minecraftHint"), "muted");
        hint.setWrapText(true);
        Label uninstall = label(app.i18n.t("settings.directLaunch.uninstallNote"), "muted");
        uninstall.setId("direct-launch-uninstall-note");
        uninstall.setWrapText(true);
        box.getChildren().addAll(line(app.i18n.t("settings.directLaunch.minecraft"), minecraft), hint, uninstall, note);
        return box;
    }

    private static VBox panel(String title) {
        VBox v = new VBox(14, label(title, "section-title"));
        v.getStyleClass().add("panel");
        return v;
    }

    private static CheckBox toggle(MainWindow app, String key, boolean defaultValue, Runnable after) {
        CheckBox c = new CheckBox();
        c.setAccessibleText(key);
        c.setSelected(app.flag(key, defaultValue));
        c.setOnAction(e -> {
            app.prefer(key, String.valueOf(c.isSelected()));
            after.run();
        });
        return c;
    }
}
