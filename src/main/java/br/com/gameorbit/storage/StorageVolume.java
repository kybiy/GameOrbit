package br.com.gameorbit.storage;

import java.nio.file.Path;
import java.util.Objects;

/**
 * One local volume (drive letter or folder mount point) that can hold games.
 *
 * <p>Sizes come from {@link java.nio.file.FileStore}: {@code totalBytes} is the volume size and
 * {@code freeBytes} the unallocated space, so {@link #usedBytes()} is what the file system reports as
 * in use (all users, including system files). Network, optical, RAM and recovery/reserved volumes are
 * never represented (see {@link VolumeService}).
 *
 * @param id         stable key of the volume in this session: its mount root, e.g. {@code C:\}
 * @param root       the mount root as a path
 * @param label      volume label (may be empty)
 * @param fileSystem file system name reported by Windows ("NTFS", "ReFS", "exFAT"...)
 * @param media      SSD/HDD only when a documented storage API answered; otherwise {@link Media#UNKNOWN}
 * @param bus        bus reported by the same API (NVMe, SATA, USB...); {@link Bus#UNKNOWN} otherwise
 * @param removable  true when Windows reports the drive as removable
 * @param blockSize  allocation unit in bytes (0 when unknown)
 */
public record StorageVolume(String id, Path root, String label, String fileSystem, Media media, Bus bus,
                            boolean removable, long totalBytes, long freeBytes, long blockSize) {
    /** Kind of physical media, only from IOCTL_STORAGE_QUERY_PROPERTY (seek penalty). */
    public enum Media { SSD, HDD, UNKNOWN }

    /** Storage bus from IOCTL_STORAGE_QUERY_PROPERTY (StorageDeviceProperty). */
    public enum Bus { NVME, SATA, USB, SAS, SCSI, VIRTUAL, OTHER, UNKNOWN }

    public StorageVolume {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(root, "root");
        label = label == null ? "" : label;
        fileSystem = fileSystem == null ? "" : fileSystem;
        media = media == null ? Media.UNKNOWN : media;
        bus = bus == null ? Bus.UNKNOWN : bus;
        totalBytes = Math.max(0, totalBytes);
        freeBytes = Math.max(0, Math.min(freeBytes, totalBytes));
        blockSize = Math.max(0, blockSize);
    }

    /** Space in use as reported by the file system; never negative. */
    public long usedBytes() {
        return totalBytes - freeBytes;
    }

    /** Drive letter form ("C:") when the root is a drive letter, else the mount folder. */
    public String shortName() {
        String s = id.endsWith("\\") && id.length() > 1 ? id.substring(0, id.length() - 1) : id;
        return s.isEmpty() ? id : s;
    }

    /** True for file systems where 64-bit file ids identify a file (used for hard link deduplication). */
    public boolean ntfs() {
        return fileSystem.equalsIgnoreCase("NTFS");
    }
}
