package br.com.gameorbit;

import br.com.gameorbit.SmartRules.Field;
import br.com.gameorbit.SmartRules.Rule;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.StringConverter;

import java.time.Instant;
import java.time.ZoneId;
import java.util.*;
import java.util.function.Function;

import static br.com.gameorbit.ui.Ui.*;

/**
 * Editor of a smart collection (Beta 6): rules joined by AND ("all") or OR ("any"), sort, period of the
 * "hours in period" rule and an optional limit. The number of matching games is shown while editing; the
 * collection is evaluated again only when the library, sessions or rules change (no polling).
 */
final class SmartRulesDialog {
    private SmartRulesDialog() {}

    /** @param existing the collection to edit, or null to create one */
    static void edit(MainWindow app, GameCollection existing) {
        SmartRules start = existing == null
                ? SmartRules.of(true, SmartRules.Sort.NAME, "30", 0, new Rule(Field.PLATFORM, "is", "Steam"))
                : SmartRules.parse(existing.rules());
        Dialog<ButtonType> d = new Dialog<>();
        String title = app.i18n.t(existing == null ? "collections.new.smart" : "collections.menu.rules");
        d.setTitle(title);
        d.setHeaderText(title);
        d.getDialogPane().getButtonTypes().addAll(ButtonType.CANCEL, ButtonType.OK);
        app.actions.style(d);

        TextField name = new TextField(existing == null ? app.i18n.t("collections.smart.defaultName") : existing.name());
        name.setTextFormatter(new TextFormatter<String>(c -> c.getControlNewText().length() <= GameCollection.MAX_NAME ? c : null));
        ComboBox<Boolean> match = new ComboBox<>();
        match.getItems().setAll(true, false);
        match.setValue(start.matchAll());
        match.setConverter(conv(v -> app.i18n.t(v ? "collections.rules.all" : "collections.rules.any")));
        ComboBox<SmartRules.Sort> sort = new ComboBox<>();
        sort.getItems().setAll(SmartRules.Sort.values());
        sort.setValue(start.sort());
        sort.setConverter(conv(s -> app.i18n.t(sortKey(s))));
        ComboBox<String> period = new ComboBox<>();
        period.getItems().setAll(PERIODS);
        period.setValue(start.period());
        period.setConverter(conv(p -> app.i18n.t(periodKey(p))));
        Spinner<Integer> limit = new Spinner<>(0, SmartRules.MAX_LIMIT, start.limit());
        limit.setEditable(true);
        limit.setPrefWidth(90);
        Label result = label("", "muted");
        result.setId("smart-result");
        name.setId("smart-name");
        match.setId("smart-match");
        sort.setId("smart-sort");
        period.setId("smart-period");
        limit.setId("smart-limit");

        VBox rules = new VBox(6);
        rules.setId("smart-rules");
        List<RuleRow> rows = new ArrayList<>();
        Runnable[] update = new Runnable[1];
        Function<Rule, RuleRow> addRow = r -> {
            RuleRow row = new RuleRow(app, r, () -> update[0].run());
            row.remove.setOnAction(e -> { rows.remove(row); rules.getChildren().remove(row.box); update[0].run(); });
            rows.add(row);
            rules.getChildren().add(row.box);
            return row;
        };
        start.rules().forEach(addRow::apply);
        Button addRule = button(app.i18n.t("collections.rules.add"), "add", "quiet", () -> {
            if (rows.size() < SmartRules.MAX_RULES) addRow.apply(new Rule(Field.INSTALL, "is", "installed"));
            update[0].run();
        });

        var ctx = app.library.smartContext(Instant.now(), ZoneId.systemDefault());
        var history = new SmartRules.History(ctx);
        Function<Void, SmartRules> current = v -> new SmartRules(match.getValue(), rows.stream().map(RuleRow::rule).toList(),
                sort.getValue(), period.getValue(), limit.getValue() == null ? 0 : limit.getValue());
        update[0] = () -> {
            int n = current.apply(null).evaluate(ctx, history).size();
            result.setText(app.i18n.t(n == 1 ? "collections.rules.result.one" : "collections.rules.result.many", n));
        };
        addRule.setId("smart-add-rule");
        match.setOnAction(e -> update[0].run());
        sort.setOnAction(e -> update[0].run());
        period.setOnAction(e -> update[0].run());
        limit.valueProperty().addListener((o, a, b) -> update[0].run());
        update[0].run();

        GridPane options = new GridPane();
        options.setHgap(10);
        options.setVgap(8);
        options.addRow(0, label(app.i18n.t("collections.name"), "setting-name"), name);
        options.addRow(1, label(app.i18n.t("collections.rules.match"), "setting-name"), match);
        options.addRow(2, label(app.i18n.t("collections.rules.sort"), "setting-name"), sort);
        options.addRow(3, label(app.i18n.t("collections.rules.period"), "setting-name"), period);
        options.addRow(4, label(app.i18n.t("collections.rules.limit"), "setting-name"), limit);
        ScrollPane rulesScroll = new ScrollPane(rules);
        rulesScroll.setFitToWidth(true);
        rulesScroll.setPrefViewportHeight(220);
        VBox content = new VBox(12, options, label(app.i18n.t("collections.rules.title"), "section-title"), rulesScroll, addRule, result);
        content.setPadding(new Insets(6, 0, 0, 0));
        content.setPrefWidth(640);
        d.getDialogPane().setContent(content);
        Button ok = (Button) d.getDialogPane().lookupButton(ButtonType.OK);
        ok.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(
                () -> name.getText() == null || name.getText().isBlank(), name.textProperty()));

        d.showAndWait().filter(b -> b == ButtonType.OK).ifPresent(b -> {
            String encoded = current.apply(null).encode();
            String n = GameCollection.cleanName(name.getText());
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
        });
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
    static String opKey(String o) { return "collections.op." + o; }
    static String installKey(String v) { return "collections.install." + v; }

    static java.util.Set<String> dynamicKeys() {
        java.util.Set<String> keys = new java.util.TreeSet<>();
        for (SmartRules.Sort s : SmartRules.Sort.values()) keys.add(sortKey(s));
        for (String p : PERIODS) keys.add(periodKey(p));
        for (Field f : Field.values()) {
            keys.add(fieldKey(f));
            for (String o : ops(f)) keys.add(opKey(o));
        }
        for (String v : INSTALL_VALUES) keys.add(installKey(v));
        for (String i : GameCollection.ICONS) keys.add(CollectionsUi.iconKey(i));
        return keys;
    }

    /** One rule: field, operator and value controls that fit the field. */
    private static final class RuleRow {
        final HBox box = new HBox(8);
        final ComboBox<Field> field = new ComboBox<>();
        final ComboBox<String> op = new ComboBox<>();
        final ComboBox<String> choice = new ComboBox<>();
        final TextField text = new TextField();
        final Button remove;
        private final MainWindow app;
        private final Runnable changed;
        private boolean building;

        RuleRow(MainWindow app, Rule r, Runnable changed) {
            this.app = app;
            this.changed = changed;
            field.getItems().setAll(Field.values());
            field.setConverter(conv(f -> app.i18n.t(fieldKey(f))));
            op.setConverter(conv(o -> app.i18n.t(opKey(o))));
            choice.setConverter(conv(this::choiceName));
            text.setPrefColumnCount(10);
            remove = tool(app.i18n.t("collections.rules.remove"), "back", () -> {});
            remove.setAccessibleText(app.i18n.t("collections.rules.remove"));
            box.getChildren().addAll(field, op, choice, text, spring(), remove);
            field.setValue(r.field());
            fill(r.field(), r.op(), r.value());
            field.setOnAction(e -> { if (!building) { fill(field.getValue(), null, null); changed.run(); } });
            op.setOnAction(e -> { if (!building) { showValue(); changed.run(); } });
            choice.setOnAction(e -> { if (!building) changed.run(); });
            text.textProperty().addListener((o, a, b) -> { if (!building) changed.run(); });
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
            choice.setVisible(usesChoice); choice.setManaged(usesChoice);
            text.setVisible(!usesChoice && !noValue); text.setManaged(!usesChoice && !noValue);
        }

        Rule rule() {
            String value = !choice.getItems().isEmpty() ? choice.getValue() : text.getText();
            return new Rule(field.getValue(), op.getValue(), value);
        }
    }
}
