package br.com.gameorbit;

import br.com.gameorbit.ui.Artwork;
import br.com.gameorbit.ui.GameOrbitDialog;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import javafx.util.StringConverter;
import java.io.File;
import java.nio.file.*;
import java.util.*;
import static br.com.gameorbit.ui.Ui.*;

final class GameActions {
    private final MainWindow app;

    GameActions(MainWindow app) {
        this.app = app;
    }

    void message(GameOrbitDialog.Kind kind, String title, String body) {
        GameOrbitDialog.message(
                app.stage,
                app.root.getScene().getStylesheets(),
                app.flag("light", false),
                app.root.getStyle(),
                app.flag("animations", true),
                kind, title, body, app.i18n.t("common.ok")
        );
    }

    boolean confirm(GameOrbitDialog.Kind kind, String iconName, String title, String body, String confirmLabel, boolean danger) {
        return GameOrbitDialog.confirm(
                app.stage,
                app.root.getScene().getStylesheets(),
                app.flag("light", false),
                app.root.getStyle(),
                app.flag("animations", true),
                kind, iconName, title, body, app.i18n.t("common.cancel"), confirmLabel, danger
        );
    }

    Optional<String> promptText(String iconName,
                                String title,
                                String subtitle,
                                String fieldLabel,
                                String initialValue,
                                String promptText,
                                int maxLength,
                                String confirmLabel) {
        return GameOrbitDialog.promptText(
                app.stage,
                app.root.getScene().getStylesheets(),
                app.flag("light", false),
                app.root.getStyle(),
                app.flag("animations", true),
                iconName, title, subtitle, fieldLabel, initialValue, promptText, maxLength,
                app.i18n.t("common.cancel"), confirmLabel
        );
    }

    void showCustomDialog(String title, java.util.function.Function<GameOrbitDialog.DialogHost, GameOrbitDialog.CustomContent> builder) {
        GameOrbitDialog.showCustom(
                app.stage,
                app.root.getScene().getStylesheets(),
                app.flag("light", false),
                app.root.getStyle(),
                app.flag("animations", true),
                title, builder
        );
    }

    void style(Dialog<?> dialog) {
        GameOrbitDialog.styleStandardDialog(
                dialog,
                app.stage,
                app.root.getScene().getStylesheets(),
                app.flag("light", false),
                app.root.getStyle()
        );
    }

    private static MenuItem item(String title, Runnable action) {
        MenuItem i = new MenuItem(title);
        i.setOnAction(e -> action.run());
        return i;
    }

    ContextMenu menu(Game g) {
        MenuItem play = item(app.i18n.t("actions.menu.play"), () -> launch(g));
        play.setDisable(!app.library.state(g).available() || app.tracker.sessions().containsKey(g.id()));
        var menu = new ContextMenu(
                play,
                item(app.i18n.t("actions.menu.details"), () -> app.details(g)),
                item(app.i18n.t(g.favorite() ? "activity.fav.remove" : "activity.fav.add"), () -> favorite(g)),
                app.collections.addMenu(List.of(g.id())),
                item(app.i18n.t("actions.menu.editDetails"), () -> GameDetailsDialog.edit(app, g)),
                new SeparatorMenuItem(),
                item(app.i18n.t("actions.menu.fetchCover"), () -> autoFetchArt(g, Artwork.Kind.COVER)),
                item(app.i18n.t("actions.menu.fetchBanner"), () -> autoFetchArt(g, Artwork.Kind.BANNER)),
                item(app.i18n.t("actions.menu.searchGridDb"), () -> searchArt(g)),
                item(app.i18n.t("actions.menu.changeCover"), () -> chooseArt(g, Artwork.Kind.COVER)),
                item(app.i18n.t("actions.menu.changeBanner"), () -> chooseArt(g, Artwork.Kind.BANNER)),
                item(app.i18n.t("actions.menu.restoreArt"), () -> restoreArt(g)),
                new SeparatorMenuItem(),
                item(app.i18n.t("actions.menu.monitorOther"), () -> monitor(g))
        );
        if (!g.monitorOverride().isBlank())
            menu.getItems().add(item(app.i18n.t("actions.menu.restoreMonitor"), () -> {
                app.library.monitor(g.id(), "");
                app.changed();
            }));
        if (g.manual()) {
            menu.getItems().add(item(app.i18n.t(adminRequested(g) ? "actions.menu.adminOff" : "actions.menu.adminOn"), () -> toggleAdmin(g)));
            menu.getItems().add(item(app.i18n.t("actions.menu.relinkExe"), () -> relinkExecutable(g)));
            menu.getItems().add(item(app.i18n.t("actions.menu.remove"), () -> remove(g)));
        }
        return menu;
    }

    /** Manual games only: choose the executable's new location, keeping id, hours, history and covers. */
    private void relinkExecutable(Game g) {
        FileChooser fc = new FileChooser();
        fc.setTitle(app.i18n.t("actions.relink.title", g.name()));
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter(app.i18n.t("actions.monitor.exeFilter"), "*.exe"));
        try {
            Path old = Path.of(g.executable()).getParent();
            if (old != null && Files.isDirectory(old)) fc.setInitialDirectory(old.toFile());
        } catch (RuntimeException ignored) { /* the old path may be on a drive that no longer exists */ }
        File chosen = fc.showOpenDialog(app.stage);
        if (chosen == null) return;
        Game updated = app.library.relinkExecutable(g.id(), chosen.toPath());
        if (updated == null) {
            message(GameOrbitDialog.Kind.WARNING, app.i18n.t("actions.relink.title", g.name()), app.i18n.t("actions.relink.failed"));
            return;
        }
        app.changed();
        app.message(app.i18n.t("actions.relink.done", g.name()));
    }

    void launch(Game g) {
        if (g == null) return;
        if (!g.installed()) {
            message(GameOrbitDialog.Kind.WARNING,
                    app.i18n.t("launcher.err.dialogTitle", g.name()),
                    app.i18n.t("launcher.err.notInstalled"));
            return;
        }
        if (app.library.state(g) == InstallState.UNAVAILABLE || app.library.state(g) == InstallState.NOT_INSTALLED) {
            message(GameOrbitDialog.Kind.WARNING,
                    app.i18n.t("launcher.err.dialogTitle", g.name()),
                    app.i18n.t(app.library.state(g) == InstallState.UNAVAILABLE ? "launcher.err.unavailable" : "launcher.err.notInstalled"));
            return;
        }
        String args = app.library.setting("args." + g.id(), "");
        String workDir = app.library.setting("work." + g.id(), "");
        var direct = app.directLaunchFor(g);
        if (direct.isPresent()) {
            launchDirect(g, direct.get(), args, workDir);
            return;
        }
        if (g.id().equals(br.com.gameorbit.directlaunch.MinecraftLauncherAutomation.GAME_ID)) app.finishDirectLaunchCleanup();
        javafx.application.Platform.runLater(() -> app.statusManager.beginLaunch(g));
        app.work(() -> open(g, args, workDir));
    }

    /** Opens the launcher/game the usual way; on failure shows the error and returns false. */
    private boolean open(Game g, String args, String workDir) {
            try {
                // Administrator launch exists only for manual games and only after the user turned it on for this game.
                boolean elevated = g.manual() && adminRequested(g);
                Launcher.LaunchAttempt attempt = elevated ? Launcher.open(g, args, workDir, app.i18n, true) : Launcher.open(g, args, workDir, app.i18n);
                if (elevated) app.tracker.expectElevatedLaunch(g); // only after Windows accepted the launch: a declined UAC prompt registers nothing
                app.diagnosticsService.recordLaunch(attempt);
                app.logger.info("Launcher", "Launch requested: " + g.id() + " (" + attempt.method() + ")");
                return true;
            } catch (Exception ex) {
                Launcher.LaunchAttempt failed = ex instanceof Launcher.LaunchException le
                        ? le.attempt()
                        : new Launcher.LaunchAttempt(
                                java.time.Instant.now(),
                                g.id(), g.name(), g.platform(),
                                Launcher.LaunchKind.LOCAL_EXECUTABLE,
                                "Launcher",
                                g.executable(),
                                false,
                                0,
                                Objects.toString(ex.getMessage(), ex.getClass().getSimpleName())
                        );
                app.diagnosticsService.recordLaunch(failed);
                app.logger.error("Launcher", "Launch failed: " + g.id(), failed.errorMessage());
                String errorText = failed.errorMessage().isBlank()
                        ? app.i18n.t("launcher.err.exeMissing")
                        : failed.errorMessage();
                javafx.application.Platform.runLater(() -> {
                    app.statusManager.failLaunch(g.id(), () -> app.i18n.t("status.error", errorText));
                    if (g.robloxPlayer()) {
                        if (confirm(GameOrbitDialog.Kind.WARNING, "warning",
                                app.i18n.t("launcher.err.robloxFallbackTitle"),
                                errorText,
                                app.i18n.t("launcher.err.robloxOpenWeb"),
                                false)) {
                            app.work(() -> Launcher.openRobloxWebsite(app.i18n));
                        }
                    } else {
                        message(GameOrbitDialog.Kind.DANGER, app.i18n.t("launcher.err.dialogTitle", g.name()), errorText);
                    }
                });
                return false;
            }
    }

    /**
     * Experimental direct launch: opens the launcher as usual, then presses its Play button once
     * through accessibility (DirectLaunchService). Success is shown only when the monitor sees the
     * game; anything else leaves the launcher open for a manual click.
     */
    private void launchDirect(Game g, br.com.gameorbit.directlaunch.LauncherAutomation automation, String args, String workDir) {
        var service = app.directLaunch;
        if (service.running(g.id())) {
            javafx.application.Platform.runLater(() -> app.statusManager.showTemporaryInfo(() -> app.i18n.t("directLaunch.alreadyRunning", g.name())));
            return;
        }
        if (service.busy()) {
            javafx.application.Platform.runLater(() -> app.statusManager.showTemporaryInfo(() -> app.i18n.t("directLaunch.busy")));
            return;
        }
        var handle = new br.com.gameorbit.directlaunch.DirectLaunchFlow.Handle();
        javafx.application.Platform.runLater(() -> app.statusManager.beginDirectLaunch(g,
                () -> app.i18n.t("directLaunch.status.searching", g.name()), app.i18n.t("common.cancel"), handle::cancel));
        var flow = new br.com.gameorbit.directlaunch.DirectLaunchFlow(service, m -> app.logger.warn("DirectLaunch", m));
        app.work(() -> flow.run(automation, handle,
                // The user's opt-in: put the launcher option back if the launcher rewrote its settings without it.
                () -> { if (!app.minecraftLauncherSettings.enabled()) app.minecraftLauncherSettings.enable(); },
                () -> open(g, args, workDir),
                new br.com.gameorbit.directlaunch.DirectLaunchFlow.Ui() {
                    @Override public void pressed() {
                        javafx.application.Platform.runLater(() -> app.statusManager.showLoading(
                                () -> app.i18n.t("directLaunch.status.pressed", g.name()), app.i18n.t("common.cancel"), handle::cancel));
                    }
                    @Override public void finished(br.com.gameorbit.directlaunch.DirectLaunchService.DirectLaunchResult result) {
                        directFinished(g, result);
                    }
                }));
    }

    private void directFinished(Game g, br.com.gameorbit.directlaunch.DirectLaunchService.DirectLaunchResult result) {
        app.logger.info("DirectLaunch", g.id() + ": " + result.outcome() + " (" + result.reason() + ")");
        javafx.application.Platform.runLater(() -> {
            boolean pending = app.statusManager.endLaunch(g.id());
            switch (result.outcome()) {
                case STARTED -> { if (pending) app.statusManager.showSuccess(() -> app.i18n.t("launcher.status.opened", g.name())); }
                case CANCELLED -> app.statusManager.showTemporaryInfo(() -> app.i18n.t("directLaunch.cancelled"));
                case ALREADY_RUNNING -> app.statusManager.showTemporaryInfo(() -> app.i18n.t("directLaunch.alreadyRunning", g.name()));
                case BUSY -> app.statusManager.showTemporaryInfo(() -> app.i18n.t("directLaunch.busy"));
                case MANUAL -> {
                    String reason = result.reason();
                    String key = reason.equals("not_confirmed") ? "directLaunch.notConfirmed"
                            : reason.equals("unsupported_language") || reason.equals("unrecognized_page") ? "directLaunch.unsupportedLanguage"
                            : reason.equals("timeout_no_content") || reason.equals("accessibility_error") ? "directLaunch.manualReopen"
                            : "directLaunch.manual";
                    app.statusManager.showWarning(() -> app.i18n.t(key, g.name()));
                }
            }
        });
    }

    void favorite(Game g) {
        app.library.favorite(g.id());
        app.changed();
    }

    private Path file(String title, String description, String... patterns) {
        FileChooser fc = new FileChooser();
        fc.setTitle(title);
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter(description, patterns));
        File f = fc.showOpenDialog(app.stage);
        return f == null ? null : f.toPath().toAbsolutePath().normalize();
    }

    private Path picture(String title) {
        return file(title, app.i18n.t("actions.art.images"), "*.jpg", "*.jpeg", "*.png");
    }

    private void searchArt(Game g) {
        String key = GridDb.cleanKey(app.library.setting("gridDbKey", ""));
        if (key.isBlank()) {
            message(GameOrbitDialog.Kind.INFO, app.i18n.t("actions.griddb.noKeyTitle"), app.i18n.t("actions.griddb.noKeyBody"));
            return;
        }
        TextInputDialog search = new TextInputDialog(br.com.gameorbit.ui.TitleNormalizer.searchQueries(g, app.library.title(g)).stream().findFirst().orElse(g.name()));
        search.setHeaderText(app.i18n.t("actions.griddb.searchHeader"));
        style(search);
        search.showAndWait().filter(query -> !query.isBlank()).ifPresent(query -> app.work(() -> {
            GridDb service = new GridDb(key);
            try {
                var found = service.search(query);
                javafx.application.Platform.runLater(() -> {
                    if (found.isEmpty()) {
                        app.message(app.i18n.t("actions.griddb.noMatches"));
                        return;
                    }
                    ChoiceDialog<GridDb.Match> choice = new ChoiceDialog<>(found.getFirst(), found);
                    style(choice);
                    choice.setHeaderText(app.i18n.t("actions.griddb.selectEdition", g.name()));
                    choice.showAndWait().ifPresent(match -> {
                        String coverLabel = app.i18n.t("actions.griddb.cover");
                        String bannerLabel = app.i18n.t("actions.griddb.banner");
                        var type = new ChoiceDialog<>(coverLabel, List.of(coverLabel, bannerLabel));
                        style(type);
                        type.setHeaderText(app.i18n.t("actions.griddb.imageType"));
                        type.showAndWait().ifPresent(value -> {
                            boolean cover = value.equals(coverLabel);
                            app.work(() -> {
                                var images = service.images(match.id(), cover);
                                javafx.application.Platform.runLater(() -> selectArt(g, cover ? Artwork.Kind.COVER : Artwork.Kind.BANNER, images));
                            });
                        });
                    });
                });
            } catch (GridDb.GridDbException ge) {
                javafx.application.Platform.runLater(() -> {
                    if (ge.statusCode() == 401 || ge.statusCode() == 403) {
                        app.statusManager.showError(() -> app.i18n.t("settings.steamGridDb.status.invalid"));
                    } else if (ge.statusCode() == 429) {
                        app.statusManager.showWarning(() -> app.i18n.t("settings.steamGridDb.status.rateLimited"));
                    } else {
                        app.statusManager.showError(() -> app.i18n.describe(ge));
                    }
                });
            }
        }));
    }

    private void selectArt(Game g, Artwork.Kind kind, List<GridDb.Art> images) {
        if (images.isEmpty()) {
            app.message(app.i18n.t("actions.griddb.noImages"));
            return;
        }
        Dialog<ButtonType> dialog = new Dialog<>();
        style(dialog);
        dialog.setTitle(app.i18n.t("settings.steamGridDb"));
        dialog.setHeaderText(app.i18n.t("actions.griddb.chooseImage", g.name()));
        ComboBox<GridDb.Art> choices = new ComboBox<>();
        choices.getItems().setAll(images);
        choices.getSelectionModel().selectFirst();
        var preview = new StackPane();
        boolean cover = kind == Artwork.Kind.COVER;
        preview.setPrefSize(cover ? 180 : 400, cover ? 270 : 160);
        Runnable display = () -> preview.getChildren().setAll(new br.com.gameorbit.ui.Poster(g, kind, choices.getValue().url(), app.art));
        choices.setOnAction(e -> display.run());
        display.run();
        dialog.getDialogPane().setContent(new VBox(8, choices, preview));
        dialog.getDialogPane().getButtonTypes().setAll(ButtonType.CANCEL, ButtonType.OK);
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK) {
            app.library.settingValue((cover ? "cover." : "banner.") + g.id(), choices.getValue().url());
            app.shelfArtworkChanged();
            app.changed();
        }
    }

    private void chooseArt(Game g, Artwork.Kind kind) {
        Path p = picture(app.i18n.t(kind == Artwork.Kind.COVER ? "actions.art.changeCover" : "actions.art.changeBanner"));
        if (p == null) return;
        app.library.settingValue((kind == Artwork.Kind.COVER ? "cover." : "banner.") + g.id(), p.toString());
        app.shelfArtworkChanged();
        app.changed();
    }

    void autoFetchArt(Game g, Artwork.Kind kind) {
        String key = (kind == Artwork.Kind.COVER ? "cover." : "banner.") + g.id();
        String existing = app.library.setting(key, "");
        if (!existing.isBlank()) {
            if (!confirm(GameOrbitDialog.Kind.WARNING, "warning",
                    app.i18n.t("actions.art.confirmReplaceTitle"),
                    app.i18n.t("actions.art.confirmReplaceBody", g.name()),
                    app.i18n.t("common.ok"),
                    false)) {
                return;
            }
            app.library.settingValue(key, "");
        }
        app.art.clearMiss(g.id(), kind);
        app.statusManager.showLoading(() -> app.i18n.t("actions.art.fetchingOne", g.name()));
        app.work(() -> {
            var resolved = app.art.resolveNow(g, kind, "");
            javafx.application.Platform.runLater(() -> {
                app.shelfArtworkChanged();
                app.changed();
                if (resolved != null) {
                    app.statusManager.showSuccess(() -> app.i18n.t("actions.art.fetchedOne", g.name()));
                } else {
                    app.statusManager.showTemporaryInfo(() -> app.i18n.t("actions.art.notFoundOne", g.name()));
                }
            });
        });
    }

    void restoreArt(Game g) {
        app.library.settingValue("cover." + g.id(), "");
        app.library.settingValue("banner." + g.id(), "");
        app.art.clearMiss(g.id(), Artwork.Kind.COVER);
        app.art.clearMiss(g.id(), Artwork.Kind.BANNER);
        app.shelfArtworkChanged();
        app.changed();
        app.statusManager.showTemporaryInfo(() -> app.i18n.t("actions.art.restored", g.name()));
    }

    void fetchMissingCovers() {
        List<Game> missing = app.library.snapshot().stream()
                .filter(app.library::listed)
                .filter(g -> app.library.setting("cover." + g.id(), "").isBlank()
                        && !app.art.hasCachedOrCustom(g, Artwork.Kind.COVER, ""))
                .toList();
        if (missing.isEmpty()) {
            app.statusManager.showTemporaryInfo(() -> app.i18n.t("actions.art.noneMissing"));
            return;
        }
        Set<String> targetIds = new HashSet<>();
        missing.forEach(g -> targetIds.add(g.id()));
        app.art.clearMissesFor(targetIds);
        app.statusManager.showLoading(() -> app.i18n.plural("actions.art.fetchingMissing", missing.size(), missing.size()));
        app.work(() -> {
            int recovered = 0;
            for (Game g : missing) {
                if (app.art.resolveNow(g, Artwork.Kind.COVER, "") != null) {
                    recovered++;
                }
            }
            int foundCount = recovered;
            boolean authFailed = foundCount == 0 && app.art.diagnosticRecords().stream()
                    .anyMatch(r -> targetIds.contains(r.gameId())
                            && r.kind() == Artwork.Kind.COVER
                            && (r.httpStatus() == 401 || r.httpStatus() == 403));
            boolean rateLimited = foundCount == 0 && app.art.diagnosticRecords().stream()
                    .anyMatch(r -> targetIds.contains(r.gameId())
                            && r.kind() == Artwork.Kind.COVER
                            && r.httpStatus() == 429);
            javafx.application.Platform.runLater(() -> {
                app.shelfArtworkChanged();
                app.changed();
                if (authFailed) {
                    app.statusManager.showError(() -> app.i18n.t("settings.steamGridDb.status.invalid"));
                } else if (rateLimited) {
                    app.statusManager.showWarning(() -> app.i18n.t("settings.steamGridDb.status.rateLimited"));
                } else if (foundCount > 0) {
                    app.statusManager.showSuccess(() -> app.i18n.plural("actions.art.missingResult", missing.size(), foundCount, missing.size()));
                } else {
                    app.statusManager.showTemporaryInfo(() -> app.i18n.plural("actions.art.missingResult", missing.size(), foundCount, missing.size()));
                }
            });
        });
    }

    /** True when the user asked Windows to run this game as administrator (stored per game, off by default). */
    boolean adminRequested(Game g) {
        return "true".equals(app.library.setting("admin." + g.id(), ""));
    }

    /** Turns administrator launch on (after an explicit confirmation) or off for one manual game. */
    private void toggleAdmin(Game g) {
        if (adminRequested(g)) {
            app.library.settingValue("admin." + g.id(), "");
            app.message(app.i18n.t("actions.admin.disabled", g.name()));
            return;
        }
        if (!confirm(GameOrbitDialog.Kind.WARNING, "warning", app.i18n.t("actions.admin.confirm.title"),
                app.i18n.t("actions.admin.confirm.text", g.name()), app.i18n.t("actions.admin.confirm.button"), true)) return;
        app.library.settingValue("admin." + g.id(), "true");
        app.message(app.i18n.t("actions.admin.enabled", g.name()));
    }

    private void monitor(Game g) {
        Path p = file(app.i18n.t("actions.monitor.selectTitle"), app.i18n.t("actions.monitor.exeFilter"), "*.exe");
        if (p != null) {
            app.library.monitor(g.id(), p.toString());
            app.changed();
        }
    }

    private void remove(Game g) {
        if (confirm(GameOrbitDialog.Kind.DANGER, "warning",
                app.i18n.t("actions.remove.title", g.name()),
                app.i18n.t("actions.remove.body"),
                app.i18n.t("actions.remove.confirm"),
                true)) {
            app.library.remove(g.id());
            app.changed();
        }
    }

    private static TextField field(String value) {
        return new TextField(value);
    }

    private static void setPath(TextField field, Path p) {
        if (p != null) field.setText(p.toString());
    }

    private HBox picker(TextField field, Runnable action) {
        HBox.setHgrow(field, Priority.ALWAYS);
        return row(6, field, tool(app.i18n.t("actions.file.choose"), "folder", action));
    }

    void add(Path dropped) {
        Path executable = dropped == null ? file(app.i18n.t("actions.add.title"), app.i18n.t("actions.add.filterDesc"), "*.exe", "*.lnk") : dropped;
        if (executable == null) return;
        Path absolute = executable.toAbsolutePath().normalize();
        String path = absolute.toString(), filename = absolute.getFileName().toString();
        String extension = filename.toLowerCase(Locale.ROOT);
        if (!Files.isRegularFile(absolute) || !(extension.endsWith(".exe") || extension.endsWith(".lnk"))) {
            message(GameOrbitDialog.Kind.WARNING, app.i18n.t("actions.add.invalidTitle"), app.i18n.t("actions.add.invalidBody"));
            return;
        }
        if (app.library.snapshot().stream().anyMatch(g -> g.executable().equalsIgnoreCase(path))) {
            message(GameOrbitDialog.Kind.INFO, app.i18n.t("actions.add.duplicateTitle"), app.i18n.t("actions.add.duplicateBody"));
            return;
        }

        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle(app.i18n.t("actions.add.title"));
        dialog.setHeaderText(app.i18n.t("actions.add.header"));
        style(dialog);
        ButtonType add = new ButtonType(app.i18n.t("actions.add.title"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.CANCEL, add);

        TextField name = field(filename.substring(0, filename.lastIndexOf('.')));
        TextField hours = field("0"), monitor = field(""), cover = field(""), banner = field("");
        TextField folder = field(absolute.getParent().toString()), workDir = field(absolute.getParent().toString());
        TextArea args = new TextArea();
        args.setPromptText(app.i18n.t("actions.add.argsPrompt"));
        args.setPrefRowCount(2);

        ComboBox<String> platform = new ComboBox<>();
        platform.getItems().setAll(MainWindow.PLATFORMS);
        platform.setConverter(new StringConverter<>() {
            @Override
            public String toString(String canonical) {
                return canonical == null ? "" : app.i18n.platformName(canonical);
            }

            @Override
            public String fromString(String s) {
                return "Local";
            }
        });
        platform.setValue("Local");

        Label error = label("", "error");
        error.setWrapText(true);
        Label target = label(path, "muted");
        target.setWrapText(true);

        VBox advanced = new VBox(6,
                label(app.i18n.t("actions.add.installFolder"), "muted"), folder,
                label(app.i18n.t("actions.add.workDir"), "muted"), workDir,
                label(app.i18n.t("actions.add.args"), "muted"), args,
                label(app.i18n.t("actions.add.monitoredExe"), "muted"),
                picker(monitor, () -> setPath(monitor, file(app.i18n.t("actions.add.selectExe"), app.i18n.t("actions.monitor.exeFilter"), "*.exe"))),
                label(app.i18n.t("actions.add.cover"), "muted"),
                picker(cover, () -> setPath(cover, picture(app.i18n.t("actions.add.selectCover")))),
                label(app.i18n.t("actions.add.banner"), "muted"),
                picker(banner, () -> setPath(banner, picture(app.i18n.t("actions.add.selectBanner")))),
                label(app.i18n.t("actions.add.initialHours"), "muted"), hours
        );
        var extra = new TitledPane(app.i18n.t("actions.add.extraOptions"), advanced);
        extra.setExpanded(false);
        extra.setAnimated(false);

        VBox form = new VBox(8, target, label(app.i18n.t("actions.add.gameName"), "muted"), name,
                label(app.i18n.t("actions.add.platform"), "muted"), platform, extra, error);
        form.setPadding(new Insets(6));
        ScrollPane scroll = new ScrollPane(form);
        scroll.setFitToWidth(true);
        scroll.setPrefViewportWidth(430);
        scroll.setMaxHeight(400);
        dialog.getDialogPane().setContent(scroll);

        String id = "local:" + UUID.randomUUID();
        dialog.getDialogPane().lookupButton(add).addEventFilter(ActionEvent.ACTION, e -> {
            try {
                if (name.getText().isBlank()) throw new IllegalArgumentException(app.i18n.t("actions.add.err.name"));
                double initial = Double.parseDouble(hours.getText().strip().replace(',', '.'));
                if (!Double.isFinite(initial) || initial < 0 || initial > 1_000_000)
                    throw new IllegalArgumentException(app.i18n.t("actions.add.err.hours"));
                for (TextField dir : List.of(folder, workDir))
                    if (!Files.isDirectory(Path.of(dir.getText())))
                        throw new IllegalArgumentException(app.i18n.t("actions.add.err.dir"));
                for (TextField f : List.of(monitor, cover, banner))
                    if (!f.getText().isBlank() && !Files.isRegularFile(Path.of(f.getText())))
                        throw new IllegalArgumentException(app.i18n.t("actions.add.err.file", f.getText()));
                app.library.add(new Game(id, name.getText().strip(), platform.getValue(), folder.getText(), path, "", true, monitor.getText(), Math.round(initial * 3600), false));
                app.library.settingValue("args." + id, args.getText());
                app.library.settingValue("work." + id, workDir.getText());
                app.library.settingValue("cover." + id, cover.getText());
                app.library.settingValue("banner." + id, banner.getText());
            } catch (IllegalArgumentException ex) {
                error.setText(ex instanceof NumberFormatException ? app.i18n.t("actions.add.err.hoursFormat")
                        : ex instanceof java.nio.file.InvalidPathException ? app.i18n.t("actions.add.err.dir")
                        : ex.getMessage());
                e.consume();
            }
        });
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) == add) {
            app.changed();
            app.details(app.library.get(id));
        }
    }
}
