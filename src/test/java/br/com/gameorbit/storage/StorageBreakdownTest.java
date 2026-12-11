package br.com.gameorbit.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static br.com.gameorbit.storage.StorageTestSupport.GIB;
import static org.junit.jupiter.api.Assertions.*;

/** Detailed analysis: discovery of known folders and the arithmetic that avoids double counting. */
class StorageBreakdownTest {
    private static final Instant NOW = Instant.parse("2026-12-04T12:00:00Z");
    private static final StorageVolume C = new StorageVolume("C:\\", Path.of("C:\\"), "", "NTFS",
            StorageVolume.Media.SSD, StorageVolume.Bus.NVME, false, 1000 * GIB, 400 * GIB, 4096); // used 600 GiB
    @TempDir Path dir;

    private static BreakdownLocator.Entry entry(BreakdownCategory c, String label, String path) {
        return new BreakdownLocator.Entry(c, label, Path.of(path));
    }

    private static void measured(Map<String, StorageMeasurement> ms, BreakdownLocator.Entry e, long bytes, boolean partial) {
        String id = StorageService.folderId(e.dir());
        ms.put(id, new StorageMeasurement(id, e.dir().toString(), "C:\\", bytes, bytes, true, 5, StorageMeasurement.Source.DISK_WALK, NOW,
                partial ? StorageMeasurement.Accuracy.PARTIAL : StorageMeasurement.Accuracy.EXACT,
                partial ? StorageMeasurement.Status.PARTIAL : StorageMeasurement.Status.MEASURED, ""));
    }

    @Test
    void knownFoldersComeFromEnvironmentVariablesAndOnlyExistingOnesAreListed() throws Exception {
        Path home = Files.createDirectories(dir.resolve("Users/me"));
        Path local = Files.createDirectories(home.resolve("AppData/Local"));
        Path roaming = Files.createDirectories(home.resolve("AppData/Roaming"));
        Files.createDirectories(home.resolve("Downloads"));
        Files.createDirectories(home.resolve(".gradle"));
        Files.createDirectories(local.resolve("Google/Chrome/User Data"));
        Files.createDirectories(local.resolve("Temp"));
        Files.createDirectories(roaming.resolve(".minecraft"));
        Files.createDirectories(local.resolve("EpicGamesLauncher/Saved/webcache_4147"));
        Path steam = Files.createDirectories(dir.resolve("Steam"));
        Files.createDirectories(steam.resolve("appcache"));
        Map<String, String> env = Map.of("USERPROFILE", home.toString(), "LOCALAPPDATA", local.toString(), "APPDATA", roaming.toString(),
                "TEMP", local.resolve("Temp").toString());
        var found = BreakdownLocator.discover(env::get, List.of(steam));
        Map<String, BreakdownCategory> byLabel = new HashMap<>();
        for (var e : found) byLabel.put(e.label(), e.category());
        assertEquals(BreakdownCategory.DOWNLOADS, byLabel.get("Downloads"));
        assertEquals(BreakdownCategory.DEVELOPMENT, byLabel.get(".gradle"));
        assertEquals(BreakdownCategory.BROWSERS, byLabel.get("Chrome"));
        assertEquals(BreakdownCategory.MINECRAFT, byLabel.get("Minecraft"));
        assertEquals(BreakdownCategory.LAUNCHER_CACHES, byLabel.get("Epic web cache"));
        assertEquals(BreakdownCategory.LAUNCHER_CACHES, byLabel.get("Steam appcache"));
        assertEquals(BreakdownCategory.APP_DATA, byLabel.get("AppData (Local)"));
        assertEquals(1, found.stream().filter(e -> e.label().equals("Temp")).count(), "TEMP and AppData\\Local\\Temp are one folder");
        assertNull(byLabel.get("Documents"), "missing folders are not listed");
        assertNull(byLabel.get("Program Files"), "unset variables list nothing");
        assertFalse(found.stream().anyMatch(e -> e.category() == BreakdownCategory.APPLICATIONS && e.label().contains("cache")),
                "an application folder is never called a cache");
    }

    @Test
    void innerFoldersGamesAndCachesAreSubtractedSoNothingIsCountedTwice() {
        var appData = entry(BreakdownCategory.APP_DATA, "AppData (Local)", "C:\\Users\\me\\AppData\\Local");
        var temp = entry(BreakdownCategory.TEMPORARY, "Temp", "C:\\Users\\me\\AppData\\Local\\Temp");
        var chrome = entry(BreakdownCategory.BROWSERS, "Chrome", "C:\\Users\\me\\AppData\\Local\\Google\\Chrome\\User Data");
        var pf = entry(BreakdownCategory.APPLICATIONS, "Program Files", "C:\\Program Files");
        Map<String, StorageMeasurement> ms = new HashMap<>();
        measured(ms, appData, 50 * GIB, false);
        measured(ms, temp, 8 * GIB, false);
        measured(ms, chrome, 12 * GIB, false);
        measured(ms, pf, 120 * GIB, false);
        var game = new StorageBreakdown.Counted(Path.of("C:\\Program Files\\Epic\\Fortnite"), 90 * GIB, true);
        var nvCache = new StorageBreakdown.Counted(Path.of("C:\\Users\\me\\AppData\\Local\\NVIDIA\\DXCache"), 4 * GIB, true);
        var r = StorageBreakdown.compute(C, List.of(appData, temp, chrome, pf), ms, List.of(game, nvCache), 90 * GIB, 4 * GIB);
        Map<String, Long> net = new HashMap<>();
        for (var l : r.lines()) net.put(l.label(), l.bytes());
        assertEquals(8 * GIB, net.get("Temp"));
        assertEquals(12 * GIB, net.get("Chrome"));
        assertEquals(50 * GIB - 8 * GIB - 12 * GIB - 4 * GIB, net.get("AppData (Local)"), "minus Temp, Chrome and the NVIDIA cache");
        assertEquals(30 * GIB, net.get("Program Files"), "minus the game installed there");
        long expectedClassified = 8 + 12 + 26 + 30;
        assertEquals(expectedClassified * GIB, r.classifiedBytes());
        assertEquals(600 * GIB - 90 * GIB - 4 * GIB - expectedClassified * GIB, r.unclassifiedBytes());
        assertFalse(r.overflow());
        assertFalse(r.estimate(), "every number exact");
        assertEquals(StorageBreakdown.Kind.MEASURED, r.lines().get(0).kind());
    }

    @Test
    void partialAndInaccessibleFoldersAreMarkedNotHidden() {
        var windows = entry(BreakdownCategory.WINDOWS, "Windows", "C:\\Windows");
        var protectedDir = entry(BreakdownCategory.APPLICATIONS, "ProgramData", "C:\\ProgramData");
        var waiting = entry(BreakdownCategory.DOWNLOADS, "Downloads", "C:\\Users\\me\\Downloads");
        Map<String, StorageMeasurement> ms = new HashMap<>();
        measured(ms, windows, 30 * GIB, true); // some folders unreadable: a lower bound
        String pid = StorageService.folderId(protectedDir.dir());
        ms.put(pid, StorageMeasurement.without(pid, protectedDir.dir().toString(), "C:\\", StorageMeasurement.Status.INACCESSIBLE, NOW));
        var r = StorageBreakdown.compute(C, List.of(windows, protectedDir, waiting), ms, List.of(), 0, 0);
        var byLabel = new HashMap<String, StorageBreakdown.Line>();
        for (var l : r.lines()) byLabel.put(l.label(), l);
        assertEquals(StorageBreakdown.Kind.PARTIAL, byLabel.get("Windows").kind());
        assertEquals(StorageBreakdown.Kind.INACCESSIBLE, byLabel.get("ProgramData").kind());
        assertEquals(StorageBreakdown.Kind.PENDING, byLabel.get("Downloads").kind());
        assertEquals(0, byLabel.get("ProgramData").bytes(), "unknown is not shown as a size");
        assertEquals(1, r.inaccessible());
        assertNull(byLabel.get("ProgramData").measuredAt(), "never measured: no timestamp");
        assertNull(byLabel.get("Downloads").measuredAt(), "pending: no timestamp");
        assertNotNull(byLabel.get("Windows").measuredAt());
        assertEquals(1, r.pending());
        assertTrue(r.estimate());
        assertEquals(570 * GIB, r.unclassifiedBytes(), "what is not measured stays unclassified");
    }

    @Test
    void partsLargerThanTheUsedSpaceAreFlaggedAndNeverNegative() {
        var big = entry(BreakdownCategory.APPLICATIONS, "Program Files", "C:\\Program Files");
        Map<String, StorageMeasurement> ms = new HashMap<>();
        measured(ms, big, 700 * GIB, false);
        var r = StorageBreakdown.compute(C, List.of(big), ms, List.of(), 0, 0);
        assertTrue(r.overflow());
        assertEquals(0, r.unclassifiedBytes());
        assertTrue(r.estimate());
    }

    @Test
    void foldersOnOtherVolumesAreLeftOut() {
        var d = entry(BreakdownCategory.DOWNLOADS, "Downloads", "D:\\Downloads");
        var r = StorageBreakdown.compute(C, List.of(d), new HashMap<>(), List.of(), 0, 0);
        assertTrue(r.lines().isEmpty());
        assertEquals(600 * GIB, r.unclassifiedBytes());
    }

    @Test
    void subfolderListingSkipsLinksFilesAndReportsDeniedFolders() throws IOException {
        Path root = Files.createDirectories(dir.resolve("root"));
        Files.createDirectories(root.resolve("B"));
        Files.createDirectories(root.resolve("a"));
        Files.writeString(root.resolve("file.txt"), "x");
        Path target = Files.createDirectories(dir.resolve("elsewhere"));
        Process p = null;
        try {
            p = new ProcessBuilder("cmd", "/c", "mklink", "/J", root.resolve("junction").toString(), target.toString()).redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            p.waitFor();
        } catch (Exception ignored) {
            // no junction on this machine: the rest of the test still holds
        }
        var listing = FolderListing.subfolders(root);
        try {
            assertEquals(List.of("a", "B"), listing.folders().stream().map(x -> x.getFileName().toString()).toList(), "sorted, no files, no links");
            assertFalse(listing.denied());
            assertTrue(FolderListing.subfolders(dir.resolve("missing")).denied(), "not listable is denied, never empty");
        } finally {
            Files.deleteIfExists(root.resolve("junction"));
        }
    }
}
