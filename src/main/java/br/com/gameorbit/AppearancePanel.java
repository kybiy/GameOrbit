package br.com.gameorbit;

import br.com.gameorbit.appearance.AppearanceSettings;
import br.com.gameorbit.appearance.AppearanceSettings.Position;
import br.com.gameorbit.appearance.AppearanceSettings.Profile;
import br.com.gameorbit.appearance.ThemePackage;
import br.com.gameorbit.appearance.ThemeTokens;
import br.com.gameorbit.appearance.WallpaperLayer;
import br.com.gameorbit.appearance.WallpaperStore;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.stage.FileChooser;
import javafx.util.StringConverter;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

import static br.com.gameorbit.ui.Ui.*;

/**
 * Settings → Personalization (Beta 6). Every change is shown at once on the whole window as a preview;
 * Apply stores it, Cancel (or leaving Settings) returns to the stored look, Reset previews the Beta 5 defaults.
 */
final class AppearancePanel {
    private final MainWindow app;
    private AppearanceSettings draft;
    private final VBox box = SettingsView.panel("");
    private final Label status = label("", "muted");
    private final Label wallpaperInfo = label("", "muted");
    private final Label error = label("", "appearance-error");
    private final ImageView thumb = new ImageView();
    private final StackPane preview = new StackPane();
    private final Button apply, cancel;
    private boolean updating;
    private final List<Runnable> refreshers = new java.util.ArrayList<>();

    static Node build(MainWindow app) {
        return new AppearancePanel(app).box;
    }

    private AppearancePanel(MainWindow app) {
        this.app = app;
        this.draft = app.appearance.shown();
        ((Label) box.getChildren().getFirst()).setText(t("appearance.title"));
        box.setId("appearance-panel");
        box.getProperties().put(AppearancePanel.class, this); // tests reach the panel from the scene graph

        // ---- theme and accent ------------------------------------------------------------------------
        CheckBox light = check(t("settings.lightTheme"), AppearanceSettings::light, (s, v) -> s.withLight(v));
        FlowPane swatches = new FlowPane(6, 6);
        for (String color : AppearanceSettings.ACCENTS) {
            Button sw = new Button();
            sw.getStyleClass().add("accent-swatch");
            sw.setStyle("-fx-background-color: " + color + ";");
            sw.setAccessibleText(t("settings.accent") + " " + color);
            sw.setTooltip(new Tooltip(color.toUpperCase(Locale.ROOT)));
            sw.setOnAction(e -> change(s -> s.withAccent(color)));
            refreshers.add(() -> {
                sw.getStyleClass().remove("selected");
                if (draft.accent().equalsIgnoreCase(color)) sw.getStyleClass().add("selected");
            });
            swatches.getChildren().add(sw);
        }
        ColorPicker picker = new ColorPicker();
        picker.setAccessibleText(t("appearance.accent.custom"));
        picker.setOnAction(e -> { if (!updating) change(s -> s.withAccent(hex(picker.getValue()))); });
        TextField hex = new TextField();
        hex.setPrefColumnCount(7);
        hex.setPromptText("#929CFF");
        hex.setAccessibleText(t("appearance.accent.hex"));
        Label accentNote = label("", "muted");
        accentNote.setWrapText(true);
        Runnable applyHex = () -> {
            String v = hex.getText().strip();
            if (!v.startsWith("#")) v = "#" + v;
            if (v.matches("#[0-9a-fA-F]{6}")) {
                String chosen = v.toLowerCase(Locale.ROOT);
                change(s -> s.withAccent(chosen));
            } else {
                accentNote.setText(t("appearance.accent.invalid"));
            }
        };
        hex.setOnAction(e -> applyHex.run());
        hex.focusedProperty().addListener((o, was, now) -> { if (!now && !updating) applyHex.run(); });
        refreshers.add(() -> {
            picker.setValue(Color.web(draft.accent()));
            hex.setText(draft.accent().toUpperCase(Locale.ROOT));
            String page = draft.light() ? "#f2f3f8" : "#11141c";
            accentNote.setText(ThemeTokens.contrast(draft.accent(), page) < 3 ? t("appearance.accent.lowContrast") : "");
        });

        // ---- wallpaper ---------------------------------------------------------------------------------
        thumb.setPreserveRatio(true);
        thumb.setFitWidth(240);
        thumb.setFitHeight(135);
        Label dropHint = label(t("appearance.wallpaper.drop"), "muted");
        dropHint.setWrapText(true);
        dropHint.setMaxWidth(200);
        dropHint.setAlignment(Pos.CENTER);
        preview.getChildren().addAll(dropHint, thumb);
        preview.getStyleClass().add("appearance-preview");
        preview.setMinSize(260, 150);
        preview.setMaxSize(260, 150);
        preview.setOnDragOver(e -> {
            if (e.getDragboard().hasFiles() && e.getDragboard().getFiles().size() == 1) {
                e.acceptTransferModes(TransferMode.COPY);
                if (!preview.getStyleClass().contains("drop-target")) preview.getStyleClass().add("drop-target");
            }
            e.consume();
        });
        preview.setOnDragExited(e -> preview.getStyleClass().remove("drop-target"));
        preview.setOnDragDropped(e -> {
            boolean ok = e.getDragboard().hasFiles() && e.getDragboard().getFiles().size() == 1;
            if (ok) importWallpaper(e.getDragboard().getFiles().getFirst().toPath());
            e.setDropCompleted(ok);
            e.consume();
        });
        Button choose = button(t("appearance.wallpaper.choose"), "folder", "quiet", this::chooseWallpaper);
        Button remove = button(t("appearance.wallpaper.remove"), null, "quiet", () -> change(s -> s.withWallpaper("")));
        error.setWrapText(true);
        wallpaperInfo.setWrapText(true);
        VBox wallpaperSide = new VBox(8, row(8, choose, remove), wallpaperInfo, error);
        HBox wallpaperRow = row(16, preview, wallpaperSide);
        HBox.setHgrow(wallpaperSide, Priority.ALWAYS);

        ComboBox<Position> position = new ComboBox<>();
        position.getItems().setAll(Position.values());
        position.setConverter(names("appearance.position."));
        position.setOnAction(e -> { if (!updating && position.getValue() != null) change(s -> s.withPosition(position.getValue(), s.focusX(), s.focusY())); });
        Slider focusX = slider(0, 100, AppearanceSettings::focusX, (s, v) -> s.withPosition(s.position(), v, s.focusY()), false);
        Slider focusY = slider(0, 100, AppearanceSettings::focusY, (s, v) -> s.withPosition(s.position(), s.focusX(), v), false);
        Slider brightness = slider(-80, 60, AppearanceSettings::brightness, (s, v) -> s.withBrightness(v), false);
        Slider blur = slider(0, AppearanceSettings.MAX_BLUR, AppearanceSettings::blur, (s, v) -> s.withBlur(v), true);
        Slider sidebar = slider(AppearanceSettings.MIN_SIDEBAR_OPACITY, 100, AppearanceSettings::sidebarOpacity, (s, v) -> s.withSidebar(v, s.sidebarBlur()), false);
        CheckBox frost = check(t("appearance.sidebarBlur"), AppearanceSettings::sidebarBlur, (s, v) -> s.withSidebar(s.sidebarOpacity(), v));
        Slider cards = slider(AppearanceSettings.MIN_CARD_OPACITY, 100, AppearanceSettings::cardOpacity, (s, v) -> s.withCardOpacity(v), false);

        // ---- animation ---------------------------------------------------------------------------------
        ComboBox<Profile> profile = new ComboBox<>();
        profile.getItems().setAll(Profile.values());
        profile.setConverter(names("appearance.profile."));
        profile.setOnAction(e -> { if (!updating && profile.getValue() != null) change(s -> s.withAnimation(profile.getValue(), s.loop(), s.playing())); });
        ToggleButton play = new ToggleButton();
        play.getStyleClass().add("quiet");
        play.setOnAction(e -> change(s -> s.withAnimation(s.profile(), s.loop(), !s.playing())));
        CheckBox loop = check(t("appearance.loop"), AppearanceSettings::loop, (s, v) -> s.withAnimation(s.profile(), v, s.playing()));
        CheckBox pMin = check(t("appearance.pause.minimized"), AppearanceSettings::pauseMinimized, (s, v) -> s.withPauses(v, s.pauseTray(), s.pauseGame(), s.pauseLocked()));
        CheckBox pTray = check(t("appearance.pause.tray"), AppearanceSettings::pauseTray, (s, v) -> s.withPauses(s.pauseMinimized(), v, s.pauseGame(), s.pauseLocked()));
        CheckBox pGame = check(t("appearance.pause.game"), AppearanceSettings::pauseGame, (s, v) -> s.withPauses(s.pauseMinimized(), s.pauseTray(), v, s.pauseLocked()));
        CheckBox pLock = check(t("appearance.pause.locked"), AppearanceSettings::pauseLocked, (s, v) -> s.withPauses(s.pauseMinimized(), s.pauseTray(), s.pauseGame(), v));

        refreshers.add(() -> {
            position.setValue(draft.position());
            profile.setValue(draft.profile());
            play.setText(t(draft.playing() ? "appearance.pause" : "appearance.play"));
            play.setSelected(!draft.playing());
            boolean has = draft.hasWallpaper();
            remove.setDisable(!has);
            for (Node n : List.of(position, brightness, blur, frost, profile, play, loop, pMin, pTray, pGame, pLock)) n.setDisable(!has);
            boolean focusable = has && draft.position() != Position.STRETCH && draft.position() != Position.TILE;
            focusX.setDisable(!focusable);
            focusY.setDisable(!focusable);
        });

        // ---- actions -----------------------------------------------------------------------------------
        apply = button(t("appearance.apply"), null, "primary", () -> {
            app.appearance.commit(draft);
            app.statusManager.showSuccess(() -> app.i18n.t("appearance.applied"));
            refresh();
        });
        apply.setId("appearance-apply");
        cancel = button(t("appearance.cancel"), null, "quiet", () -> {
            app.appearance.revert();
            draft = app.appearance.saved();
            refresh();
            loadThumbnail();
        });
        cancel.setId("appearance-cancel");
        Button reset = button(t("appearance.reset"), null, "quiet", () -> change(s -> AppearanceSettings.DEFAULT));
        reset.setId("appearance-reset");
        Button exportTheme = button(t("theme.export"), "export", "quiet", this::exportTheme);
        exportTheme.setId("theme-export");
        Button importTheme = button(t("theme.import"), "folder", "quiet", this::chooseTheme);
        importTheme.setId("theme-import");

        box.getChildren().addAll(
                status,
                SettingsView.line(t("settings.lightTheme"), light),
                SettingsView.line(t("settings.accent"), row(8, picker, hex)),
                swatches, accentNote,
                label(t("appearance.wallpaper"), "setting-name"),
                wallpaperRow,
                SettingsView.line(t("appearance.position"), position),
                SettingsView.line(t("appearance.focusX"), sv(focusX)),
                SettingsView.line(t("appearance.focusY"), sv(focusY)),
                SettingsView.line(t("appearance.brightness"), sv(brightness)),
                SettingsView.line(t("appearance.blur"), sv(blur)),
                SettingsView.line(t("appearance.sidebarOpacity"), sv(sidebar)),
                SettingsView.line(t("appearance.sidebarBlur"), frost),
                SettingsView.line(t("appearance.cardOpacity"), sv(cards)),
                label(t("appearance.animation"), "setting-name"),
                SettingsView.line(t("appearance.profile"), row(8, profile, play)),
                SettingsView.line(t("appearance.loop"), loop),
                SettingsView.line(t("appearance.pause.minimized"), pMin),
                SettingsView.line(t("appearance.pause.tray"), pTray),
                SettingsView.line(t("appearance.pause.game"), pGame),
                SettingsView.line(t("appearance.pause.locked"), pLock),
                row(8, apply, cancel, spring(), reset),
                row(8, importTheme, exportTheme));
        app.appearance.onLoaded = c -> refresh();
        app.appearance.editor = this;
        refresh();
        loadThumbnail();
    }

    private String t(String key, Object... args) { return app.i18n.t(key, args); }

    /** Result of background work, delivered to the panel that is open now; dropped when Settings was left meanwhile. */
    private void later(Consumer<AppearancePanel> then) {
        Platform.runLater(() -> {
            AppearancePanel open = app.appearance.editor;
            if (open != null) then.accept(open);
        });
    }

    private void change(UnaryOperator<AppearanceSettings> edit) {
        if (app.appearance.editor != this) return; // a control of a closed panel losing focus, for example
        AppearanceSettings next = edit.apply(draft);
        boolean wallpaperChanged = !next.wallpaper().equals(draft.wallpaper());
        draft = next;
        app.appearance.preview(draft);
        refresh();
        if (wallpaperChanged) loadThumbnail();
    }

    private void refresh() {
        updating = true;
        try {
            refreshers.forEach(Runnable::run);
        } finally {
            updating = false;
        }
        boolean dirty = !draft.equals(app.appearance.saved());
        apply.setDisable(!dirty);
        cancel.setDisable(!dirty);
        status.setText(app.appearance.decoding() ? t("appearance.status.loading") : t(dirty ? "appearance.status.preview" : "appearance.status.applied"));
        String err = draft.hasWallpaper() && draft.equals(app.appearance.shown()) ? app.appearance.error() : null;
        error.setText(err == null ? "" : t(err));
        error.setManaged(err != null);
        if (!draft.hasWallpaper()) wallpaperInfo.setText(t("appearance.wallpaper.none"));
    }

    private void chooseWallpaper() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(t("appearance.wallpaper.choose"));
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(t("appearance.wallpaper.filter"),
                "*.png", "*.jpg", "*.jpeg", "*.bmp", "*.gif"));
        File f = chooser.showOpenDialog(box.getScene() == null ? null : box.getScene().getWindow());
        if (f != null) importWallpaper(f.toPath());
    }

    /** Copies the file into the data folder (never changes the original) and previews it. */
    void importWallpaper(Path file) {
        error.setText("");
        status.setText(t("appearance.status.loading"));
        app.work(() -> {
            try {
                var imported = app.appearance.store.importFile(file);
                later(p -> {
                    boolean first = !p.draft.hasWallpaper();
                    p.change(s -> {
                        AppearanceSettings n = s.withWallpaper(imported.name());
                        // A first wallpaper suggests a glass sidebar and slightly translucent cards (still a preview).
                        if (first && s.sidebarOpacity() == 100 && s.cardOpacity() == 100) n = n.withSidebar(75, s.sidebarBlur()).withCardOpacity(85);
                        return n;
                    });
                });
            } catch (WallpaperStore.WallpaperException e) {
                app.logger.warn("Appearance", "Wallpaper not imported (" + e.key + ")");
                Platform.runLater(() -> {
                    error.setText(t(e.key));
                    error.setManaged(true);
                    refresh();
                    error.setText(t(e.key));
                });
            }
        });
    }

    // ---- themes (Beta 6) ----------------------------------------------------------------------------------

    private void exportTheme() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(t("theme.export"));
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(t("theme.filter"), "*" + ThemePackage.EXTENSION));
        chooser.setInitialFileName(t("theme.defaultName") + ThemePackage.EXTENSION);
        File f = chooser.showSaveDialog(box.getScene() == null ? null : box.getScene().getWindow());
        if (f != null) exportTheme(f.toPath());
    }

    /** Exports what is on screen (the preview included); only appearance values and the wallpaper image. */
    void exportTheme(Path target) {
        Path file = target.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(ThemePackage.EXTENSION)
                ? target : target.resolveSibling(target.getFileName() + ThemePackage.EXTENSION);
        AppearanceSettings s = draft;
        String name = file.getFileName().toString().replaceFirst("(?i)\\.gotheme$", "");
        app.work(() -> {
            try {
                ThemePackage.export(s, name, app.appearance.store.resolve(s.wallpaper()), file, br.com.gameorbit.service.update.AppVersion.CURRENT);
                Platform.runLater(() -> app.statusManager.showSuccess(() -> t("theme.exported", file.getFileName().toString())));
            } catch (java.io.IOException e) {
                app.logger.warn("Appearance", "Theme not exported: " + e.getClass().getSimpleName());
                Platform.runLater(() -> app.statusManager.showError(() -> t("theme.error.write")));
            }
        });
    }

    private void chooseTheme() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(t("theme.import"));
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(t("theme.filter"), "*" + ThemePackage.EXTENSION, "*.zip"));
        File f = chooser.showOpenDialog(box.getScene() == null ? null : box.getScene().getWindow());
        if (f != null) readTheme(f.toPath(), p -> app.work(() -> {
            Image picture = p.hasWallpaper() ? thumbnail(() -> WallpaperLayer.thumbnail(p.wallpaper(), 280, 158)) : null;
            later(open -> open.confirmTheme(p, picture));
        }));
    }

    /** Reads a theme off the JavaFX thread; problems are shown in the panel, nothing changes. */
    void readTheme(Path file, Consumer<ThemePackage.Preview> then) {
        app.work(() -> {
            try {
                ThemePackage.Preview p = ThemePackage.read(file);
                // The image is untrusted: its size and format are checked before anything decodes it.
                if (p.hasWallpaper()) WallpaperStore.probe(p.wallpaper());
                Platform.runLater(() -> then.accept(p));
            } catch (WallpaperStore.WallpaperException e) {
                app.logger.warn("Appearance", "Theme not imported (" + e.key + ")");
                Platform.runLater(() -> {
                    error.setText(t(e.key));
                    error.setManaged(true);
                });
            } catch (ThemePackage.ThemeException e) {
                app.logger.warn("Appearance", "Theme not imported (" + e.key + ")");
                Platform.runLater(() -> {
                    error.setText(t(e.key));
                    error.setManaged(true);
                });
            }
        });
    }

    /** Shows what the theme changes before anything is applied. */
    private void confirmTheme(ThemePackage.Preview p, Image picture) {
        Dialog<ButtonType> d = new Dialog<>();
        d.setTitle(t("theme.import"));
        d.setHeaderText(t("theme.preview.header", p.name().isEmpty() ? t("theme.unnamed") : p.name()));
        ButtonType use = new ButtonType(t("theme.preview.use"), ButtonBar.ButtonData.OK_DONE);
        d.getDialogPane().getButtonTypes().addAll(ButtonType.CANCEL, use);
        app.actions.style(d);
        Region swatch = new Region();
        swatch.setMinSize(18, 18);
        swatch.setStyle("-fx-background-color: " + p.settings().accent() + "; -fx-background-radius: 9;");
        VBox content = new VBox(8,
                row(8, swatch, label(t(p.settings().light() ? "theme.preview.light" : "theme.preview.dark") + " · " + p.settings().accent().toUpperCase(Locale.ROOT), "muted")),
                label(t("theme.preview.glass", p.settings().sidebarOpacity(), p.settings().cardOpacity()), "muted"),
                label(p.hasWallpaper() ? t("theme.preview.wallpaper", p.wallpaperType().toUpperCase(Locale.ROOT), Math.max(1, p.wallpaper().length >> 10))
                        : t("theme.preview.noWallpaper"), "muted"),
                label(t("theme.preview.note"), "muted"));
        if (picture != null) content.getChildren().add(1, new ImageView(picture));
        content.getChildren().forEach(n -> { if (n instanceof Label l) l.setWrapText(true); });
        content.setPrefWidth(420);
        d.getDialogPane().setContent(content);
        d.showAndWait().filter(b -> b == use).ifPresent(b -> applyTheme(p));
    }

    /** Copies the theme's image into the data folder (validated by content) and previews the theme. */
    void applyTheme(ThemePackage.Preview p) {
        app.work(() -> {
            try {
                String name = p.hasWallpaper() ? app.appearance.store.importBytes(p.wallpaper()).name() : "";
                later(open -> open.change(s -> ThemePackage.merge(s, p, name)));
            } catch (WallpaperStore.WallpaperException e) {
                Platform.runLater(() -> {
                    error.setText(t(e.key));
                    error.setManaged(true);
                });
            }
        });
    }

    /** A missing thumbnail is only a missing picture: the wallpaper itself reports its own problems. */
    private static Image thumbnail(java.util.concurrent.Callable<Image> decode) {
        try { return decode.call(); } catch (Exception | OutOfMemoryError e) { return null; }
    }

    private void loadThumbnail() {
        thumb.setImage(null);
        Path file = app.appearance.store.resolve(draft.wallpaper());
        if (file == null) return;
        String name = draft.wallpaper();
        app.work(() -> {
            try {
                var probe = WallpaperStore.probe(file);
                // First frame only: a JavaFX Image would decode and play every frame of a GIF here.
                Image img = thumbnail(() -> WallpaperLayer.thumbnail(file, 240, 135));
                Platform.runLater(() -> {
                    if (!name.equals(draft.wallpaper())) return;
                    thumb.setImage(img);
                    wallpaperInfo.setText(t("appearance.wallpaper.info", probe.width(), probe.height(), probe.format().name())
                            + (probe.animated() ? " · " + t("appearance.wallpaper.animated", probe.frames()) : ""));
                });
            } catch (WallpaperStore.WallpaperException e) {
                Platform.runLater(() -> wallpaperInfo.setText(t(e.key)));
            }
        });
    }

    private CheckBox check(String accessible, java.util.function.Predicate<AppearanceSettings> get,
                           java.util.function.BiFunction<AppearanceSettings, Boolean, AppearanceSettings> set) {
        CheckBox c = new CheckBox();
        c.setAccessibleText(accessible);
        c.setOnAction(e -> { if (!updating) change(s -> set.apply(s, c.isSelected())); });
        refreshers.add(() -> c.setSelected(get.test(draft)));
        return c;
    }

    /**
     * @param onRelease true for values that decode the image again (blur): previewed when the thumb is
     *                  released, not on every step of a drag
     */
    private Slider slider(int min, int max, java.util.function.ToIntFunction<AppearanceSettings> get,
                          java.util.function.BiFunction<AppearanceSettings, Integer, AppearanceSettings> set, boolean onRelease) {
        Slider s = new Slider(min, max, min);
        s.setPrefWidth(220);
        s.setBlockIncrement(Math.max(1, (max - min) / 20.0));
        Label value = label("", "muted");
        value.setMinWidth(36);
        Consumer<Integer> commit = v -> { if (!updating && v != get.applyAsInt(draft)) change(d -> set.apply(d, v)); };
        s.valueProperty().addListener((o, a, b) -> {
            value.setText(Integer.toString((int) Math.round(b.doubleValue())));
            if (!onRelease || !s.isValueChanging()) commit.accept((int) Math.round(b.doubleValue()));
        });
        s.valueChangingProperty().addListener((o, was, now) -> { if (!now) commit.accept((int) Math.round(s.getValue())); });
        refreshers.add(() -> {
            s.setValue(get.applyAsInt(draft));
            value.setText(Integer.toString(get.applyAsInt(draft)));
        });
        s.setUserData(value);
        return s;
    }

    private static Node sv(Slider s) { return row(8, s, (Label) s.getUserData()); }

    private <E extends Enum<E>> StringConverter<E> names(String prefix) {
        return new StringConverter<>() {
            @Override public String toString(E e) { return e == null ? "" : t(prefix + e.name()); }
            @Override public E fromString(String s) { return null; }
        };
    }

    private static String hex(Color c) {
        return String.format(Locale.ROOT, "#%02x%02x%02x", Math.round(c.getRed() * 255), Math.round(c.getGreen() * 255), Math.round(c.getBlue() * 255));
    }
}
