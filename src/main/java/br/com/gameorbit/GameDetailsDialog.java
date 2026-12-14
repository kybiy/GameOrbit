package br.com.gameorbit;

import javafx.scene.control.*;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import static br.com.gameorbit.ui.Ui.label;

/**
 * Edits the details shown for a game (Beta 6): display name, genre, description, developer, publisher and year.
 * They are stored apart from the detected record, so rescans never overwrite them; "Restore detected details"
 * removes them. The detected name stays visible as the reference.
 */
final class GameDetailsDialog {
    private GameDetailsDialog() {}

    static void edit(MainWindow app, Game g) {
        if (g == null) return;
        GameMetadata m = app.library.metadata(g.id());
        Dialog<ButtonType> d = new Dialog<>();
        d.setTitle(app.i18n.t("details.edit.title"));
        d.setHeaderText(app.i18n.t("details.edit.header", g.name()));
        ButtonType restore = new ButtonType(app.i18n.t("details.edit.restore"), ButtonBar.ButtonData.LEFT);
        d.getDialogPane().getButtonTypes().addAll(restore, ButtonType.CANCEL, ButtonType.OK);
        app.actions.style(d);

        TextField name = field(m.displayName(), GameMetadata.MAX_TEXT);
        name.setPromptText(g.name());
        TextField genre = field(m.genre(), GameMetadata.MAX_TEXT);
        TextField developer = field(m.developer(), GameMetadata.MAX_TEXT);
        TextField publisher = field(m.publisher(), GameMetadata.MAX_TEXT);
        TextField year = field(m.releaseYear() == 0 ? "" : Integer.toString(m.releaseYear()), 4);
        year.setTextFormatter(new TextFormatter<String>(c -> c.getControlNewText().matches("\\d{0,4}") ? c : null));
        year.setPromptText("2024");
        TextArea description = new TextArea(m.description());
        description.setWrapText(true);
        description.setPrefRowCount(5);
        description.setTextFormatter(new TextFormatter<String>(c -> c.getControlNewText().length() <= GameMetadata.MAX_DESCRIPTION ? c : null));

        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(8);
        int r = 0;
        grid.addRow(r++, label(app.i18n.t("details.edit.name"), "setting-name"), name);
        grid.addRow(r++, label(app.i18n.t("details.edit.genre"), "setting-name"), genre);
        grid.addRow(r++, label(app.i18n.t("details.edit.developer"), "setting-name"), developer);
        grid.addRow(r++, label(app.i18n.t("details.edit.publisher"), "setting-name"), publisher);
        grid.addRow(r++, label(app.i18n.t("details.edit.year"), "setting-name"), year);
        GridPane.setHgrow(name, Priority.ALWAYS);
        Label note = label(app.i18n.t("details.edit.note"), "muted");
        note.setWrapText(true);
        VBox content = new VBox(10, grid, label(app.i18n.t("details.edit.description"), "setting-name"), description, note);
        content.setPrefWidth(520);
        d.getDialogPane().setContent(content);
        Button invalidYear = (Button) d.getDialogPane().lookupButton(ButtonType.OK);
        invalidYear.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(() -> {
            String y = year.getText();
            if (y.isEmpty()) return false;
            int v = Integer.parseInt(y);
            return v < 1950 || v > 2100;
        }, year.textProperty()));

        d.showAndWait().ifPresent(b -> {
            GameMetadata next;
            if (b == restore) next = GameMetadata.empty(g.id());
            else if (b == ButtonType.OK) next = new GameMetadata(g.id(), name.getText(), genre.getText(), description.getText(),
                    developer.getText(), publisher.getText(), year.getText().isEmpty() ? 0 : Integer.parseInt(year.getText()));
            else return;
            app.library.setMetadata(next);
            app.shelfArtworkChanged(); // tiles show the new name
            app.changed();
        });
    }

    private static TextField field(String value, int max) {
        TextField f = new TextField(value);
        f.setTextFormatter(new TextFormatter<String>(c -> c.getControlNewText().length() <= max ? c : null));
        return f;
    }
}
