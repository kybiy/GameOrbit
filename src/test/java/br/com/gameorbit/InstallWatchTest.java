package br.com.gameorbit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Drive and launcher-folder change detection: debounced, rate-limited, and never touching missing drives. */
final class InstallWatchTest {
    @TempDir Path dir;

    private final List<String> drives = new ArrayList<>(List.of("C:\\", "D:\\", "E:\\"));
    private final Map<Path, String> stamps = new HashMap<>();
    private final List<Path> touched = new ArrayList<>();
    private final InstallWatch watch = new InstallWatch(() -> List.copyOf(drives), p -> {
        touched.add(p);
        return stamps.getOrDefault(p, "-");
    });

    @Test
    void driveRemovalTriggersOnceAfterItSettles() {
        assertFalse(watch.poll(0), "first poll only records the baseline");
        assertFalse(watch.poll(5_000));
        drives.remove("D:\\");
        assertFalse(watch.poll(10_000), "a change must settle first");
        assertTrue(watch.poll(15_000));
        assertFalse(watch.poll(20_000), "one reconciliation per change");
        assertFalse(watch.poll(25_000));
    }

    @Test
    void flappingDriveWaitsUntilStable() {
        watch.poll(0);
        drives.remove("D:\\");
        assertFalse(watch.poll(5_000));
        drives.add("D:\\");
        assertFalse(watch.poll(10_000), "back to the baseline: nothing to do");
        drives.remove("D:\\");
        assertFalse(watch.poll(15_000));
        assertTrue(watch.poll(20_000));
    }

    @Test
    void automaticReconciliationsAreRateLimited() {
        watch.poll(0);
        drives.remove("D:\\");
        watch.poll(5_000);
        assertTrue(watch.poll(10_000));
        drives.add("D:\\");
        watch.poll(15_000);
        assertFalse(watch.poll(20_000), "within a minute of the previous one");
        assertTrue(watch.poll(10_000 + InstallWatch.MIN_INTERVAL_MILLIS), "still pending, runs once allowed");
    }

    @Test
    void launcherFolderChangeTriggersAndFoldersOnMissingDrivesAreNeverRead() {
        Path steamapps = Path.of("C:\\Steam\\steamapps"), onD = Path.of("D:\\SteamLibrary\\steamapps");
        watch.watch(List.of(steamapps, onD));
        stamps.put(steamapps, "1");
        watch.poll(0);
        stamps.put(steamapps, "2"); // a game was installed or removed
        watch.poll(5_000);
        assertTrue(watch.poll(10_000));

        drives.remove("D:\\");
        touched.clear();
        watch.poll(80_000);
        assertFalse(touched.contains(onD), "a folder on a missing drive is never accessed");
        assertTrue(touched.contains(steamapps));
    }

    @Test
    void newScanResetsTheReference() {
        watch.poll(0);
        drives.remove("D:\\");
        watch.poll(5_000);
        watch.watch(List.of()); // a scan just ran with the new drives
        assertFalse(watch.poll(10_000));
        assertFalse(watch.poll(15_000));
    }

    @Test
    void watchedFoldersComeFromTheScannedLibraries() {
        Game steam = new Game("steam:1", "A", "Steam", "E:\\SteamLibrary\\steamapps\\common\\A", "", "", true, "", 0, false);
        Game epic = new Game("epic:1", "B", "Epic Games", "E:\\Epic\\B", "E:\\Epic\\B\\b.exe", "", true, "", 0, false);
        List<Path> folders = InstallWatch.launcherFolders(List.of(steam, epic), List.of(Path.of("C:\\Steam")));
        assertTrue(folders.contains(Path.of("C:\\Steam\\steamapps")));
        assertTrue(folders.contains(Path.of("C:\\Steam\\steamapps\\libraryfolders.vdf")));
        assertTrue(folders.contains(Path.of("E:\\SteamLibrary\\steamapps")));
        assertFalse(folders.contains(Path.of("E:\\Epic")));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void realStampsAndDrivesAreCheap() throws Exception {
        Path f = Files.createDirectories(dir.resolve("steamapps"));
        assertNotEquals("-", InstallWatch.modified(f));
        assertEquals("-", InstallWatch.modified(dir.resolve("missing")));
        assertFalse(InstallWatch.mountedDrives().isEmpty());
        InstallWatch real = InstallWatch.system();
        real.watch(List.of(f));
        long t = System.nanoTime();
        for (int i = 0; i < 100; i++) real.poll(i * 5_000L);
        assertTrue((System.nanoTime() - t) / 100 < 5_000_000, "one poll well under 5 ms");
    }
}
