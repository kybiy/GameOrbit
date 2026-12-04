package br.com.gameorbit.storage;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Local volumes for the Storage page.
 *
 * <p>Only fixed and removable drives are listed. Network, optical and RAM drives are skipped without
 * touching their file system (so a disconnected network share cannot freeze the page). Recovery,
 * EFI and "System Reserved" partitions are skipped by label, and small FAT volumes (EFI-style) by
 * size. A game on a volume mounted in a folder still gets its volume through {@link #volumeFor}.
 *
 * <p>SSD/HDD and bus type are asked once per volume and kept for the session (they do not change).
 */
public final class VolumeService {
    private static final Pattern RESERVED_LABEL = Pattern.compile(
            "(?i)^(recovery|recupera\\p{L}+o|windows ?re( tools)?|winre( tools)?|system reserved|reservado pelo sistema|efi|esp|system)$");
    private static final long SMALL_VOLUME = 1L << 30;

    private final VolumeProbe probe;
    private final Map<String, StorageVolume.Media> media = new HashMap<>();
    private final Map<String, StorageVolume.Bus> bus = new HashMap<>();

    public VolumeService(VolumeProbe probe) {
        this.probe = Objects.requireNonNull(probe);
    }

    public static VolumeService system() {
        return new VolumeService(VolumeProbe.system());
    }

    /** Drive-letter volumes that can hold games, sorted by letter. */
    public synchronized List<StorageVolume> volumes() {
        List<StorageVolume> out = new ArrayList<>();
        for (Path root : probe.roots()) {
            describe(root).ifPresent(out::add);
        }
        out.sort(Comparator.comparing(StorageVolume::id, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    /** The listed volume that holds {@code path}, or a folder-mounted volume; empty for network or unknown. */
    public synchronized Optional<StorageVolume> volumeFor(Path path) {
        Path root;
        try {
            root = probe.mountRoot(path);
        } catch (RuntimeException e) {
            root = null;
        }
        if (root == null) root = path.getRoot();
        if (root == null) return Optional.empty();
        return describe(root);
    }

    /** True when the drive of {@code path} is a network drive (never measured). */
    public boolean remote(Path path) {
        Path root = path.getRoot();
        if (root == null) return false;
        if (root.toString().startsWith("\\\\")) return true;
        try {
            return probe.driveType(root) == VolumeProbe.DriveType.REMOTE;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private Optional<StorageVolume> describe(Path root) {
        String id = root.toString();
        if (id.startsWith("\\\\")) return Optional.empty();
        VolumeProbe.DriveType type;
        try {
            type = probe.driveType(root);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
        if (type != VolumeProbe.DriveType.FIXED && type != VolumeProbe.DriveType.REMOVABLE) return Optional.empty();
        VolumeProbe.StoreInfo info;
        try {
            info = probe.store(root);
        } catch (IOException | RuntimeException e) {
            return Optional.empty(); // not ready (empty card reader, locked BitLocker drive...)
        }
        if (reserved(info)) return Optional.empty();
        String key = id.toLowerCase(Locale.ROOT);
        StorageVolume.Media m = media.computeIfAbsent(key, k -> safeMedia(root));
        StorageVolume.Bus b = bus.computeIfAbsent(key, k -> safeBus(root));
        return Optional.of(new StorageVolume(id, root, info.label(), info.fileSystem(), m, b,
                type == VolumeProbe.DriveType.REMOVABLE, info.totalBytes(), info.freeBytes(), info.blockSize()));
    }

    static boolean reserved(VolumeProbe.StoreInfo info) {
        String label = info.label() == null ? "" : info.label().strip();
        if (RESERVED_LABEL.matcher(label).matches()) return true;
        if (info.totalBytes() <= 0) return true;
        String fs = info.fileSystem() == null ? "" : info.fileSystem().toUpperCase(Locale.ROOT);
        return info.totalBytes() < SMALL_VOLUME && fs.startsWith("FAT") && !fs.equals("EXFAT");
    }

    private StorageVolume.Media safeMedia(Path root) {
        try {
            return probe.media(root);
        } catch (RuntimeException | Error e) {
            return StorageVolume.Media.UNKNOWN;
        }
    }

    private StorageVolume.Bus safeBus(Path root) {
        try {
            return probe.bus(root);
        } catch (RuntimeException | Error e) {
            return StorageVolume.Bus.UNKNOWN;
        }
    }
}
