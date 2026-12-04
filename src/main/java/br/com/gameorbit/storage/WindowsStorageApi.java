package br.com.gameorbit.storage;

import com.sun.jna.Memory;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinNT;
import com.sun.jna.ptr.IntByReference;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Documented Win32 calls used by the Storage page (JNA, no PowerShell, no administrator rights):
 * <ul>
 *   <li>{@code GetDriveTypeW}, {@code GetVolumePathNameW}, {@code GetVolumeNameForVolumeMountPointW};</li>
 *   <li>{@code DeviceIoControl(IOCTL_STORAGE_QUERY_PROPERTY)} with {@code StorageDeviceSeekPenaltyProperty}
 *       (SSD/HDD) and {@code StorageDeviceProperty} (bus type), opened with zero access rights;</li>
 *   <li>{@code GetFileInformationByHandleEx(FileIdBothDirectoryInfo)} to list a directory with logical
 *       size, allocated size, attributes, reparse tag and 64-bit file id in one call per batch.</li>
 * </ul>
 * Nothing here writes to disk or opens files for reading their contents.
 */
final class WindowsStorageApi {
    private WindowsStorageApi() {}

    private static final int IOCTL_STORAGE_QUERY_PROPERTY = 0x002D1400;
    private static final int STORAGE_DEVICE_PROPERTY = 0;
    private static final int STORAGE_DEVICE_SEEK_PENALTY_PROPERTY = 7;
    private static final int FILE_LIST_DIRECTORY = 0x0001;
    private static final int SHARE_ALL = 0x7;
    private static final int OPEN_EXISTING = 3;
    private static final int FLAG_BACKUP_SEMANTICS = 0x02000000;
    private static final int FLAG_OPEN_REPARSE_POINT = 0x00200000;
    private static final int FILE_ID_BOTH_DIRECTORY_INFO = 10;
    private static final int FILE_ID_BOTH_DIRECTORY_RESTART_INFO = 11;
    private static final int ATTR_DIRECTORY = 0x10;
    private static final int ATTR_REPARSE_POINT = 0x400;
    /** Microsoft-defined bit of reparse tags that redirect to another name (symlinks, junctions...). */
    private static final int REPARSE_TAG_NAME_SURROGATE = 0x20000000;
    private static final int ERROR_FILE_NOT_FOUND = 2, ERROR_PATH_NOT_FOUND = 3, ERROR_ACCESS_DENIED = 5,
            ERROR_NO_MORE_FILES = 18, ERROR_DIRECTORY = 267;

    private static Kernel32 k() {
        return Kernel32.INSTANCE;
    }

    /** {@code \\?\} form so paths longer than MAX_PATH also work. */
    static String extended(String path) {
        if (path.startsWith("\\\\?\\") || path.startsWith("\\\\.\\")) return path;
        if (path.startsWith("\\\\")) return "\\\\?\\UNC\\" + path.substring(2);
        return "\\\\?\\" + path;
    }

    static final class Probe implements VolumeProbe {
        @Override public List<Path> roots() {
            List<Path> out = new ArrayList<>();
            java.nio.file.FileSystems.getDefault().getRootDirectories().forEach(out::add);
            return out;
        }

        @Override public DriveType driveType(Path mountRoot) {
            String r = withSlash(mountRoot.toString());
            return switch (k().GetDriveType(r)) {
                case WinBase.DRIVE_FIXED -> DriveType.FIXED;
                case WinBase.DRIVE_REMOVABLE -> DriveType.REMOVABLE;
                case WinBase.DRIVE_REMOTE -> DriveType.REMOTE;
                case WinBase.DRIVE_CDROM -> DriveType.OPTICAL;
                case WinBase.DRIVE_RAMDISK -> DriveType.RAM;
                case WinBase.DRIVE_NO_ROOT_DIR -> DriveType.NO_ROOT;
                default -> DriveType.UNKNOWN;
            };
        }

        @Override public Path mountRoot(Path path) {
            char[] buf = new char[32768];
            String p = path.toAbsolutePath().normalize().toString();
            if (!k().GetVolumePathName(p, buf, buf.length)) return null;
            String root = com.sun.jna.Native.toString(buf);
            if (root.startsWith("\\\\?\\")) root = root.substring(4);
            return root.isBlank() ? null : Path.of(withSlash(root));
        }

        @Override public StoreInfo store(Path mountRoot) throws IOException {
            return new NioProbe().store(mountRoot);
        }

        @Override public StorageVolume.Media media(Path mountRoot) {
            try (Memory out = new Memory(12)) {
                out.clear();
                if (!query(mountRoot, STORAGE_DEVICE_SEEK_PENALTY_PROPERTY, out)) return StorageVolume.Media.UNKNOWN;
                return out.getByte(8) != 0 ? StorageVolume.Media.HDD : StorageVolume.Media.SSD;
            } catch (RuntimeException | Error e) {
                return StorageVolume.Media.UNKNOWN;
            }
        }

        @Override public StorageVolume.Bus bus(Path mountRoot) {
            try (Memory out = new Memory(1024)) {
                out.clear();
                if (!query(mountRoot, STORAGE_DEVICE_PROPERTY, out)) return StorageVolume.Bus.UNKNOWN;
                return bus(out.getInt(28));
            } catch (RuntimeException | Error e) {
                return StorageVolume.Bus.UNKNOWN;
            }
        }

        static StorageVolume.Bus bus(int type) {
            return switch (type) {
                case 17 -> StorageVolume.Bus.NVME;
                case 11 -> StorageVolume.Bus.SATA;
                case 7 -> StorageVolume.Bus.USB;
                case 10 -> StorageVolume.Bus.SAS;
                case 1 -> StorageVolume.Bus.SCSI;
                case 14, 15 -> StorageVolume.Bus.VIRTUAL;
                case 0 -> StorageVolume.Bus.UNKNOWN;
                default -> StorageVolume.Bus.OTHER;
            };
        }

        private static boolean query(Path mountRoot, int property, Memory out) {
            char[] name = new char[64];
            if (!k().GetVolumeNameForVolumeMountPoint(withSlash(mountRoot.toString()), name, name.length)) return false;
            String volume = com.sun.jna.Native.toString(name);
            if (volume.endsWith("\\")) volume = volume.substring(0, volume.length() - 1);
            WinNT.HANDLE h = k().CreateFile(volume, 0, 0x3, null, OPEN_EXISTING, 0, null);
            if (h == null || WinBase.INVALID_HANDLE_VALUE.equals(h)) return false;
            try (Memory in = new Memory(12)) {
                in.clear();
                in.setInt(0, property);
                in.setInt(4, 0); // PropertyStandardQuery
                IntByReference returned = new IntByReference();
                return k().DeviceIoControl(h, IOCTL_STORAGE_QUERY_PROPERTY, in, (int) in.size(), out, (int) out.size(), returned, null)
                        && returned.getValue() >= Math.min(12, out.size());
            } finally {
                k().CloseHandle(h);
            }
        }

        private static String withSlash(String s) {
            return s.endsWith("\\") ? s : s + "\\";
        }
    }

    /**
     * Directory listing with {@code FileIdBothDirectoryInfo}: logical size ({@code EndOfFile}), real
     * allocation ({@code AllocationSize}), attributes and file id, one handle per directory.
     * Per [MS-FSCC] 2.4.17, {@code EaSize} holds the reparse tag when the entry is a reparse point.
     */
    static final class Lister implements DirectoryLister, AutoCloseable {
        private final Memory buffer = new Memory(64 * 1024);

        @Override public Listing list(String directory, Entries out) {
            WinNT.HANDLE h = k().CreateFile(extended(directory), FILE_LIST_DIRECTORY, SHARE_ALL, null, OPEN_EXISTING,
                    FLAG_BACKUP_SEMANTICS | FLAG_OPEN_REPARSE_POINT, null);
            if (h == null || WinBase.INVALID_HANDLE_VALUE.equals(h)) return error(k().GetLastError());
            try {
                int infoClass = FILE_ID_BOTH_DIRECTORY_RESTART_INFO;
                while (true) {
                    buffer.clear();
                    if (!k().GetFileInformationByHandleEx(h, infoClass, buffer, new WinDef.DWORD(buffer.size()))) {
                        int err = k().GetLastError();
                        if (err == ERROR_NO_MORE_FILES) return Listing.OK;
                        return error(err);
                    }
                    infoClass = FILE_ID_BOTH_DIRECTORY_INFO;
                    int offset = 0;
                    while (true) {
                        int next = buffer.getInt(offset);
                        long logical = buffer.getLong(offset + 40);
                        long allocated = buffer.getLong(offset + 48);
                        int attributes = buffer.getInt(offset + 56);
                        int nameBytes = buffer.getInt(offset + 60);
                        int reparseTag = buffer.getInt(offset + 64);
                        long fileId = buffer.getLong(offset + 96);
                        String name = new String(buffer.getCharArray(offset + 104, nameBytes / 2));
                        if (!name.equals(".") && !name.equals("..")) {
                            boolean dir = (attributes & ATTR_DIRECTORY) != 0;
                            boolean reparse = (attributes & ATTR_REPARSE_POINT) != 0;
                            // Unknown tag on a directory: treat as a link (never enter it).
                            boolean surrogate = reparse && ((reparseTag & REPARSE_TAG_NAME_SURROGATE) != 0 || (dir && reparseTag == 0));
                            out.entry(name, dir, surrogate, dir ? 0 : logical, dir ? 0 : allocated, fileId);
                        }
                        if (next <= 0) break;
                        offset += next;
                        if (offset >= buffer.size()) break;
                    }
                }
            } finally {
                k().CloseHandle(h);
            }
        }

        private static Listing error(int code) {
            return switch (code) {
                case ERROR_ACCESS_DENIED -> Listing.ACCESS_DENIED;
                case ERROR_FILE_NOT_FOUND, ERROR_PATH_NOT_FOUND, ERROR_DIRECTORY -> Listing.GONE;
                default -> Listing.FAILED;
            };
        }

        @Override public boolean reportsAllocation() { return true; }

        @Override public boolean reportsFileIds() { return true; }

        @Override public void close() {
            buffer.close();
        }
    }

    static boolean available() {
        try {
            return com.sun.jna.Platform.isWindows() && k() != null;
        } catch (Throwable e) {
            return false;
        }
    }

    static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
