package br.com.gameorbit;

import br.com.gameorbit.service.i18n.LocalizationService;
import br.com.gameorbit.storage.BreakdownCategory;
import br.com.gameorbit.storage.BreakdownLocator;
import br.com.gameorbit.storage.FolderListing;
import br.com.gameorbit.storage.StorageAggregator;
import br.com.gameorbit.storage.StorageBreakdown;
import br.com.gameorbit.storage.StorageMeasurement;
import br.com.gameorbit.storage.StorageService;
import br.com.gameorbit.storage.StorageVolume;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TitledPane;
import javafx.scene.control.Tooltip;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

import static br.com.gameorbit.ui.Ui.*;

/**
 * "Detailed analysis" section of the Storage page. Read only and on demand: nothing is measured until
 * the user presses a button, and both scans can be cancelled.
 *
 * <ul>
 *   <li><b>Analyze categories</b> measures well-known folders (Windows, programs, downloads, browsers,
 *       temporary files...) and shows what each one holds net of the games and graphics caches already
 *       counted, plus the space that stays unclassified.</li>
 *   <li><b>Deeper scan</b> measures the top-level folders of the selected drive and lists them as a tree
 *       whose subfolders are measured when the user expands them. No MFT access is used: it would need
 *       administrator rights, and the existing walker already measures real allocation.</li>
 * </ul>
 */
final class StorageDetailPanel extends TitledPane {
    /** One node of the largest-folders tree. */
    private static final class Node {
        final Path dir;
        boolean loaded, denied, truncated;

        Node(Path dir) {
            this.dir = dir;
        }
    }

    private final MainWindow app;
    private final StorageService service;
    private final LocalizationService i18n;
    private final Supplier<StorageVolume> volume;
    private final Supplier<StorageAggregator.VolumeUsage> usage;
    private final Supplier<List<StorageBreakdown.Counted>> counted;
    private final VBox lines = new VBox(10);
    private final Label state = label("", "muted");
    private final Label estimateNote = label("", "muted");
    private final Label treeHint = label("", "muted");
    private final Button analyze, deep, cancel;
    private final TreeView<Node> tree = new TreeView<>();
    private enum Sort { SIZE, NAME, CATEGORY }
    private final javafx.scene.control.ComboBox<Sort> sort = new javafx.scene.control.ComboBox<>();
    private final javafx.scene.control.ProgressBar progress = new javafx.scene.control.ProgressBar(0);
    private final Label progressText = label("", "muted");
    private final List<Path> frozenOrder = new ArrayList<>();
    private volatile List<BreakdownLocator.Entry> entries = List.of();
    private Path deepRoot;

    StorageDetailPanel(MainWindow app, StorageService service, Supplier<StorageVolume> volume,
                       Supplier<StorageAggregator.VolumeUsage> usage, Supplier<List<StorageBreakdown.Counted>> counted) {
        this.app = app;
        this.service = service;
        this.i18n = app.i18n;
        this.volume = volume;
        this.usage = usage;
        this.counted = counted;
        setText(i18n.t("storage.detail.title"));
        setExpanded(false);
        setAnimated(false);
        getStyleClass().add("storage-detail-panel");

        Label note = label(i18n.t("storage.detail.note"), "muted");
        note.setWrapText(true);
        note.getStyleClass().add("storage-note");
        note.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        analyze = button(i18n.t("storage.detail.analyze"), "diagnostics", "quiet", this::analyze);
        analyze.setTooltip(new Tooltip(i18n.t("storage.detail.analyze.tip")));
        deep = button(i18n.t("storage.detail.deep"), "search", "quiet", this::deepScan);
        deep.setTooltip(new Tooltip(i18n.t("storage.detail.deep.tip")));
        cancel = button(i18n.t("storage.detail.cancel"), "close", "quiet", () -> app.work(service::cancelFolderScan));
        state.setWrapText(true);
        state.setMinWidth(0);
        HBox.setHgrow(state, Priority.ALWAYS);
        // A wrapping flow, not one row: three buttons and a status text do not fit the minimum window width.
        javafx.scene.layout.FlowPane buttons = new javafx.scene.layout.FlowPane(8, 6, analyze, deep, cancel);
        buttons.setAlignment(Pos.CENTER_LEFT);
        VBox actions = new VBox(6, buttons, state);
        estimateNote.setWrapText(true);
        estimateNote.getStyleClass().add("storage-note");

        sort.getItems().setAll(Sort.values());
        sort.setValue(Sort.SIZE);
        sort.setConverter(new javafx.util.StringConverter<>() {
            @Override public String toString(Sort s) {
                if (s == null) return "";
                return switch (s) {
                    case SIZE -> i18n.t("storage.detail.sort.size");
                    case NAME -> i18n.t("storage.detail.sort.name");
                    case CATEGORY -> i18n.t("storage.detail.sort.category");
                };
            }

            @Override public Sort fromString(String s) { return Sort.SIZE; }
        });
        sort.setAccessibleText(i18n.t("storage.detail.sort"));
        sort.setOnAction(e -> {
            frozenOrder.clear();
            render();
        });
        progress.setMaxWidth(Double.MAX_VALUE);
        progress.setPrefHeight(8);
        progress.setVisible(false);
        progress.setManaged(false);
        progressText.setWrapText(true);
        progressText.setVisible(false);
        progressText.setManaged(false);
        tree.setShowRoot(false);
        tree.setPrefHeight(300);
        tree.setMinHeight(160);
        tree.setCellFactory(t -> new FolderCell());
        tree.getStyleClass().add("storage-detail-tree");
        Label treeTitle = label(i18n.t("storage.detail.tree.title"), "section-title");
        treeHint.setText(i18n.t("storage.detail.tree.empty"));
        treeHint.setWrapText(true);
        VBox box = new VBox(8, note, actions, progress, progressText, row(8, label(i18n.t("storage.detail.sort"), "muted"), sort), estimateNote, lines, treeTitle, treeHint, tree);
        tree.setVisible(false);
        tree.setManaged(false);
        box.getStyleClass().add("storage-cache-box");
        setContent(box);
        expandedProperty().addListener((o, a, b) -> render());
    }

    // ---- actions -------------------------------------------------------------------------------

    private void analyze() {
        StorageVolume v = volume.get();
        if (v == null) return;
        app.work(() -> {
            List<BreakdownLocator.Entry> found = service.discoverBreakdown();
            entries = found;
            List<Path> dirs = new ArrayList<>();
            for (BreakdownLocator.Entry e : found) {
                if (e.dir().startsWith(v.root())) dirs.add(e.dir());
            }
            service.measureFolders(dirs, false);
            Platform.runLater(this::render);
        });
    }

    private void deepScan() {
        StorageVolume v = volume.get();
        if (v == null) return;
        deepRoot = v.root();
        app.work(() -> {
            FolderListing.Result top = FolderListing.subfolders(v.root());
            service.measureFolders(top.folders(), false);
            Platform.runLater(() -> {
                TreeItem<Node> root = new TreeItem<>(new Node(v.root()));
                root.getValue().loaded = true;
                root.getValue().denied = top.denied();
                root.getValue().truncated = top.truncated();
                for (Path p : top.folders()) root.getChildren().add(item(new Node(p)));
                root.setExpanded(true);
                tree.setRoot(root);
                treeHint.setVisible(false);
                treeHint.setManaged(false);
                tree.setVisible(true);
                tree.setManaged(true);
                render();
            });
        });
    }

    private TreeItem<Node> item(Node node) {
        TreeItem<Node> it = new TreeItem<>(node);
        it.getChildren().add(new TreeItem<>()); // placeholder so the expand arrow shows; replaced on expand
        it.expandedProperty().addListener((o, was, now) -> {
            if (now && !node.loaded) load(it);
        });
        return it;
    }

    private void load(TreeItem<Node> it) {
        Node node = it.getValue();
        node.loaded = true;
        app.work(() -> {
            FolderListing.Result r = FolderListing.subfolders(node.dir);
            service.measureFolders(r.folders(), false);
            Platform.runLater(() -> {
                node.denied = r.denied();
                node.truncated = r.truncated();
                it.getChildren().clear();
                for (Path p : r.folders()) it.getChildren().add(item(new Node(p)));
                render();
            });
        });
    }

    // ---- rendering -----------------------------------------------------------------------------

    void render() {
        int jobs = service.folderJobs();
        analyze.setDisable(jobs > 0);
        deep.setDisable(jobs > 0);
        cancel.setVisible(jobs > 0);
        cancel.setManaged(jobs > 0);
        if (!isExpanded()) return;
        StorageVolume v = volume.get();
        lines.getChildren().clear();
        if (v == null) {
            state.setText(i18n.t("storage.detail.nodrive"));
            return;
        }
        Map<String, StorageMeasurement> folders = service.folderMeasurements();
        StorageAggregator.VolumeUsage u = usage.get();
        StorageBreakdown.Result r = StorageBreakdown.compute(v, entries, folders, counted.get(),
                u == null ? 0 : u.gameBytes(), u == null ? 0 : u.cacheBytes());
        int tracked = folders.size();
        boolean showProgress = jobs > 0 && tracked > 0;
        progress.setVisible(showProgress);
        progress.setManaged(showProgress);
        progressText.setVisible(showProgress);
        progressText.setManaged(showProgress);
        if (showProgress) {
            int done = Math.max(0, tracked - jobs);
            progress.setProgress((double) done / tracked);
            progressText.setText(i18n.plural("storage.detail.progress", jobs, done, tracked, jobs));
        }
        if (jobs > 0) {
            state.setText(i18n.plural("storage.detail.measuring", jobs, jobs));
        } else {
            state.setText(i18n.t("storage.detail.drive", v.shortName()));
        }
        estimateNote.setText(r.overflow() ? i18n.t("storage.detail.overflow") : r.estimate() ? i18n.t("storage.detail.estimate") : "");
        estimateNote.setManaged(!estimateNote.getText().isEmpty());
        estimateNote.setVisible(!estimateNote.getText().isEmpty());
        if (entries.isEmpty()) {
            lines.getChildren().add(label(i18n.t("storage.detail.empty"), "muted"));
        } else {
            List<StorageBreakdown.Line> ordered = order(r.lines(), jobs > 0);
            long largest = ordered.stream().mapToLong(StorageBreakdown.Line::bytes).max().orElse(0);
            for (StorageBreakdown.Line l : ordered) lines.getChildren().add(lineRow(l, v, largest, folders));
            lines.getChildren().add(unclassifiedRow(r, v));
            lines.getChildren().add(label(i18n.t("storage.detail.summary", bytes(r.classifiedBytes()), bytes(r.unclassifiedBytes())), "muted"));
        }
        refreshTree(v);
    }

    /** Sorted by the chosen key; while a scan runs the order of the first render is kept (new rows go last) so rows do not jump under the pointer. */
    private List<StorageBreakdown.Line> order(List<StorageBreakdown.Line> input, boolean scanning) {
        List<StorageBreakdown.Line> out = new ArrayList<>(input);
        if (scanning && !frozenOrder.isEmpty()) {
            out.sort(Comparator.comparingInt(l -> {
                int i = frozenOrder.indexOf(l.dir());
                return i < 0 ? Integer.MAX_VALUE : i;
            }));
            return out;
        }
        Comparator<StorageBreakdown.Line> byName = Comparator.comparing(l -> l.label().toLowerCase(Locale.ROOT));
        out.sort(switch (sort.getValue()) {
            case SIZE -> Comparator.comparingLong(StorageBreakdown.Line::bytes).reversed().thenComparing(byName);
            case NAME -> byName;
            case CATEGORY -> Comparator.comparing((StorageBreakdown.Line l) -> keyed("storage.cat.", l.category().name())).thenComparing(byName);
        });
        frozenOrder.clear();
        for (StorageBreakdown.Line l : out) frozenOrder.add(l.dir());
        return out;
    }

    private VBox lineRow(StorageBreakdown.Line l, StorageVolume v, long largest, Map<String, StorageMeasurement> folders) {
        Label cat = label(keyed("storage.cat.", l.category().name()), "storage-chip-info");
        cat.setMinWidth(Region.USE_PREF_SIZE);
        Label name = label(l.label(), "storage-row-name");
        name.setWrapText(true);
        name.setMinWidth(0);
        HBox.setHgrow(name, Priority.ALWAYS);
        HBox head = row(8, cat, name, explorer(l.dir()));
        head.setAlignment(Pos.CENTER_LEFT);
        Label path = label(l.dir().toString(), "muted");
        path.setTooltip(new Tooltip(l.dir().toString()));
        path.setMinWidth(0);
        boolean sized = l.kind() != StorageBreakdown.Kind.PENDING && l.kind() != StorageBreakdown.Kind.INACCESSIBLE;
        StorageMeasurement m = folders.get(StorageService.folderId(l.dir()));
        // Allocated size (what the folder really occupies) and logical size are different numbers: both are shown when known.
        String size = !sized ? "—" : m != null && m.hasSize() && m.logicalBytes() != m.diskBytes()
                ? i18n.t("storage.detail.size.both", bytes(l.bytes()), bytes(m.logicalBytes())) : bytes(l.bytes());
        javafx.scene.control.ProgressBar bar = new javafx.scene.control.ProgressBar(sized && largest > 0 ? (double) l.bytes() / largest : 0);
        bar.setMaxWidth(Double.MAX_VALUE);
        bar.setPrefHeight(6);
        bar.setFocusTraversable(false);
        // One wrapping line for size, kind of number and share, so nothing is cut at the minimum window width.
        String metrics = size + " · " + keyed("storage.detail.kind.", l.kind().name())
                + (sized ? " · " + i18n.t("storage.detail.percent", percent(l.bytes(), v.totalBytes())) : "")
                + (l.measuredAt() == null ? "" : " · " + i18n.t("storage.detail.measuredAt", i18n.formatTime(l.measuredAt())));
        Label info = label(metrics, "muted");
        info.setWrapText(true);
        info.setMinWidth(0);
        // A self-contained card: header, path, numbers and the size bar all belong to this one folder; the bar closes
        // the card (it used to sit under the title, where it read as the top edge of the next item).
        bar.getStyleClass().add("storage-size-bar");
        VBox r = new VBox(4, head, path, info, bar);
        r.getStyleClass().add("storage-detail-card");
        r.setAccessibleText(l.label() + ", " + metrics);
        return r;
    }

    private VBox unclassifiedRow(StorageBreakdown.Result r, StorageVolume v) {
        Label cat = label(keyed("storage.cat.", BreakdownCategory.UNCLASSIFIED.name()), "storage-chip-info");
        cat.setMinWidth(Region.USE_PREF_SIZE);
        Label name = label(i18n.t("storage.detail.unclassified"), "storage-row-name");
        name.setWrapText(true);
        name.setMinWidth(0);
        HBox.setHgrow(name, Priority.ALWAYS);
        HBox head = row(8, cat, name);
        head.setAlignment(Pos.CENTER_LEFT);
        Label help = label(i18n.t("storage.detail.unclassified.tip"), "muted");
        help.setWrapText(true);
        help.setMinWidth(0);
        Label info = label(bytes(r.unclassifiedBytes()) + " · " + i18n.t("storage.detail.percent", percent(r.unclassifiedBytes(), v.totalBytes())), "muted");
        info.setWrapText(true);
        VBox row = new VBox(4, head, help, info);
        row.getStyleClass().add("storage-detail-card");
        return row;
    }

    private void refreshTree(StorageVolume v) {
        TreeItem<Node> root = tree.getRoot();
        if (root == null) return;
        Map<String, StorageMeasurement> folders = service.folderMeasurements();
        if (service.folderJobs() == 0) sort(root, folders); // not while measuring: rows would move under the pointer
        tree.refresh();
    }

    private static long size(Map<String, StorageMeasurement> folders, Path dir) {
        StorageMeasurement m = folders.get(StorageService.folderId(dir));
        return m != null && m.hasSize() ? m.diskBytes() : -1;
    }

    private void sort(TreeItem<Node> item, Map<String, StorageMeasurement> folders) {
        if (item.getValue() != null && item.getValue().loaded) {
            List<TreeItem<Node>> kids = new ArrayList<>(item.getChildren());
            kids.removeIf(k -> k.getValue() == null);
            Comparator<TreeItem<Node>> byName = Comparator.comparing(k -> String.valueOf(k.getValue().dir.getFileName()).toLowerCase(Locale.ROOT));
            Comparator<TreeItem<Node>> bySize = Comparator.comparingLong((TreeItem<Node> k) -> size(folders, k.getValue().dir)).reversed();
            kids.sort(switch (this.sort.getValue()) {
                case SIZE -> bySize.thenComparing(byName);
                case NAME -> byName;
                case CATEGORY -> Comparator.comparing((TreeItem<Node> k) -> {
                    BreakdownCategory c = categoryOf(k.getValue().dir);
                    return c == null ? "~" : keyed("storage.cat.", c.name());
                }).thenComparing(bySize).thenComparing(byName);
            });
            if (!kids.equals(item.getChildren()) && item.getChildren().stream().noneMatch(k -> k.getValue() == null)) {
                item.getChildren().setAll(kids);
            }
            for (TreeItem<Node> k : kids) sort(k, folders);
        }
    }

    private Button explorer(Path dir) {
        return tool(i18n.t("storage.detail.openExplorer"), "folder", () -> app.work(() -> java.awt.Desktop.getDesktop().open(dir.toFile())));
    }

    private BreakdownCategory categoryOf(Path dir) {
        BreakdownCategory best = null;
        int bestLen = -1;
        String key = dir.toString().replace('/', '\\').toLowerCase(Locale.ROOT);
        for (BreakdownLocator.Entry e : entries) {
            String ek = e.dir().toString().replace('/', '\\').toLowerCase(Locale.ROOT);
            if ((key.equals(ek) || key.startsWith(ek.endsWith("\\") ? ek : ek + "\\")) && ek.length() > bestLen) {
                best = e.category();
                bestLen = ek.length();
            }
        }
        return best;
    }

    private String keyed(String prefix, String name) {
        return i18n.t(prefix + name);
    }

    private String bytes(long value) {
        return StorageView.formatBytes(i18n, value);
    }

    private String percent(long part, long whole) {
        return StorageView.formatPercent(i18n, part, whole);
    }

    /** One row of the largest-folders tree: name, size, share of the drive, category, age, Explorer. */
    private final class FolderCell extends TreeCell<Node> {
        @Override protected void updateItem(Node n, boolean empty) {
            super.updateItem(n, empty);
            if (empty || n == null) {
                setGraphic(null);
                setText(null);
                return;
            }
            StorageVolume v = volume.get();
            StorageMeasurement m = service.folderMeasurements().get(StorageService.folderId(n.dir));
            String name = n.dir.getFileName() == null ? n.dir.toString() : n.dir.getFileName().toString();
            Label title = label(name, "storage-row-name");
            title.setTooltip(new Tooltip(n.dir.toString()));
            title.setMinWidth(0);
            Label size;
            double fraction = 0;
            if (m != null && m.hasSize() && v != null && v.totalBytes() > 0) fraction = Math.min(1, (double) m.diskBytes() / v.totalBytes());
            if (m != null && m.hasSize()) {
                size = label(bytes(m.diskBytes()) + (v == null ? "" : " · " + i18n.t("storage.detail.percent", percent(m.diskBytes(), v.totalBytes()))), "storage-row-size");
            } else if (m != null && m.status() == StorageMeasurement.Status.INACCESSIBLE) {
                size = label(i18n.t("storage.detail.kind.INACCESSIBLE"), "muted");
            } else if (m != null && m.status() == StorageMeasurement.Status.CANCELLED) {
                size = label(i18n.t("storage.detail.status.CANCELLED"), "muted");
            } else {
                size = label(i18n.t("storage.detail.tree.measuring"), "muted");
            }
            HBox box = row(8, title, spring(), size);
            BreakdownCategory c = categoryOf(n.dir);
            if (c != null) box.getChildren().add(1, label(keyed("storage.cat.", c.name()), "chip"));
            if (m != null && m.hasSize() && m.accuracy() == StorageMeasurement.Accuracy.PARTIAL) {
                box.getChildren().add(label(i18n.t("storage.detail.kind.PARTIAL"), "muted"));
            }
            if (m != null && m.hasSize() && m.measuredAt() != null) {
                Tooltip.install(box, new Tooltip(n.dir + "\n" + i18n.t("storage.detail.measuredAt", i18n.formatTime(m.measuredAt()))));
            }
            if (n.denied) box.getChildren().add(label(i18n.t("storage.detail.tree.denied"), "muted"));
            if (n.truncated) box.getChildren().add(label(i18n.t("storage.detail.tree.truncated", FolderListing.MAX), "muted"));
            box.getChildren().add(explorer(n.dir));
            box.setAlignment(Pos.CENTER_LEFT);
            javafx.scene.control.ProgressBar bar = new javafx.scene.control.ProgressBar(fraction);
            bar.setMaxWidth(Double.MAX_VALUE);
            bar.setPrefHeight(5);
            bar.setFocusTraversable(false);
            bar.getStyleClass().add("storage-size-bar");
            setText(null);
            setGraphic(new VBox(3, box, bar));
        }
    }
}
