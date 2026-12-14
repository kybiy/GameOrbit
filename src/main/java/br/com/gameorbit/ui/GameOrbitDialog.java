package br.com.gameorbit.ui;

import br.com.gameorbit.service.i18n.LocalizationService;
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.ParallelTransition;
import javafx.animation.ScaleTransition;
import javafx.application.ConditionalFeature;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.TextFormatter;
import javafx.scene.control.Tooltip;
import javafx.scene.effect.DropShadow;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Modality;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.util.Duration;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static br.com.gameorbit.ui.Ui.button;
import static br.com.gameorbit.ui.Ui.icon;
import static br.com.gameorbit.ui.Ui.label;
import static br.com.gameorbit.ui.Ui.row;
import static br.com.gameorbit.ui.Ui.spring;

/**
 * Reusable themed borderless dialog card matching GameOrbit's dark, light, and custom accent themes.
 */
public final class GameOrbitDialog {
    public enum Kind { INFO, WARNING, DANGER }

    /** Controls an open modal card dialog (closing with animation or re-fitting after dynamic layout changes). */
    public interface DialogHost {
        void close();
        void resizeToFit();
    }

    /** Content returned by a custom modal dialog builder. */
    public record CustomContent(VBox card, Node dragHandle, Node initialFocus, Runnable onCancel) {}

    private GameOrbitDialog() {}

    public static boolean confirmExit(Stage owner,
                                      List<String> stylesheets,
                                      boolean lightTheme,
                                      String accentCss,
                                      boolean animations,
                                      LocalizationService i18n) {
        return confirm(
                owner,
                stylesheets,
                lightTheme,
                accentCss,
                animations,
                Kind.DANGER,
                "power",
                i18n.t("exit.confirm.title"),
                i18n.t("exit.confirm.body"),
                i18n.t("common.cancel"),
                i18n.t("exit.confirm.action"),
                true
        );
    }

    public static boolean confirm(Stage owner,
                                  List<String> stylesheets,
                                  boolean lightTheme,
                                  String accentCss,
                                  boolean animations,
                                  Kind kind,
                                  String iconName,
                                  String title,
                                  String body,
                                  String cancelLabel,
                                  String confirmLabel,
                                  boolean dangerConfirm) {
        AtomicBoolean accepted = new AtomicBoolean(false);
        showCardDialog(owner, stylesheets, lightTheme, accentCss, animations, title, kind, iconName, body,
                cancelLabel, confirmLabel, dangerConfirm, accepted);
        return accepted.get();
    }

    public static void message(Stage owner,
                               List<String> stylesheets,
                               boolean lightTheme,
                               String accentCss,
                               boolean animations,
                               Kind kind,
                               String title,
                               String body,
                               String okLabel) {
        String iconName = switch (kind) {
            case DANGER, WARNING -> "warning";
            case INFO -> "info";
        };
        showCardDialog(owner, stylesheets, lightTheme, accentCss, animations, title, kind, iconName, body,
                null, okLabel, false, new AtomicBoolean(false));
    }

    /** Shows a custom themed modal card dialog built around GameOrbit's dialog shell. */
    public static void showCustom(Stage owner,
                                  List<String> stylesheets,
                                  boolean lightTheme,
                                  String accentCss,
                                  boolean animations,
                                  String title,
                                  Function<DialogHost, CustomContent> builder) {
        showModalCard(owner, stylesheets, lightTheme, accentCss, animations, title, builder);
    }

    /** Shows a themed single-line text prompt dialog with validation, initial focus, Enter/Escape handling and GameOrbit icons. */
    public static Optional<String> promptText(Stage owner,
                                              List<String> stylesheets,
                                              boolean lightTheme,
                                              String accentCss,
                                              boolean animations,
                                              String iconName,
                                              String title,
                                              String subtitle,
                                              String fieldLabel,
                                              String initialValue,
                                              String promptText,
                                              int maxLength,
                                              String cancelLabel,
                                              String confirmLabel) {
        AtomicReference<String> result = new AtomicReference<>(null);
        showModalCard(owner, stylesheets, lightTheme, accentCss, animations, title, host -> {
            VBox card = new VBox(16);
            card.getStyleClass().add("orbit-dialog-card");
            card.setPrefWidth(440);
            card.setMaxWidth(460);

            Runnable cancelAction = () -> {
                result.set(null);
                host.close();
            };

            HBox header = buildHeader(iconName == null ? "folder" : iconName, title, subtitle, cancelLabel, cancelAction);

            TextField field = new TextField(initialValue == null ? "" : initialValue);
            field.setId("collection-name-field");
            field.setMaxWidth(Double.MAX_VALUE);
            if (maxLength > 0) {
                field.setTextFormatter(new TextFormatter<String>(c -> c.getControlNewText().length() <= maxLength ? c : null));
            }
            if (promptText != null && !promptText.isBlank()) {
                field.setPromptText(promptText);
            }

            VBox bodyBox = new VBox(6);
            if (fieldLabel != null && !fieldLabel.isBlank()) {
                Label lbl = label(fieldLabel, "orbit-field-label");
                lbl.setLabelFor(field);
                bodyBox.getChildren().add(lbl);
            }
            bodyBox.getChildren().add(field);

            Button cancelBtn = button(cancelLabel == null || cancelLabel.isBlank() ? "Cancel" : cancelLabel, null, "quiet", cancelAction);
            cancelBtn.setId("dialog-cancel");
            cancelBtn.setCancelButton(true);

            Runnable confirmAction = () -> {
                String text = field.getText();
                if (text == null || text.isBlank()) return;
                result.set(text);
                host.close();
            };

            Button confirmBtn = button(confirmLabel == null || confirmLabel.isBlank() ? "OK" : confirmLabel, null, "primary", confirmAction);
            confirmBtn.setId("dialog-confirm");
            confirmBtn.setDefaultButton(true);
            confirmBtn.disableProperty().bind(Bindings.createBooleanBinding(
                    () -> field.getText() == null || field.getText().isBlank(), field.textProperty()));
            field.setOnAction(e -> {
                if (!confirmBtn.isDisabled()) confirmAction.run();
            });

            HBox buttons = new HBox(10, spring(), cancelBtn, confirmBtn);
            buttons.setAlignment(Pos.CENTER_RIGHT);

            card.getChildren().addAll(header, bodyBox, buttons);
            return new CustomContent(card, header, field, () -> result.set(null));
        });
        return Optional.ofNullable(result.get());
    }

    /** Builds a consistent header with icon badge, title, subtitle and optional close button. */
    public static HBox buildHeader(String iconName, String title, String subtitle, String closeTooltip, Runnable onClose) {
        StackPane badge = new StackPane(icon(iconName == null ? "info" : iconName));
        badge.getStyleClass().add("orbit-dialog-icon");

        Label titleLbl = label(title == null ? "" : title, "orbit-dialog-title");
        titleLbl.setWrapText(true);
        VBox textCol = new VBox(4, titleLbl);
        if (subtitle != null && !subtitle.isBlank()) {
            Label subLbl = label(subtitle, "orbit-dialog-body");
            subLbl.setWrapText(true);
            subLbl.setMinHeight(VBox.USE_PREF_SIZE);
            textCol.getChildren().add(subLbl);
        }
        HBox.setHgrow(textCol, Priority.ALWAYS);

        HBox header = new HBox(14, badge, textCol);
        header.setAlignment(Pos.TOP_LEFT);
        if (onClose != null) {
            Button closeBtn = button("", "close", "tool", onClose);
            closeBtn.getStyleClass().add("orbit-dialog-close");
            closeBtn.setId("dialog-close");
            if (closeTooltip != null && !closeTooltip.isBlank()) {
                closeBtn.setTooltip(new Tooltip(closeTooltip));
                closeBtn.setAccessibleText(closeTooltip);
            }
            header.getChildren().add(closeBtn);
        }
        return header;
    }

    private static void showCardDialog(Stage owner,
                                       List<String> stylesheets,
                                       boolean lightTheme,
                                       String accentCss,
                                       boolean animations,
                                       String title,
                                       Kind kind,
                                       String iconName,
                                       String body,
                                       String cancelLabel,
                                       String confirmLabel,
                                       boolean dangerConfirm,
                                       AtomicBoolean accepted) {
        showModalCard(owner, stylesheets, lightTheme, accentCss, animations, title, host -> {
            VBox card = buildCard(
                    kind, iconName, title, body, cancelLabel, confirmLabel, dangerConfirm,
                    () -> {
                        accepted.set(false);
                        host.close();
                    },
                    () -> {
                        accepted.set(true);
                        host.close();
                    }
            );
            return new CustomContent(card, card, null, () -> accepted.set(false));
        });
    }

    private static void showModalCard(Stage owner,
                                      List<String> stylesheets,
                                      boolean lightTheme,
                                      String accentCss,
                                      boolean animations,
                                      String title,
                                      Function<DialogHost, CustomContent> builder) {
        boolean transparent = Platform.isSupported(ConditionalFeature.TRANSPARENT_WINDOW);
        Stage dialog = new Stage(transparent ? StageStyle.TRANSPARENT : StageStyle.UNDECORATED);
        boolean ownerVisible = owner != null && owner.isShowing() && !owner.isIconified();
        if (ownerVisible) {
            dialog.initOwner(owner);
        } else {
            dialog.setAlwaysOnTop(true);
        }
        dialog.initModality(Modality.APPLICATION_MODAL);
        dialog.setTitle(title);
        dialog.setResizable(false);
        if (owner != null && !owner.getIcons().isEmpty()) {
            dialog.getIcons().setAll(owner.getIcons());
        }

        final AtomicBoolean closing = new AtomicBoolean(false);
        final VBox[] cardHolder = new VBox[1];
        DialogHost host = new DialogHost() {
            @Override
            public void close() {
                if (!closing.compareAndSet(false, true)) return;
                VBox card = cardHolder[0];
                if (!animations || card == null) {
                    dialog.close();
                    return;
                }
                Duration outDur = Duration.millis(110);
                FadeTransition fade = new FadeTransition(outDur, card);
                fade.setFromValue(card.getOpacity());
                fade.setToValue(0);
                ScaleTransition scale = new ScaleTransition(outDur, card);
                scale.setFromX(card.getScaleX());
                scale.setFromY(card.getScaleY());
                scale.setToX(0.96);
                scale.setToY(0.96);
                ParallelTransition pt = new ParallelTransition(fade, scale);
                pt.setInterpolator(Interpolator.EASE_IN);
                pt.setOnFinished(ev -> dialog.close());
                pt.play();
            }

            @Override
            public void resizeToFit() {
                if (!dialog.isShowing()) return;
                dialog.sizeToScene();
                clampDialogToScreen(dialog, ownerVisible ? owner : null);
            }
        };

        CustomContent content = builder.apply(host);
        VBox card = content.card();
        cardHolder[0] = card;
        if (transparent) {
            card.setEffect(new DropShadow(22, 0, 8, Color.rgb(4, 6, 16, 0.58)));
        }

        Node dragHandle = content.dragHandle() != null ? content.dragHandle() : card;
        final double[] dragOffset = new double[2];
        final boolean[] dragging = new boolean[1];
        dragHandle.setOnMousePressed(e -> {
            if (isInteractiveTarget(e.getTarget())) {
                dragging[0] = false;
                return;
            }
            dragging[0] = true;
            dragOffset[0] = e.getScreenX() - dialog.getX();
            dragOffset[1] = e.getScreenY() - dialog.getY();
        });
        dragHandle.setOnMouseDragged(e -> {
            if (!dragging[0]) return;
            dialog.setX(e.getScreenX() - dragOffset[0]);
            dialog.setY(e.getScreenY() - dragOffset[1]);
        });

        StackPane wrapper = wrapThemedCard(card, stylesheets, lightTheme, accentCss, transparent ? 18 : 0);
        Scene scene = new Scene(wrapper, transparent ? Color.TRANSPARENT : Color.TRANSPARENT);
        if (!transparent) {
            scene.setFill(lightTheme ? Color.web("#f2f3f8") : Color.web("#11141c"));
        }
        if (stylesheets != null) scene.getStylesheets().setAll(stylesheets);
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ESCAPE) {
                if (content.onCancel() != null) content.onCancel().run();
                host.close();
                e.consume();
            }
        });
        dialog.setScene(scene);

        if (animations) {
            card.setOpacity(0);
            card.setScaleX(0.96);
            card.setScaleY(0.96);
        }

        dialog.setOnShown(e -> {
            positionDialog(dialog, ownerVisible ? owner : null);
            dialog.toFront();
            dialog.requestFocus();
            if (content.initialFocus() != null) {
                Platform.runLater(() -> {
                    content.initialFocus().requestFocus();
                    if (content.initialFocus() instanceof TextField tf) tf.selectAll();
                });
            }
            if (animations) {
                Duration inDur = Duration.millis(150);
                FadeTransition fade = new FadeTransition(inDur, card);
                fade.setFromValue(0);
                fade.setToValue(1);
                ScaleTransition scale = new ScaleTransition(inDur, card);
                scale.setFromX(0.96);
                scale.setFromY(0.96);
                scale.setToX(1);
                scale.setToY(1);
                ParallelTransition pt = new ParallelTransition(fade, scale);
                pt.setInterpolator(Interpolator.EASE_OUT);
                pt.play();
            }
        });

        dialog.showAndWait();
    }

    private static boolean isInteractiveTarget(Object target) {
        if (!(target instanceof Node n)) return false;
        for (Node cur = n; cur != null; cur = cur.getParent()) {
            if (cur instanceof ButtonBase || cur instanceof TextField) return true;
        }
        return false;
    }

    private static void clampDialogToScreen(Stage dialog, Stage owner) {
        double w = dialog.getWidth();
        double h = dialog.getHeight();
        Rectangle2D vb = owner != null
                ? Screen.getScreensForRectangle(owner.getX(), owner.getY(),
                        Math.max(1, owner.getWidth()), Math.max(1, owner.getHeight()))
                        .stream().findFirst().orElse(Screen.getPrimary()).getVisualBounds()
                : Screen.getPrimary().getVisualBounds();
        dialog.setX(Math.clamp(dialog.getX(), vb.getMinX() + 6, Math.max(vb.getMinX() + 6, vb.getMaxX() - w - 6)));
        double minY = vb.getMinY() + 6;
        double maxY = Math.max(minY, vb.getMaxY() - h - 6);
        if (owner != null && owner.isShowing() && !owner.isIconified() && h <= owner.getHeight() - 12) {
            minY = Math.max(minY, owner.getY() + 6);
            maxY = Math.max(minY, Math.min(maxY, owner.getY() + owner.getHeight() - h - 6));
        }
        dialog.setY(Math.clamp(dialog.getY(), minY, maxY));
    }

    private static void positionDialog(Stage dialog, Stage owner) {
        double w = dialog.getWidth();
        double h = dialog.getHeight();
        if (owner != null) {
            double cx = owner.getX() + (owner.getWidth() - w) / 2.0;
            double cy = owner.getY() + (owner.getHeight() - h) / 2.0;
            Screen screen = Screen.getScreensForRectangle(owner.getX(), owner.getY(),
                            Math.max(1, owner.getWidth()), Math.max(1, owner.getHeight()))
                    .stream().findFirst().orElse(Screen.getPrimary());
            Rectangle2D vb = screen.getVisualBounds();
            dialog.setX(Math.clamp(cx, vb.getMinX() + 6, Math.max(vb.getMinX() + 6, vb.getMaxX() - w - 6)));
            dialog.setY(Math.clamp(cy, vb.getMinY() + 6, Math.max(vb.getMinY() + 6, vb.getMaxY() - h - 6)));
        } else {
            Rectangle2D vb = Screen.getPrimary().getVisualBounds();
            dialog.setX(vb.getMinX() + (vb.getWidth() - w) / 2.0);
            dialog.setY(vb.getMinY() + (vb.getHeight() - h) / 2.0);
        }
    }

    /** Builds a reusable card VBox (also suitable for isolated UI snapshot verification). */
    public static VBox buildCard(Kind kind,
                                 String iconName,
                                 String title,
                                 String body,
                                 String cancelLabel,
                                 String confirmLabel,
                                 boolean dangerConfirm,
                                 Runnable onCancel,
                                 Runnable onConfirm) {
        VBox card = new VBox(16);
        card.getStyleClass().add("orbit-dialog-card");
        card.setPrefWidth(420);
        card.setMaxWidth(420);

        StackPane badge = new StackPane(icon(iconName == null ? "info" : iconName));
        badge.getStyleClass().add("orbit-dialog-icon");
        if (kind == Kind.DANGER) badge.getStyleClass().add("danger");
        else if (kind == Kind.WARNING) badge.getStyleClass().add("warning");

        Label titleLbl = label(title == null ? "" : title, "orbit-dialog-title");
        titleLbl.setWrapText(true);
        Label bodyLbl = label(body == null ? "" : body, "orbit-dialog-body");
        bodyLbl.setWrapText(true);
        bodyLbl.setMinHeight(VBox.USE_PREF_SIZE);

        VBox textCol = new VBox(5, titleLbl, bodyLbl);
        HBox.setHgrow(textCol, Priority.ALWAYS);
        HBox header = new HBox(14, badge, textCol);
        header.setAlignment(Pos.TOP_LEFT);

        HBox buttons = new HBox(10, spring());
        buttons.setAlignment(Pos.CENTER_RIGHT);
        if (cancelLabel != null && !cancelLabel.isBlank()) {
            Button cancelBtn = button(cancelLabel, null, "quiet", onCancel == null ? () -> {} : onCancel);
            cancelBtn.setCancelButton(true);
            buttons.getChildren().add(cancelBtn);
        }
        Button confirmBtn = button(
                confirmLabel == null || confirmLabel.isBlank() ? "OK" : confirmLabel,
                null,
                dangerConfirm ? "danger" : "primary",
                onConfirm == null ? () -> {} : onConfirm);
        confirmBtn.setDefaultButton(!dangerConfirm);
        buttons.getChildren().add(confirmBtn);

        card.getChildren().addAll(header, buttons);
        return card;
    }

    public static StackPane wrapThemedCard(VBox card,
                                           List<String> stylesheets,
                                           boolean lightTheme,
                                           String accentCss,
                                           double padding) {
        StackPane wrapper = new StackPane(card);
        wrapper.getStyleClass().addAll("root", "orbit-dialog-wrapper");
        if (lightTheme) wrapper.getStyleClass().add("light");
        if (accentCss != null && !accentCss.isBlank()) wrapper.setStyle(accentCss);
        wrapper.setPadding(new Insets(padding));
        if (stylesheets != null && !stylesheets.isEmpty()) wrapper.getStylesheets().setAll(stylesheets);
        return wrapper;
    }

    /** Applies consistent theme styling to remaining Form Dialogs (combo/text dialogs). */
    public static void styleStandardDialog(javafx.scene.control.Dialog<?> dialog,
                                           Stage owner,
                                           List<String> stylesheets,
                                           boolean lightTheme,
                                           String accentCss) {
        if (owner != null) dialog.initOwner(owner);
        var pane = dialog.getDialogPane();
        if (stylesheets != null) pane.getStylesheets().setAll(stylesheets);
        pane.getStyleClass().remove("light");
        if (lightTheme) pane.getStyleClass().add("light");
        if (accentCss != null && !accentCss.isBlank()) pane.setStyle(accentCss);
        pane.applyCss();
        dialog.setOnShown(ev -> {
            if (!lightTheme && pane.getScene() != null && pane.getScene().getWindow() instanceof Stage s) {
                s.getIcons().setAll(owner == null ? List.<javafx.scene.image.Image>of() : owner.getIcons());
            }
            if (dialog.getTitle() != null && !dialog.getTitle().isBlank()) {
                // Reuses the native DWM theming for standard form dialogs too!
                try {
                    Class.forName("br.com.gameorbit.WindowsCaption")
                            .getDeclaredMethod("apply", String.class, boolean.class, String.class)
                            .invoke(null, dialog.getTitle(), lightTheme, "#929cff");
                } catch (Throwable ignored) {
                }
            }
        });
    }
}
