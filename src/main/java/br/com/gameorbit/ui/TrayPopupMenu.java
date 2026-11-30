package br.com.gameorbit.ui;

import br.com.gameorbit.service.i18n.LocalizationService;
import javafx.application.ConditionalFeature;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Rectangle2D;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Separator;
import javafx.scene.effect.DropShadow;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.Pane;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.robot.Robot;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

import java.util.List;

import static br.com.gameorbit.ui.Ui.icon;
import static br.com.gameorbit.ui.Ui.label;

/** Modern JavaFX tray menu anchored near the Windows system tray icon without extra taskbar entries. */
public final class TrayPopupMenu {
    private final Runnable onOpen;
    private final Runnable onExit;

    private Stage utilityOwner;
    private Stage menuStage;
    private StackPane wrapper;
    private Label headerLabel;
    private Button openButton;
    private Button exitButton;

    private List<String> stylesheets = List.of();
    private boolean lightTheme;
    private String accentCss = "";
    private String titleText = "GameOrbit";
    private String openText = "Open GameOrbit";
    private String exitText = "Exit GameOrbit";

    public TrayPopupMenu(LocalizationService i18n, Runnable onOpen, Runnable onExit) {
        this.onOpen = onOpen;
        this.onExit = onExit;
        if (i18n != null) {
            updateTexts(i18n);
        }
    }

    public void applyTheme(List<String> stylesheets, boolean lightTheme, String accentCss) {
        this.stylesheets = stylesheets == null ? List.of() : List.copyOf(stylesheets);
        this.lightTheme = lightTheme;
        this.accentCss = accentCss == null ? "" : accentCss;
        if (wrapper != null) {
            wrapper.getStylesheets().setAll(this.stylesheets);
            wrapper.getStyleClass().remove("light");
            if (this.lightTheme) wrapper.getStyleClass().add("light");
            wrapper.setStyle(this.accentCss);
        }
    }

    public void updateTexts(LocalizationService i18n) {
        if (i18n == null) return;
        this.titleText = i18n.t("app.name");
        this.openText = i18n.t("tray.open");
        this.exitText = i18n.t("tray.exit");
        if (headerLabel != null) headerLabel.setText(titleText);
        if (openButton != null) openButton.setText(openText);
        if (exitButton != null) exitButton.setText(exitText);
    }

    public void showAtMouseOrScreen(double fallbackX, double fallbackY) {
        double fxX = fallbackX;
        double fxY = fallbackY;
        try {
            var pos = new Robot().getMousePosition();
            fxX = pos.getX();
            fxY = pos.getY();
        } catch (Throwable ignored) {
        }
        showAt(fxX, fxY);
    }

    public void showAt(double anchorX, double anchorY) {
        ensureUi();
        if (!utilityOwner.isShowing()) {
            utilityOwner.show();
        }
        wrapper.applyCss();
        wrapper.layout();
        double width = Math.max(228, wrapper.prefWidth(-1));
        double height = Math.max(132, wrapper.prefHeight(-1));

        Screen screen = Screen.getScreensForRectangle(anchorX, anchorY, 1, 1)
                .stream()
                .findFirst()
                .orElse(Screen.getPrimary());
        Rectangle2D bounds = screen.getVisualBounds();

        double x = Math.clamp(anchorX - width + 18, bounds.getMinX() + 6, Math.max(bounds.getMinX() + 6, bounds.getMaxX() - width - 6));
        double y = anchorY - height - 6;
        if (y < bounds.getMinY() + 6) {
            y = Math.min(bounds.getMaxY() - height - 6, anchorY + 8);
        }
        y = Math.clamp(y, bounds.getMinY() + 6, Math.max(bounds.getMinY() + 6, bounds.getMaxY() - height - 6));

        menuStage.setX(x);
        menuStage.setY(y);
        if (!menuStage.isShowing()) {
            menuStage.show();
        }
        menuStage.toFront();
        menuStage.requestFocus();
        openButton.requestFocus();
    }

    public void hide() {
        if (menuStage != null && menuStage.isShowing()) {
            menuStage.hide();
        }
    }

    public boolean isShowing() {
        return menuStage != null && menuStage.isShowing();
    }

    public void dispose() {
        Stage menu = menuStage;
        Stage owner = utilityOwner;
        menuStage = null;
        utilityOwner = null;
        wrapper = null;
        Platform.runLater(() -> {
            if (menu != null) menu.close();
            if (owner != null) owner.close();
        });
    }

    /** Builds an isolated themed preview container for UI snapshots without mutating live stage fields. */
    public StackPane buildPreviewContainer() {
        VBox menuCard = buildCardNodes(new Label(titleText), new Button(openText, icon("window")), new Button(exitText, icon("power")), false);
        StackPane preview = new StackPane(menuCard);
        preview.getStyleClass().addAll("root", "tray-menu-wrap");
        if (lightTheme) preview.getStyleClass().add("light");
        if (!accentCss.isBlank()) preview.setStyle(accentCss);
        preview.setPadding(new Insets(14));
        if (!stylesheets.isEmpty()) preview.getStylesheets().setAll(stylesheets);
        return preview;
    }

    public Button openButton() {
        ensureUi();
        return openButton;
    }

    public Button exitButton() {
        ensureUi();
        return exitButton;
    }

    private void ensureUi() {
        if (menuStage != null) return;

        utilityOwner = new Stage(StageStyle.UTILITY);
        utilityOwner.setTitle("GameOrbit TrayHost");
        utilityOwner.setScene(new Scene(new Pane(), 1, 1));
        utilityOwner.setX(-32000);
        utilityOwner.setY(-32000);

        boolean transparent = Platform.isSupported(ConditionalFeature.TRANSPARENT_WINDOW);
        menuStage = new Stage(transparent ? StageStyle.TRANSPARENT : StageStyle.UNDECORATED);
        menuStage.initOwner(utilityOwner);
        menuStage.setAlwaysOnTop(true);
        menuStage.setResizable(false);
        menuStage.setTitle("GameOrbit Menu");

        headerLabel = new Label(titleText);
        openButton = new Button(openText, icon("window"));
        exitButton = new Button(exitText, icon("power"));
        VBox card = buildCardNodes(headerLabel, openButton, exitButton, true);

        wrapper = new StackPane(card);
        wrapper.getStyleClass().addAll("root", "tray-menu-wrap");
        if (lightTheme) wrapper.getStyleClass().add("light");
        if (!accentCss.isBlank()) wrapper.setStyle(accentCss);
        wrapper.setPadding(new Insets(transparent ? 10 : 0));
        if (!stylesheets.isEmpty()) wrapper.getStylesheets().setAll(stylesheets);

        Scene scene = new Scene(wrapper, transparent ? Color.TRANSPARENT : Color.web("#11141c"));
        scene.addEventFilter(KeyEvent.KEY_PRESSED, event -> {
            if (event.getCode() == KeyCode.ESCAPE) {
                hide();
                event.consume();
            } else if (event.getCode() == KeyCode.DOWN || event.getCode() == KeyCode.UP) {
                if (openButton.isFocused()) exitButton.requestFocus();
                else openButton.requestFocus();
                event.consume();
            }
        });
        menuStage.setScene(scene);
        menuStage.focusedProperty().addListener((obs, was, focused) -> {
            if (!focused) {
                hide();
            }
        });
    }

    private VBox buildCardNodes(Label header, Button openBtn, Button exitBtn, boolean wireActions) {
        header.getStyleClass().add("tray-menu-header");
        Separator sep = new Separator();
        sep.getStyleClass().add("tray-menu-sep");

        openBtn.getStyleClass().add("tray-menu-item");
        exitBtn.getStyleClass().addAll("tray-menu-item", "danger");
        if (wireActions) {
            openBtn.setOnAction(e -> {
                hide();
                if (onOpen != null) onOpen.run();
            });
            exitBtn.setOnAction(e -> {
                hide();
                if (onExit != null) onExit.run();
            });
        }

        VBox box = new VBox(3, header, sep, openBtn, exitBtn);
        box.getStyleClass().add("tray-menu");
        box.setEffect(new DropShadow(16, 0, 6, Color.rgb(4, 6, 16, 0.55)));
        return box;
    }
}
