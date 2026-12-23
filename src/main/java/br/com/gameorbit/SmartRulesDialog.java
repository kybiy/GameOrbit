package br.com.gameorbit;

import br.com.gameorbit.SmartRules.Field;
import br.com.gameorbit.SmartRules.Rule;
import br.com.gameorbit.ui.GameOrbitDialog;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.StringConverter;

import java.time.Instant;
import java.time.ZoneId;
import java.util.*;
import java.util.function.Function;

import static br.com.gameorbit.ui.Ui.*;

/**
 * Editor of a smart collection (Beta 6): rules joined by AND ("all") or OR ("any"), sort, conditional
 * period selector and an optional limit. The number of matching games is shown while editing; the collection
 * is evaluated again only when the library, sessions or rules change (no polling).
 */
final class SmartRulesDialog {
    private SmartRulesDialog() {}

    /** @param existing the collection to edit, or null to create one */
    static void edit(MainWindow app, GameCollection existing) {
        SmartRules start = existing == null
                ? SmartRules.of(true, SmartRules.Sort.NAME, "30", 0, new Rule(Field.PLATFORM, "is", "Steam"))
                : SmartRules.parse(existing.rules());
        String title = app.i18n.t(existing == null ? "collections.dialog.smart.new.title" : "collections.dialog.smart.edit.title");

        app.actions.showCustomDialog(title, host -> {
            VBox card = new VBox(14);
            card.getStyleClass().addAll("orbit-dialog-card", "smart-dialog-card");
            card.setPrefWidth(700);
            card.setMaxWidth(740);

            Runnable cancelAction = host::close;
            HBox header = GameOrbitDialog.buildHeader(
                    "filter",
                    title,
                    app.i18n.t("collections.dialog.smart.subtitle"),
                    app.i18n.t("common.cancel"),
                    cancelAction
            );

            TextField name = new TextField(existing == null ? app.i18n.t("collections.smart.defaultName") : existing.name());
            name.setId("smart-name");
            name.setPromptText(app.i18n.t("collections.name.placeholder"));
            name.setMaxWidth(Double.MAX_VALUE);
            name.setTextFormatter(new TextFormatter<String>(c -> c.getControlNewText().length() <= GameCollection.MAX_NAME ? c : null));

            ComboBox<Boolean> match = new ComboBox<>();
            match.setId("smart-match");
            match.getItems().setAll(true, false);
            match.setValue(start.matchAll());
            match.setMaxWidth(Double.MAX_VALUE);
            match.setConverter(conv(v -> app.i18n.t(v ? "collections.rules.all" : "collections.rules.any")));

            ComboBox<SmartRules.Sort> sort = new ComboBox<>();
            sort.setId("smart-sort");
            sort.getItems().setAll(SmartRules.Sort.values());
            sort.setValue(start.sort());
            sort.setMaxWidth(Double.MAX_VALUE);
            sort.setConverter(conv(s -> app.i18n.t(sortKey(s))));

            ComboBox<String> period = new ComboBox<>();
            period.setId("smart-period");
            period.getItems().setAll(PERIODS);
            period.setValue(start.period());
            period.setMaxWidth(Double.MAX_VALUE);
            period.setConverter(conv(p -> app.i18n.t(periodKey(p))));
            period.setTooltip(new Tooltip(app.i18n.t("collections.rules.period.tip")));

            Spinner<Integer> limit = new Spinner<>(0, SmartRules.MAX_LIMIT, start.limit());
            limit.setId("smart-limit");
            limit.setEditable(true);
            limit.setPrefWidth(116);
            limit.setMinWidth(104);
            limit.getEditor().focusedProperty().addListener((o, was, now) -> {
                if (!now) commitSpinner(limit);
            });

            Label limitHint = label("", "muted");
            limitHint.setId("smart-limit-hint");
            HBox limitBox = row(10, limit, limitHint);

            Label periodLbl = label(app.i18n.t("collections.rules.period"), "orbit-field-label");
            VBox periodBox = new VBox(5, periodLbl, period);
            periodBox.setId("smart-period-box");

            GridPane settingsGrid = new GridPane();
            settingsGrid.setHgap(14);
            settingsGrid.setVgap(10);
            ColumnConstraints c1 = new ColumnConstraints();
            c1.setPercentWidth(50);
            c1.setHgrow(Priority.ALWAYS);
            ColumnConstraints c2 = new ColumnConstraints();
            c2.setPercentWidth(50);
            c2.setHgrow(Priority.ALWAYS);
            settingsGrid.getColumnConstraints().addAll(c1, c2);

            VBox nameBox = new VBox(5, label(app.i18n.t("collections.name"), "orbit-field-label"), name);
            VBox matchBox = new VBox(5, label(app.i18n.t("collections.rules.match"), "orbit-field-label"), match);
            VBox sortBox = new VBox(5, label(app.i18n.t("collections.rules.sort"), "orbit-field-label"), sort);
            VBox limitCol = new VBox(5, label(app.i18n.t("collections.rules.limit"), "orbit-field-label"), limitBox);

            settingsGrid.add(nameBox, 0, 0, 2, 1);
            settingsGrid.add(matchBox, 0, 1);
            settingsGrid.add(sortBox, 1, 1);
            settingsGrid.add(limitCol, 0, 2);
            settingsGrid.add(periodBox, 1, 2);

            VBox settingsSection = new VBox(settingsGrid);
            settingsSection.getStyleClass().add("smart-section-card");

            VBox rules = new VBox(8);
            rules.setId("smart-rules");
            ScrollPane rulesScroll = new ScrollPane(rules);
            rulesScroll.setId("smart-rules-scroll");
            rulesScroll.getStyleClass().add("smart-rules-scroll");
            rulesScroll.setFitToWidth(true);
            rulesScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
            rulesScroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);

            Label emptyHint = label(app.i18n.t("collections.rules.emptyHint"), "muted");
            emptyHint.setId("smart-rules-empty");
            emptyHint.setWrapText(true);

            List<RuleRow> rows = new ArrayList<>();
            Button addRule = button(app.i18n.t("collections.rules.add"), "add", "quiet", () -> {});
            addRule.setId("smart-add-rule");

            Label result = label("", "smart-result-count");
            result.setId("smart-result");
            Label autoNote = label(app.i18n.t("collections.rules.autoUpdate"), "muted");
            autoNote.setId("smart-auto-note");
            autoNote.setWrapText(true);

            var ctx = app.library.smartContext(Instant.now(), ZoneId.systemDefault());
            var history = new SmartRules.History(ctx);
            Runnable[] update = new Runnable[1];

            Function<Void, SmartRules> current = v -> new SmartRules(
                    Boolean.TRUE.equals(match.getValue()),
                    rows.stream().map(RuleRow::rule).toList(),
                    sort.getValue(),
                    period.getValue(),
                    limit.getValue() == null ? 0 : limit.getValue());

            Runnable syncLayout = () -> {
                boolean needsPeriod = sort.getValue() == SmartRules.Sort.PERIOD
                        || rows.stream().anyMatch(r -> r.field.getValue() == Field.PERIOD_HOURS);
                boolean periodChanged = periodBox.isVisible() != needsPeriod;
                periodBox.setVisible(needsPeriod);
                periodBox.setManaged(needsPeriod);

                boolean empty = rows.isEmpty();
                emptyHint.setVisible(empty);
                emptyHint.setManaged(empty);
                rulesScroll.setVisible(!empty);
                rulesScroll.setManaged(!empty);
                if (!empty) {
                    double vh = Math.min(208, rows.size() * 48.0 + Math.max(0, rows.size() - 1) * 8.0 + 4.0);
                    rulesScroll.setMinHeight(Region.USE_PREF_SIZE);
                    rulesScroll.setPrefViewportHeight(vh);
                    rulesScroll.setMaxHeight(212);
                }
                addRule.setDisable(rows.size() >= SmartRules.MAX_RULES);
                if (periodChanged || !empty || empty) {
                    Platform.runLater(host::resizeToFit);
                }
            };

            update[0] = () -> {
                int lim = limit.getValue() == null ? 0 : limit.getValue();
                limitHint.setText(lim <= 0
                        ? app.i18n.t("collections.rules.limit.unlimited")
                        : app.i18n.t(lim == 1 ? "collections.rules.limit.one" : "collections.rules.limit.many", lim));
                int n = current.apply(null).evaluate(ctx, history).size();
                result.setText(app.i18n.t(n == 1 ? "collections.rules.result.one" : "collections.rules.result.many", n));
            };

            Function<Rule, RuleRow> addRow = r -> {
                RuleRow row = new RuleRow(app, r, () -> {
                    syncLayout.run();
                    update[0].run();
                });
                row.remove.setOnAction(e -> {
                    rows.remove(row);
                    rules.getChildren().remove(row.box);
                    syncLayout.run();
                    update[0].run();
                });
                rows.add(row);
                rules.getChildren().add(row.box);
                return row;
            };
            start.rules().forEach(addRow::apply);

            addRule.setOnAction(e -> {
                if (rows.size() < SmartRules.MAX_RULES) {
                    RuleRow added = addRow.apply(new Rule(Field.INSTALL, "is", "installed"));
                    syncLayout.run();
                    update[0].run();
                    Platform.runLater(() -> {
                        rulesScroll.setVvalue(1.0);
                        added.field.requestFocus();
                    });
                }
            });

            match.setOnAction(e -> update[0].run());
            sort.setOnAction(e -> {
                syncLayout.run();
                update[0].run();
            });
            period.setOnAction(e -> update[0].run());
            limit.valueProperty().addListener((o, a, b) -> update[0].run());

            syncLayout.run();
            update[0].run();

            HBox rulesHeader = row(8, label(app.i18n.t("collections.rules.title"), "smart-section-title"), spring(), addRule);
            VBox rulesSection = new VBox(8, rulesHeader, emptyHint, rulesScroll);

            Button cancelBtn = button(app.i18n.t("common.cancel"), null, "quiet", cancelAction);
            cancelBtn.setId("dialog-cancel");
            cancelBtn.setCancelButton(true);

            boolean[] saved = new boolean[1]; // the card stays clickable while it fades out
            Runnable saveAction = () -> {
                if (saved[0]) return;
                commitSpinner(limit);
                String n = GameCollection.cleanName(name.getText());
                if (n.isEmpty()) return;
                saved[0] = true;
                String encoded = current.apply(null).encode();
                String id;
                if (existing == null) {
                    id = app.library.createCollection(n, GameCollection.Kind.SMART, "filter",
                            GameCollection.COLORS.get(app.library.collections().size() % GameCollection.COLORS.size()), encoded).id();
                } else {
                    id = existing.id();
                    app.library.renameCollection(id, n);
                    app.library.setCollectionRules(id, encoded);
                }
                app.collections.changed();
                app.navigate(Page.collection(id));
                host.close();
            };

            String confirmLabel = app.i18n.t(existing == null ? "collections.dialog.create" : "common.save");
            Button confirmBtn = button(confirmLabel, null, "primary", saveAction);
            confirmBtn.setId("dialog-confirm");
            confirmBtn.setDefaultButton(true);
            confirmBtn.disableProperty().bind(Bindings.createBooleanBinding(
                    () -> name.getText() == null || name.getText().isBlank(), name.textProperty()));
            name.setOnAction(e -> {
                if (!confirmBtn.isDisabled()) saveAction.run();
            });

            VBox summaryBox = new VBox(2, result, autoNote);
            HBox.setHgrow(summaryBox, Priority.ALWAYS);
            HBox footer = new HBox(12, summaryBox, cancelBtn, confirmBtn);
            footer.setAlignment(Pos.CENTER_LEFT);
            footer.getStyleClass().add("smart-dialog-footer");

            card.getChildren().addAll(header, settingsSection, rulesSection, footer);
            return new GameOrbitDialog.CustomContent(card, header, name, null);
        });
    }

    private static void commitSpinner(Spinner<Integer> spinner) {
        if (spinner.getValueFactory() == null) return;
        String text = spinner.getEditor().getText();
        if (text == null || text.isBlank()) {
            spinner.getValueFactory().setValue(0);
            spinner.getEditor().setText("0");
            return;
        }
        try {
            int parsed = Math.clamp(Integer.parseInt(text.strip()), 0, SmartRules.MAX_LIMIT);
            spinner.getValueFactory().setValue(parsed);
            spinner.getEditor().setText(Integer.toString(parsed));
        } catch (NumberFormatException ignored) {
            Integer cur = spinner.getValue();
            spinner.getEditor().setText(Integer.toString(cur == null ? 0 : cur));
        }
    }

    private static <T> StringConverter<T> conv(Function<T, String> f) {
        return new StringConverter<>() {
            @Override public String toString(T t) { return t == null ? "" : f.apply(t); }
            @Override public T fromString(String s) { return null; }
        };
    }

    static final List<String> PERIODS = List.of("7", "30", "month");
    static final List<String> INSTALL_VALUES = List.of("installed", "unavailable", "notInstalled", "unverified");

    static List<String> ops(Field f) {
        return switch (f) {
            case PLATFORM, INSTALL, FAVORITE, PLAYED -> List.of("is", "not");
            case HOURS, PERIOD_HOURS -> List.of("gt", "lt");
            case LAST_PLAYED -> List.of("within", "before", "never");
            case ADDED -> List.of("within");
            case NAME, GENRE -> List.of("contains", "notContains");
        };
    }

    // Keys built from values; every one of them is listed by dynamicKeys() and checked by a test.
    static String sortKey(SmartRules.Sort s) { return "collections.sort." + s.name().toLowerCase(Locale.ROOT); }
    static String periodKey(String p) { return "collections.period." + p; }
    static String fieldKey(Field f) { return "collections.field." + f.name().toLowerCase(Locale.ROOT); }
    static String fieldTipKey(Field f) { return "collections.field." + f.name().toLowerCase(Locale.ROOT) + ".tip"; }
    static String opKey(String o) { return "collections.op." + o; }
    static String installKey(String v) { return "collections.install." + v; }

    static Set<String> dynamicKeys() {
        Set<String> keys = new TreeSet<>();
        for (SmartRules.Sort s : SmartRules.Sort.values()) keys.add(sortKey(s));
        for (String p : PERIODS) keys.add(periodKey(p));
        for (Field f : Field.values()) {
            keys.add(fieldKey(f));
            keys.add(fieldTipKey(f));
            for (String o : ops(f)) keys.add(opKey(o));
        }
        for (String v : INSTALL_VALUES) keys.add(installKey(v));
        for (String i : GameCollection.ICONS) keys.add(CollectionsUi.iconKey(i));
        return keys;
    }

    /** One rule card: field, operator, value controls and a trash remove button. */
    private static final class RuleRow {
        final HBox box = new HBox(8);
        final ComboBox<Field> field = new ComboBox<>();
        final ComboBox<String> op = new ComboBox<>();
        final ComboBox<String> choice = new ComboBox<>();
        final TextField text = new TextField();
        final Region spacer = spring();
        final Button remove;
        private final MainWindow app;
        private final Runnable changed;
        private boolean building;

        RuleRow(MainWindow app, Rule r, Runnable changed) {
            this.app = app;
            this.changed = changed;
            box.getStyleClass().add("smart-rule-row");
            box.setAlignment(Pos.CENTER_LEFT);

            if (r.field() == Field.PLAYED) {
                field.getItems().add(Field.PLAYED);
            }
            field.getItems().addAll(SmartRules.SELECTABLE_FIELDS);
            field.setConverter(conv(f -> app.i18n.t(fieldKey(f))));
            field.setPrefWidth(176);
            field.setMinWidth(156);

            op.setConverter(conv(o -> app.i18n.t(opKey(o))));
            op.setPrefWidth(170);
            op.setMinWidth(145);

            choice.setConverter(conv(this::choiceName));
            choice.setMaxWidth(Double.MAX_VALUE);
            choice.setMinWidth(120);
            HBox.setHgrow(choice, Priority.ALWAYS);

            text.setMaxWidth(Double.MAX_VALUE);
            text.setMinWidth(120);
            HBox.setHgrow(text, Priority.ALWAYS);

            remove = tool(app.i18n.t("collections.rules.remove"), "trash", () -> {});
            remove.getStyleClass().add("smart-rule-remove");
            remove.setAccessibleText(app.i18n.t("collections.rules.remove"));

            box.getChildren().addAll(field, op, choice, text, spacer, remove);
            field.setValue(r.field());
            fill(r.field(), r.op(), r.value());
            updateFieldTooltip(r.field());

            field.setOnAction(e -> {
                if (!building) {
                    Field chosen = field.getValue();
                    if (chosen != Field.PLAYED) field.getItems().remove(Field.PLAYED);
                    fill(chosen, null, null);
                    updateFieldTooltip(chosen);
                    changed.run();
                }
            });
            op.setOnAction(e -> { if (!building) { showValue(); changed.run(); } });
            choice.setOnAction(e -> { if (!building) changed.run(); });
            text.textProperty().addListener((o, a, b) -> { if (!building) changed.run(); });
        }

        private void updateFieldTooltip(Field f) {
            if (f == null) return;
            field.setTooltip(new Tooltip(app.i18n.t(fieldTipKey(f))));
        }

        private String choiceName(String v) {
            return switch (field.getValue()) {
                case PLATFORM -> app.i18n.platformName(v);
                case INSTALL -> app.i18n.t(installKey(v));
                default -> app.i18n.t(Boolean.parseBoolean(v) ? "common.yes" : "common.no");
            };
        }

        private void fill(Field f, String opValue, String value) {
            building = true;
            try {
                List<String> ops = ops(f);
                op.getItems().setAll(ops);
                op.setValue(opValue != null && ops.contains(opValue) ? opValue : ops.getFirst());
                List<String> choices = switch (f) {
                    case PLATFORM -> MainWindow.PLATFORMS;
                    case INSTALL -> INSTALL_VALUES;
                    case FAVORITE, PLAYED -> List.of("true", "false");
                    default -> List.of();
                };
                choice.getItems().setAll(choices);
                if (!choices.isEmpty()) choice.setValue(value != null && choices.contains(value) ? value : choices.getFirst());
                text.setText(choices.isEmpty() ? (value != null ? value : switch (f) {
                    case HOURS, PERIOD_HOURS -> "1";
                    case LAST_PLAYED, ADDED -> "30";
                    default -> "";
                }) : "");
                text.setPromptText(app.i18n.t(switch (f) {
                    case HOURS, PERIOD_HOURS -> "collections.value.hours";
                    case LAST_PLAYED, ADDED -> "collections.value.days";
                    default -> "collections.value.text";
                }));
                showValue();
            } finally {
                building = false;
            }
        }

        private void showValue() {
            boolean usesChoice = !choice.getItems().isEmpty();
            boolean noValue = "never".equals(op.getValue());
            choice.setVisible(usesChoice);
            choice.setManaged(usesChoice);
            text.setVisible(!usesChoice && !noValue);
            text.setManaged(!usesChoice && !noValue);
            spacer.setVisible(noValue);
            spacer.setManaged(noValue);
        }

        Rule rule() {
            String value = !choice.getItems().isEmpty() ? choice.getValue() : text.getText();
            return new Rule(field.getValue(), op.getValue(), value);
        }
    }
}
