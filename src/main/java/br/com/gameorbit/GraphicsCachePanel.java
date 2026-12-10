package br.com.gameorbit;

import br.com.gameorbit.service.i18n.LocalizationService;
import br.com.gameorbit.storage.GraphicsCache;
import br.com.gameorbit.storage.StorageMeasurement;
import br.com.gameorbit.storage.StorageService;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static br.com.gameorbit.ui.Ui.*;

/**
 * "Graphics caches" section of the Storage page: every shader cache folder found on this computer with
 * its size, the age of the measurement and a button to open it in Explorer. Read only: it measures and
 * shows, nothing here deletes or changes a cache. Collapsed by default; measuring runs on the Storage
 * scheduler's threads and can be cancelled.
 */
final class GraphicsCachePanel extends TitledPane {
    private static final int MAX_ROWS = 60;

    private final MainWindow app;
    private final StorageService service;
    private final LocalizationService i18n;
    private final VBox list = new VBox(6);
    private final Label state = label("", "muted");
    private final Button measure, cancel;

    GraphicsCachePanel(MainWindow app, StorageService service) {
        this.app = app;
        this.service = service;
        this.i18n = app.i18n;
        setText(i18n.t("storage.cache.title"));
        setExpanded(false);
        setAnimated(false);
        getStyleClass().add("storage-cache-panel");

        Label note = label(i18n.t("storage.cache.note"), "muted");
        note.setWrapText(true);
        note.getStyleClass().add("storage-note");
        note.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        measure = button(i18n.t("storage.cache.measure"), "refresh", "quiet", () -> app.work(() -> service.refreshCaches(true)));
        measure.setTooltip(new Tooltip(i18n.t("storage.cache.measure.tip")));
        cancel = button(i18n.t("storage.cache.cancel"), "close", "quiet", () -> app.work(service::cancelCacheScan));
        cancel.setTooltip(new Tooltip(i18n.t("storage.cache.cancel.tip")));
        state.setWrapText(true);
        state.setMinWidth(0);
        HBox.setHgrow(state, Priority.ALWAYS);
        javafx.scene.layout.FlowPane buttons = new javafx.scene.layout.FlowPane(8, 6, measure, cancel);
        buttons.setAlignment(Pos.CENTER_LEFT);
        VBox actions = new VBox(6, state, buttons);
        VBox box = new VBox(8, note, actions, list);
        box.getStyleClass().add("storage-cache-box");
        setContent(box);
    }

    void render(Map<String, Game> games) {
        List<GraphicsCache> caches = service.graphicsCaches();
        Map<String, StorageMeasurement> ms = service.cacheMeasurements();
        int jobs = service.cacheJobs();
        measure.setDisable(jobs > 0);
        cancel.setVisible(jobs > 0);
        cancel.setManaged(jobs > 0);
        list.getChildren().clear();

        List<GraphicsCache> sorted = new ArrayList<>(caches);
        sorted.sort(Comparator.comparingLong((GraphicsCache c) -> sizeOf(ms.get(c.id()))).reversed().thenComparing(GraphicsCache::id));
        long logical = 0, disk = 0;
        int measured = 0;
        for (GraphicsCache c : sorted) {
            StorageMeasurement m = ms.get(c.id());
            if (m != null && m.hasSize()) {
                logical += m.logicalBytes();
                disk += m.diskBytes();
                measured++;
            }
        }
        if (jobs > 0) {
            state.setText(i18n.plural("storage.cache.scanning", jobs, jobs));
        } else if (caches.isEmpty()) {
            state.setText(i18n.t(service.lastRefresh() == null ? "storage.state.loading" : "storage.cache.empty"));
        } else {
            state.setText(i18n.plural("storage.cache.summary", measured, FormatBytes.of(i18n, logical), measured, FormatBytes.of(i18n, disk)));
        }

        int shown = 0;
        long restBytes = 0;
        int rest = 0;
        for (GraphicsCache c : sorted) {
            StorageMeasurement m = ms.get(c.id());
            if (shown >= MAX_ROWS) {
                rest++;
                restBytes += m != null && m.hasSize() ? m.diskBytes() : 0;
                continue;
            }
            list.getChildren().add(cacheRow(c, m, games));
            shown++;
        }
        if (rest > 0) {
            list.getChildren().add(label(i18n.plural("storage.cache.more", rest, rest, FormatBytes.of(i18n, restBytes)), "muted"));
        }
    }

    private String keyed(String prefix, String name) {
        return i18n.t(prefix + name);
    }

    private String vendorName(String vendor) {
        return keyed("storage.cache.vendor.", vendor);
    }

    private static long sizeOf(StorageMeasurement m) {
        return m != null && m.hasSize() ? m.diskBytes() : -1;
    }

    private VBox cacheRow(GraphicsCache c, StorageMeasurement m, Map<String, Game> games) {
        Label vendor = label(vendorName(c.vendor().name()), "storage-chip-info");
        vendor.setMinWidth(Region.USE_PREF_SIZE);
        Label title = label(titleOf(c, games), "storage-row-name");
        title.setWrapText(true);
        title.setMinWidth(0);
        HBox.setHgrow(title, Priority.ALWAYS);
        Button open = tool(i18n.t("storage.cache.openFolder"), "folder",
                () -> app.work(() -> java.awt.Desktop.getDesktop().open(c.directory().toFile())));
        HBox head = row(8, vendor, title, open);
        head.setAlignment(Pos.CENTER_LEFT);
        Label path = label(c.directory().toString(), "muted");
        path.setTooltip(new Tooltip(c.directory().toString()));
        path.setMinWidth(0);
        // Size and age on their own wrapping line: at the minimum window width they never share a row with the buttons.
        String age = ageText(m);
        Label metrics = label(sizeText(m) + (age.isEmpty() ? "" : " · " + age), "muted");
        metrics.setWrapText(true);
        metrics.setMinWidth(0);
        VBox r = new VBox(2, head, path, metrics);
        r.getStyleClass().add("storage-cache-row");
        r.setAccessibleText(title.getText() + ", " + sizeText(m));
        return r;
    }

    private String titleOf(GraphicsCache c, Map<String, Game> games) {
        if (c.vendor() == GraphicsCache.Vendor.STEAM) {
            Game g = games.get(c.steamGameId());
            return g != null ? i18n.t("storage.cache.steamGame", g.name()) : i18n.t("storage.cache.steamApp", c.steamAppId());
        }
        return c.label();
    }

    private String sizeText(StorageMeasurement m) {
        if (m == null) return i18n.t("storage.status.PENDING");
        if (!m.hasSize()) return keyed("storage.status.", m.status().name());
        return i18n.t("storage.cache.row.size", FormatBytes.of(i18n, m.logicalBytes()), FormatBytes.of(i18n, m.diskBytes()));
    }

    private String ageText(StorageMeasurement m) {
        if (m == null || !m.hasSize() || m.measuredAt() == null) return "";
        return i18n.t("storage.cache.age", age(i18n, Duration.between(m.measuredAt(), Instant.now())));
    }

    /** "just now", "5 minutes ago", "3 hours ago", "2 days ago" (localized). */
    static String age(LocalizationService i18n, Duration d) {
        long minutes = Math.max(0, d.toMinutes());
        if (minutes < 1) return i18n.t("storage.cache.age.now");
        if (minutes < 60) return i18n.plural("storage.cache.age.minutes", minutes, minutes);
        long hours = minutes / 60;
        if (hours < 48) return i18n.plural("storage.cache.age.hours", hours, hours);
        long days = hours / 24;
        return i18n.plural("storage.cache.age.days", days, days);
    }

    /** Thin wrapper so the panel and the view format sizes the same way. */
    static final class FormatBytes {
        static String of(LocalizationService i18n, long value) {
            return StorageView.formatBytes(i18n, value);
        }
    }
}
