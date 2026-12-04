package br.com.gameorbit.storage;

import br.com.gameorbit.Game;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Fakes shared by the storage tests: no real drive, game or manifest is ever read. */
final class StorageTestSupport {
    private StorageTestSupport() {}

    static final long GIB = 1L << 30;

    static void file(Path p, int bytes) throws IOException {
        Files.createDirectories(p.getParent());
        Files.write(p, new byte[bytes]);
    }

    static Game game(String id, String platform, Path folder) {
        return new Game(id, id, platform, folder == null ? "" : folder.toString(), "", "", true, "", 0, false);
    }

    /** One fixed NTFS volume per drive root; media/bus calls are counted. */
    static final class FakeProbe implements VolumeProbe {
        final Map<Path, DriveType> types = new LinkedHashMap<>();
        final Map<Path, StoreInfo> stores = new LinkedHashMap<>();
        final Map<Path, Path> mounts = new LinkedHashMap<>();
        final AtomicInteger mediaCalls = new AtomicInteger();
        StorageVolume.Media media = StorageVolume.Media.SSD;

        FakeProbe volume(Path root, DriveType type, StoreInfo info) {
            types.put(root, type);
            if (info != null) stores.put(root, info);
            return this;
        }

        @Override public List<Path> roots() { return new ArrayList<>(types.keySet()); }

        @Override public DriveType driveType(Path mountRoot) { return types.getOrDefault(mountRoot, DriveType.UNKNOWN); }

        @Override public Path mountRoot(Path path) {
            Path best = null;
            for (var e : mounts.entrySet()) {
                if (path.toAbsolutePath().startsWith(e.getKey()) && (best == null || e.getKey().getNameCount() > best.getNameCount())) best = e.getKey();
            }
            return best != null ? mounts.get(best) : path.getRoot();
        }

        @Override public StoreInfo store(Path mountRoot) throws IOException {
            StoreInfo s = stores.get(mountRoot);
            if (s == null) throw new IOException("not ready");
            return s;
        }

        @Override public StorageVolume.Media media(Path mountRoot) {
            mediaCalls.incrementAndGet();
            return media;
        }

        @Override public StorageVolume.Bus bus(Path mountRoot) { return StorageVolume.Bus.NVME; }
    }

    static VolumeProbe.StoreInfo ntfs(long total, long free) {
        return new VolumeProbe.StoreInfo("Games", "NTFS", total, free, 4096);
    }

    /** Probe whose only volume is the real root of {@code dir} (sizes are fake). */
    static FakeProbe probeFor(Path dir, long total, long free) {
        return new FakeProbe().volume(dir.getRoot(), VolumeProbe.DriveType.FIXED, ntfs(total, free));
    }

    static boolean await(StorageService s) throws InterruptedException {
        return s.awaitIdle(20, TimeUnit.SECONDS);
    }
}
