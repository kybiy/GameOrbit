package br.com.gameorbit.storage;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * Operating-system questions needed by {@link VolumeService}. The Windows implementation uses JNA
 * ({@link WindowsStorageApi}); tests use a fake, so no real drive is ever required.
 */
public interface VolumeProbe {
    /** Drive type as answered by {@code GetDriveTypeW}. */
    enum DriveType { FIXED, REMOVABLE, REMOTE, OPTICAL, RAM, NO_ROOT, UNKNOWN }

    /** File system facts of one mounted volume (from {@link java.nio.file.FileStore}). */
    record StoreInfo(String label, String fileSystem, long totalBytes, long freeBytes, long blockSize) {}

    /** Drive-letter roots ({@code C:\}, {@code D:\}...). */
    List<Path> roots();

    DriveType driveType(Path mountRoot);

    /** Mount root of the volume that holds {@code path} ({@code GetVolumePathNameW}); null if unknown. */
    Path mountRoot(Path path);

    StoreInfo store(Path mountRoot) throws IOException;

    /** SSD/HDD from the seek-penalty property, or UNKNOWN when the documented query is unavailable. */
    StorageVolume.Media media(Path mountRoot);

    StorageVolume.Bus bus(Path mountRoot);

    /** Probe for the current operating system (JNA on Windows, NIO only elsewhere). */
    static VolumeProbe system() {
        return com.sun.jna.Platform.isWindows() ? new WindowsStorageApi.Probe() : new NioProbe();
    }

    /** Portable probe: every NIO root is treated as a fixed drive; media is never guessed. */
    final class NioProbe implements VolumeProbe {
        @Override public List<Path> roots() {
            List<Path> out = new java.util.ArrayList<>();
            java.nio.file.FileSystems.getDefault().getRootDirectories().forEach(out::add);
            return out;
        }

        @Override public DriveType driveType(Path mountRoot) { return DriveType.FIXED; }

        @Override public Path mountRoot(Path path) {
            try {
                Path p = path.toAbsolutePath().normalize();
                var store = java.nio.file.Files.getFileStore(p);
                Path best = p.getRoot();
                for (Path cur = p; cur != null; cur = cur.getParent()) {
                    try {
                        if (java.nio.file.Files.getFileStore(cur).equals(store)) best = cur;
                        else break;
                    } catch (IOException e) {
                        break;
                    }
                }
                return best;
            } catch (IOException | RuntimeException e) {
                return path.getRoot();
            }
        }

        @Override public StoreInfo store(Path mountRoot) throws IOException {
            var s = java.nio.file.Files.getFileStore(mountRoot);
            long block;
            try {
                block = s.getBlockSize();
            } catch (UnsupportedOperationException e) {
                block = 0;
            }
            return new StoreInfo(s.name(), s.type(), s.getTotalSpace(), s.getUnallocatedSpace(), block);
        }

        @Override public StorageVolume.Media media(Path mountRoot) { return StorageVolume.Media.UNKNOWN; }

        @Override public StorageVolume.Bus bus(Path mountRoot) { return StorageVolume.Bus.UNKNOWN; }
    }
}
