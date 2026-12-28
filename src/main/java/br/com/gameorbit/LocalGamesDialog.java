package br.com.gameorbit;

import br.com.gameorbit.localgames.GameEngine;
import br.com.gameorbit.localgames.LocalCandidate;
import br.com.gameorbit.localgames.LocalGameDetector;
import br.com.gameorbit.localgames.LocalGameService;
import br.com.gameorbit.service.i18n.LocalizationService;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.concurrent.atomic.AtomicBoolean;

import static br.com.gameorbit.ui.Ui.*;

/**
 * Review of the local games the detector found: accept (with a corrected name or executable), reject or
 * leave for later. The scan runs only when this dialog opens or the user asks again, can be stopped, and
 * never touches the library until the user confirms (except automatic mode, for high confidence only).
 */
final class LocalGamesDialog {
    private final MainWindow app;
    private final LocalGameService service;
    private final LocalizationService i18n;
    private final VBox rows = new VBox(8);
    private final Label status = label("", "muted");
    private final ProgressIndicator spinner = new ProgressIndicator();
    private final Button scan, stop, add, reject, report;
    private volatile LocalGameDetector.Result lastResult;
    private final AtomicBoolean cancel = new AtomicBoolean();
    private final List<Row> current = new ArrayList<>();
    private Dialog<Void> dialog;

    record Row(LocalCandidate candidate, CheckBox pick, TextField name, ComboBox<Path> exe, VBox node) {}

    LocalGamesDialog(MainWindow app, LocalGameService service) {
        this.app = app;
        this.service = service;
        this.i18n = app.i18n;
        scan = button(i18n.t("local.detect.scan"), "refresh", "quiet", this::startScan);
        stop = button(i18n.t("local.detect.stop"), "close", "quiet", () -> cancel.set(true));
        add = button(i18n.t("local.detect.add"), "add", "primary", this::addSelected);
        report = button(i18n.t("local.detect.report"), "diagnostics", "quiet", this::saveReport);
        report.setTooltip(new Tooltip(i18n.t("local.detect.report.tip")));
        report.setDisable(true);
        reject = button(i18n.t("local.detect.reject"), "close", "quiet", this::rejectSelected);
        spinner.setPrefSize(18, 18);
        spinner.setMaxSize(18, 18);
    }

    Dialog<Void> show() {
        dialog = new Dialog<>();
        dialog.initOwner(app.stage);
        dialog.setTitle(i18n.t("local.detect.title"));
        dialog.getDialogPane().getButtonTypes().add(new ButtonType(i18n.t("local.detect.close"), javafx.scene.control.ButtonBar.ButtonData.CANCEL_CLOSE));
        Label intro = label(i18n.t("local.detect.intro"), "muted");
        intro.setWrapText(true);
        status.setWrapText(true);
        status.setMinWidth(0);
        HBox.setHgrow(status, Priority.ALWAYS);
        HBox bar = row(8, spinner, status, spring(), report, scan, stop);
        bar.setAlignment(Pos.CENTER_LEFT);
        ScrollPane scroll = new ScrollPane(rows);
        scroll.setFitToWidth(true);
        scroll.setPrefViewportHeight(320);
        scroll.setPrefViewportWidth(720);
        HBox actions = row(8, add, reject);
        VBox content = new VBox(10, intro, bar, scroll, actions);
        content.setPadding(new Insets(6));
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().getStyleClass().add("local-games-dialog");
        dialog.setOnHidden(e -> cancel.set(true));
        dialog.show();
        startScan();
        return dialog;
    }

    private void startScan() {
        cancel.set(false);
        rows.getChildren().clear();
        current.clear();
        spinner.setVisible(true);
        stop.setVisible(true);
        stop.setManaged(true);
        scan.setDisable(true);
        add.setDisable(true);
        reject.setDisable(true);
        status.setText(i18n.t("local.detect.scanning"));
        app.work(() -> {
            LocalGameDetector.Result r = service.scan(cancel::get);
            List<Game> auto = service.autoAccept(r);
            Platform.runLater(() -> showResult(r, auto));
        });
    }

    private void showResult(LocalGameDetector.Result r, List<Game> auto) {
        lastResult = r;
        report.setDisable(false);
        spinner.setVisible(false);
        stop.setVisible(false);
        stop.setManaged(false);
        scan.setDisable(false);
        List<String> autoKeys = auto.stream().map(g -> br.com.gameorbit.localgames.GameIdentity.key(g.executable())).toList();
        for (LocalCandidate c : r.candidates()) {
            if (autoKeys.contains(c.identityKey())) continue;
            Row row = candidateRow(c);
            current.add(row);
            rows.getChildren().add(row.node());
        }
        add.setDisable(current.isEmpty());
        reject.setDisable(current.isEmpty());
        if (!auto.isEmpty()) {
            app.changed();
            app.message(i18n.plural("local.detect.added", auto.size(), auto.size()));
        }
        var s = r.stats();
        if (service.mode() == LocalGameService.Mode.OFF) {
            status.setText(i18n.t("local.detect.off"));
        } else if (current.isEmpty()) {
            status.setText(i18n.t("local.detect.none"));
        } else {
            status.setText(i18n.plural("local.detect.summary", current.size(), current.size(), s.known(), s.helpers() + s.excluded() + s.rejected(),
                    String.format(java.util.Locale.ROOT, "%.1f", s.millis() / 1000.0)) + (s.cancelled() ? "\n" + i18n.t("local.detect.cancelled") : ""));
        }
    }

    private Row candidateRow(LocalCandidate c) {
        CheckBox pick = new CheckBox();
        pick.setSelected(c.confidence() == LocalCandidate.Confidence.HIGH);
        pick.setAccessibleText(c.displayName());
        TextField name = new TextField(c.displayName());
        name.setAccessibleText(i18n.t("local.detect.name"));
        HBox.setHgrow(name, Priority.ALWAYS);
        ComboBox<Path> exe = new ComboBox<>();
        exe.getItems().add(c.exe());
        exe.getItems().addAll(c.alternatives());
        exe.setValue(c.exe());
        exe.setConverter(new StringConverter<>() {
            @Override public String toString(Path p) { return p == null ? "" : p.getFileName().toString(); }
            @Override public Path fromString(String s) { return null; }
        });
        exe.setTooltip(new Tooltip(i18n.t("local.detect.exe")));
        exe.setAccessibleText(i18n.t("local.detect.exe"));
        exe.setMinWidth(150);
        Label chip = label(keyed("local.detect.confidence.", c.confidence().name()), c.confidence() == LocalCandidate.Confidence.HIGH ? "storage-chip-info" : "storage-chip");
        chip.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        Label path = label(c.installDir().toString(), "muted");
        path.setTooltip(new Tooltip(c.launcher().map(l -> l + "\n").orElse("") + c.exe()));
        path.setMinWidth(0);
        String reasons = c.reasons().stream().map(r -> keyed("local.detect.signal.", r.name())).collect(Collectors.joining(", "));
        String engine = c.engine().map(GameEngine::name).map(n -> keyed("local.detect.engine.", n) + " · ").orElse("");
        Label why = label(i18n.t("local.detect.reasons", engine + reasons), "muted");
        why.setWrapText(true);
        VBox center = new VBox(3, row(8, name, exe), path, why);
        HBox.setHgrow(center, Priority.ALWAYS);
        center.setMinWidth(0);
        VBox node = new VBox(4, row(10, pick, center, chip));
        ((HBox) node.getChildren().get(0)).setAlignment(Pos.CENTER_LEFT);
        if (!c.relinkGameId().isEmpty()) {
            Game old = app.library.get(c.relinkGameId());
            Label relink = label(i18n.t("local.detect.relink", old == null ? c.relinkGameId() : old.name()), "muted");
            relink.setWrapText(true);
            node.getChildren().add(relink);
            name.setDisable(true);
            exe.setDisable(true);
        }
        node.getStyleClass().add("storage-cache-row");
        return new Row(c, pick, name, exe, node);
    }

    private void saveReport() {
        LocalGameDetector.Result r = lastResult;
        if (r == null) return;
        javafx.stage.FileChooser fc = new javafx.stage.FileChooser();
        fc.setInitialFileName("gameorbit-local-detection-report.txt");
        fc.getExtensionFilters().add(new javafx.stage.FileChooser.ExtensionFilter("Text", "*.txt"));
        java.io.File f = fc.showSaveDialog(dialog == null ? app.stage : dialog.getDialogPane().getScene().getWindow());
        if (f == null) return;
        try {
            java.nio.file.Files.writeString(f.toPath(), br.com.gameorbit.localgames.LocalDetectionReport.build(r, br.com.gameorbit.service.update.AppVersion.CURRENT,
                    br.com.gameorbit.localgames.LocalDetectionReport.redactor(System::getenv)));
            app.message(i18n.t("local.detect.report.saved", f.getName()));
        } catch (java.io.IOException e) {
            app.message(i18n.t("local.detect.report.failed"));
        }
    }

    private String keyed(String prefix, String name) {
        return i18n.t(prefix + name);
    }

    private List<Row> selected() {
        return current.stream().filter(r -> r.pick().isSelected()).toList();
    }

    private void addSelected() {
        List<Row> picked = selected();
        if (picked.isEmpty()) return;
        int added = 0;
        for (Row r : picked) {
            LocalCandidate c = r.candidate();
            if (!c.relinkGameId().isEmpty()) {
                Game g = service.relink(c);
                if (g != null) app.message(i18n.t("local.detect.relinked", g.name()));
            } else {
                service.accept(c, r.name().getText(), r.exe().getValue());
                added++;
            }
            remove(r);
        }
        app.changed();
        if (added > 0) app.message(i18n.plural("local.detect.added", added, added));
    }

    private void rejectSelected() {
        List<Row> picked = selected();
        for (Row r : picked) {
            service.reject(r.candidate());
            remove(r);
        }
        if (!picked.isEmpty()) app.message(i18n.plural("local.detect.rejected", picked.size(), picked.size()));
    }

    private void remove(Row r) {
        current.remove(r);
        rows.getChildren().remove(r.node());
        add.setDisable(current.isEmpty());
        reject.setDisable(current.isEmpty());
        if (current.isEmpty()) status.setText(i18n.t("local.detect.none"));
    }

    /** Test access. */
    List<Row> rowsForTest() {
        return List.copyOf(current);
    }
}
