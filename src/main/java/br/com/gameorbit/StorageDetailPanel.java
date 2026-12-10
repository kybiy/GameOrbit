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
    private final VBox lines = new VBox(6);
    private final Label state = label("", "muted");
    private final Label estimateNote = label("", "muted");
    private final Label treeHint = label("", "muted");
    private final Button analyze, deep, cancel;
    private final TreeView<Node> tree = new TreeView<>();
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
        HBox actions = row(8, analyze, deep, cancel, spring(), state);
        actions.setAlignment(Pos.CENTER_LEFT);
        estimateNote.setWrapText(true);
        estimateNote.getStyleClass().add("storage-note");

        tree.setShowRoot(false);
        tree.setPrefHeight(300);
        tree.setMinHeight(160);
        tree.setCellFactory(t -> new FolderCell());
        tree.getStyleClass().add("storage-detail-tree");
        Label treeTitle = label(i18n.t("storage.detail.tree.title"), "section-title");
        treeHint.setText(i18n.t("storage.detail.tree.empty"));
        treeHint.setWrapText(true);
        VBox box = new VBox(8, note, actions, estimateNote, lines, treeTitle, treeHint, tree);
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
            for (StorageBreakdown.Line l : r.lines()) lines.getChildren().add(lineRow(l, v));
            lines.getChildren().add(unclassifiedRow(r, v));
            lines.getChildren().add(label(i18n.t("storage.detail.summary", bytes(r.classifiedBytes()), bytes(r.unclassifiedBytes())), "muted"));
        }
        refreshTree(v);
    }

    private HBox lineRow(StorageBreakdown.Line l, StorageVolume v) {
        Label cat = label(keyed("storage.cat.", l.category().name()), "chip");
        Label name = label(l.label(), "storage-row-name");
        Label path = label(l.dir().toString(), "muted");
        path.setTooltip(new Tooltip(l.dir().toString()));
        path.setMinWidth(0);
        VBox text = new VBox(2, name, path);
        HBox.setHgrow(text, Priority.ALWAYS);
        text.setMinWidth(0);
        boolean sized = l.kind() != StorageBreakdown.Kind.PENDING && l.kind() != StorageBreakdown.Kind.INACCESSIBLE;
        Label size = label(sized ? bytes(l.bytes()) : "—", "storage-row-size");
        Label kind = label(keyed("storage.detail.kind.", l.kind().name()), "muted");
        String pct = sized ? i18n.t("storage.detail.percent", percent(l.bytes(), v.totalBytes())) : "";
        Label share = label(pct, "muted");
        VBox right = new VBox(2, size, kind, share);
        right.setAlignment(Pos.CENTER_RIGHT);
        if (l.measuredAt() != null) {
            right.setAccessibleText(size.getText() + ", " + kind.getText());
            Tooltip.install(right, new Tooltip(i18n.t("storage.detail.measuredAt", i18n.formatTime(l.measuredAt()))));
        }
        HBox r = row(10, cat, text, right, explorer(l.dir()));
        r.setAlignment(Pos.CENTER_LEFT);
        r.getStyleClass().add("storage-cache-row");
        return r;
    }

    private HBox unclassifiedRow(StorageBreakdown.Result r, StorageVolume v) {
        Label cat = label(keyed("storage.cat.", BreakdownCategory.UNCLASSIFIED.name()), "chip");
        Label name = label(i18n.t("storage.detail.unclassified"), "storage-row-name");
        name.setTooltip(new Tooltip(i18n.t("storage.detail.unclassified.tip")));
        Label help = label(i18n.t("storage.detail.unclassified.tip"), "muted");
        help.setWrapText(true);
        VBox text = new VBox(2, name, help);
        HBox.setHgrow(text, Priority.ALWAYS);
        text.setMinWidth(0);
        Label size = label(bytes(r.unclassifiedBytes()), "storage-row-size");
        Label share = label(i18n.t("storage.detail.percent", percent(r.unclassifiedBytes(), v.totalBytes())), "muted");
        VBox right = new VBox(2, size, share);
        right.setAlignment(Pos.CENTER_RIGHT);
        HBox row = row(10, cat, text, right);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("storage-cache-row");
        return row;
    }

    private void refreshTree(StorageVolume v) {
        TreeItem<Node> root = tree.getRoot();
        if (root == null) return;
        Map<String, StorageMeasurement> folders = service.folderMeasurements();
        sort(root, folders);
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
            kids.sort(Comparator.comparingLong((TreeItem<Node> k) -> size(folders, k.getValue().dir)).reversed()
                    .thenComparing(k -> k.getValue().dir.toString().toLowerCase(Locale.ROOT)));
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
            if (m != null && m.hasSize()) {
                size = label(bytes(m.diskBytes()) + (v == null ? "" : " · " + i18n.t("storage.detail.percent", percent(m.diskBytes(), v.totalBytes()))), "storage-row-size");
            } else if (m != null && m.status() == StorageMeasurement.Status.INACCESSIBLE) {
                size = label(i18n.t("storage.detail.kind.INACCESSIBLE"), "muted");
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
            setText(null);
            setGraphic(box);
        }
    }
}
