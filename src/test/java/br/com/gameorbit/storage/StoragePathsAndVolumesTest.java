package br.com.gameorbit.storage;

import br.com.gameorbit.Game;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static br.com.gameorbit.storage.StorageTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

/** Volumes (fake probe), install folders and platform manifest sizes (fake manifests). */
class StoragePathsAndVolumesTest {
    @TempDir Path dir;

    @Test
    void onlyLocalReadyNonReservedVolumesAreListedAndMediaIsAskedOnce() {
        Path c = Path.of("C:\\"), d = Path.of("D:\\"), e = Path.of("E:\\"), f = Path.of("F:\\"), g = Path.of("G:\\"),
                h = Path.of("H:\\"), r = Path.of("R:\\"), u = Path.of("U:\\");
        FakeProbe probe = new FakeProbe()
                .volume(d, VolumeProbe.DriveType.FIXED, ntfs(1000 * GIB, 300 * GIB))
                .volume(c, VolumeProbe.DriveType.FIXED, ntfs(500 * GIB, 100 * GIB))
                .volume(e, VolumeProbe.DriveType.REMOTE, ntfs(1, 1))
                .volume(f, VolumeProbe.DriveType.OPTICAL, ntfs(1, 1))
                .volume(g, VolumeProbe.DriveType.FIXED, new VolumeProbe.StoreInfo("Recovery", "NTFS", 2 * GIB, GIB, 4096))
                .volume(h, VolumeProbe.DriveType.FIXED, new VolumeProbe.StoreInfo("", "FAT32", 100L << 20, 50L << 20, 4096))
                .volume(r, VolumeProbe.DriveType.REMOVABLE, null) // empty card reader
                .volume(u, VolumeProbe.DriveType.REMOVABLE, new VolumeProbe.StoreInfo("USB", "exFAT", 64 * GIB, 60 * GIB, 0));
        VolumeService vs = new VolumeService(probe);
        List<StorageVolume> list = vs.volumes();
        assertEquals(List.of("C:\\", "D:\\", "U:\\"), list.stream().map(StorageVolume::id).toList());
        assertEquals(400 * GIB, list.get(0).usedBytes());
        assertTrue(list.get(2).removable());
        assertEquals(StorageVolume.Media.SSD, list.get(0).media());
        vs.volumes();
        vs.volumes();
        assertEquals(3, probe.mediaCalls.get(), "media is asked once per volume");
        assertTrue(vs.remote(Path.of("E:\\Games\\X")));
        assertTrue(vs.remote(Path.of("\\\\server\\share\\X")));
        assertFalse(vs.remote(Path.of("D:\\Games\\X")));
        assertTrue(vs.volumeFor(Path.of("E:\\Games\\X")).isEmpty(), "network drives have no volume");
        assertEquals("D:\\", vs.volumeFor(Path.of("D:\\Games\\X")).orElseThrow().id());

        // A volume mounted in a folder of C: is found for games inside it.
        Path mount = Path.of("C:\\Mount\\Games\\");
        probe.mounts.put(Path.of("C:\\Mount\\Games"), mount);
        probe.volume(mount, VolumeProbe.DriveType.FIXED, ntfs(2000 * GIB, 10 * GIB));
        assertEquals(mount.toString(), vs.volumeFor(Path.of("C:\\Mount\\Games\\Big")).orElseThrow().id());
    }

    @Test
    void volumeSizesAreClampedAndNamesAreShort() {
        var v = new StorageVolume("C:\\", Path.of("C:\\"), null, null, null, null, false, 100, 500, -1);
        assertEquals(100, v.freeBytes(), "free never above total");
        assertEquals(0, v.usedBytes());
        assertEquals("C:", v.shortName());
        assertFalse(v.ntfs());
        assertTrue(VolumeService.reserved(new VolumeProbe.StoreInfo("System Reserved", "NTFS", 600L << 20, 1, 0)));
        assertTrue(VolumeService.reserved(new VolumeProbe.StoreInfo("Recuperação", "NTFS", 600L << 20, 1, 0)));
        assertFalse(VolumeService.reserved(new VolumeProbe.StoreInfo("Jogos", "NTFS", 600 * GIB, 1, 0)));
    }

    @Test
    void installFoldersAreNeverGuessedAndBroadFoldersAreRefused() throws Exception {
        Path broadHome = dir.resolve("home");
        Files.createDirectories(broadHome);
        var vs = new VolumeService(probeFor(dir, 1000 * GIB, 100 * GIB));
        var res = new InstallPathResolver(vs, List.of(broadHome));
        Path real = Files.createDirectories(dir.resolve("Games/Real Game"));

        assertEquals(InstallPathResolver.Status.NOT_INSTALLED, res.resolve(game("local:a", "Local", real).withInstalled(false)).status());
        assertEquals(InstallPathResolver.Status.NO_PATH, res.resolve(game("xbox:b", "Xbox", null)).status());
        assertEquals(InstallPathResolver.Status.NO_PATH, res.resolve(game("xbox:c", "Xbox", Path.of("relative\\dir"))).status());
        assertEquals(InstallPathResolver.Status.OK, res.resolve(game("steam:1", "Steam", real)).status());
        assertEquals(InstallPathResolver.Status.NOT_FOUND, res.resolve(game("steam:2", "Steam", dir.resolve("gone"))).status());
        assertEquals(InstallPathResolver.Status.TOO_BROAD, res.resolve(game("local:d", "Local", dir.getRoot())).status());
        assertEquals(InstallPathResolver.Status.TOO_BROAD, res.resolve(game("local:e", "Local", broadHome)).status());
        Path common = Files.createDirectories(dir.resolve("Lib/steamapps/common"));
        assertEquals(InstallPathResolver.Status.TOO_BROAD, res.resolve(game("local:f", "Local", common)).status());
        assertEquals(InstallPathResolver.Status.TOO_BROAD, res.resolve(game("local:g", "Local", Files.createDirectories(dir.resolve("XboxGames")))).status());

        // Manual game without folder: the executable's folder, never anything wider.
        Path exe = real.resolve("bin/game.exe");
        file(exe, 10);
        Game manual = new Game("local:m", "M", "Local", "", exe.toString(), "", true, "", 0, false);
        assertEquals(exe.getParent().toRealPath(), res.resolve(manual).directory());
        Game noExe = new Game("local:n", "N", "Local", "", real.resolve("readme.txt").toString(), "", true, "", 0, false);
        assertEquals(InstallPathResolver.Status.NO_PATH, res.resolve(noExe).status());
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aGameFolderThatIsAJunctionIsMeasuredWhereItsFilesAre() throws Exception {
        Path target = Files.createDirectories(dir.resolve("Elsewhere/Game"));
        Path link = dir.resolve("Linked");
        Process p = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString()).start();
        assertTrue(p.waitFor(20, TimeUnit.SECONDS));
        try {
            var res = new InstallPathResolver(new VolumeService(probeFor(dir, GIB, 1)), List.of());
            var r = res.resolve(game("local:j", "Local", link));
            assertEquals(InstallPathResolver.Status.OK, r.status());
            assertEquals(target.toRealPath(), r.directory());
        } finally {
            Files.deleteIfExists(link); // removes the junction itself, never its target
        }
    }

    @Test
    void steamAndEpicSizesComeOnlyFromMatchingManifests() throws Exception {
        Path steamapps = dir.resolve("Lib/steamapps");
        Path folder = Files.createDirectories(steamapps.resolve("common/Portal 2"));
        Files.writeString(steamapps.resolve("appmanifest_620.acf"), """
                "AppState"
                {
                  "appid" "620"
                  "name" "Portal 2"
                  "installdir" "Portal 2"
                  "StateFlags" "4"
                  "SizeOnDisk" "12884901888"
                  "LastUpdated" "1700000000"
                }
                """, StandardCharsets.UTF_8);
        Path epicDir = Files.createDirectories(dir.resolve("Epic"));
        Path epicGame = Files.createDirectories(dir.resolve("EpicGames/Hades"));
        Files.writeString(epicDir.resolve("a.item"), "{\"AppName\":\"Min\",\"InstallLocation\":" + json(epicGame)
                + ",\"InstallSize\":15000000000,\"AppVersionString\":\"1.0\"}", StandardCharsets.UTF_8);
        Files.writeString(epicDir.resolve("broken.item"), "{not json", StandardCharsets.UTF_8);
        Files.writeString(epicDir.resolve("other.item"), "{\"AppName\":\"Elsewhere\",\"InstallLocation\":" + json(dir.resolve("x"))
                + ",\"InstallSize\":5}", StandardCharsets.UTF_8);
        var ms = new ManifestSizes(epicDir);

        var steam = ms.size(game("steam:620", "Steam", folder), folder).orElseThrow();
        assertEquals(12 * GIB, steam.bytes());
        assertTrue(steam.settled());
        assertTrue(ms.size(game("steam:999", "Steam", folder), folder).isEmpty(), "no manifest for that app");
        assertTrue(ms.size(game("steam:620", "Steam", dir.resolve("Lib/steamapps/common/Other")), dir.resolve("Lib/steamapps/common/Other")).isEmpty(),
                "installdir must match the folder");

        Files.writeString(steamapps.resolve("appmanifest_620.acf"), """
                "AppState" { "appid" "620" "installdir" "Portal 2" "StateFlags" "6" "SizeOnDisk" "100" "BytesToDownload" "50" "BytesDownloaded" "10" }
                """, StandardCharsets.UTF_8);
        var pending = ms.size(game("steam:620", "Steam", folder), folder).orElseThrow();
        assertFalse(pending.settled(), "an update is pending: shown as estimate");
        assertNotEquals(steam.stamp(), pending.stamp());

        var epic = ms.size(game("epic:Min", "Epic Games", epicGame), epicGame).orElseThrow();
        assertEquals(15_000_000_000L, epic.bytes());
        assertTrue(ms.size(game("epic:Elsewhere", "Epic Games", epicGame), epicGame).isEmpty(), "location must match");
        assertTrue(ms.size(game("local:x", "Local", epicGame), epicGame).isEmpty(), "other platforms record no size");
        assertTrue(new ManifestSizes(null).size(game("epic:Min", "Epic Games", epicGame), epicGame).isEmpty());
    }

    private static String json(Path p) {
        return "\"" + p.toString().replace("\\", "\\\\") + "\"";
    }
}
