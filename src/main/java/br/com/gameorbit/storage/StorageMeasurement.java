package br.com.gameorbit.storage;

import java.time.Instant;
import java.util.Objects;

/**
 * Result for one game on the Storage page.
 *
 * @param gameId         library id
 * @param installDir     measured folder (real path), or empty when there is none
 * @param volumeId       volume that holds the folder ({@link StorageVolume#id()}), or empty
 * @param logicalBytes   sum of file sizes; -1 when there is no size (never shown as 0 bytes)
 * @param allocatedBytes space allocated on disk; -1 when unknown
 * @param allocatedExact true when {@code allocatedBytes} came from the file system, false for an estimate
 * @param files          files counted (0 for a manifest size)
 * @param source         where the size came from
 * @param measuredAt     when the size was read
 * @param accuracy       how far the number can be trusted
 * @param status         state of the measurement
 * @param stamp          manifest stamp at measurement time (cache invalidation), may be empty
 */
public record StorageMeasurement(String gameId, String installDir, String volumeId, long logicalBytes,
                                 long allocatedBytes, boolean allocatedExact, long files, Source source,
                                 Instant measuredAt, Accuracy accuracy, Status status, String stamp) {
    public enum Source { STEAM_MANIFEST, EPIC_MANIFEST, DISK_WALK, NONE }

    /** EXACT: complete walk or settled platform manifest. ESTIMATE: pending update, or estimated allocation. PARTIAL: some folders unreadable. */
    public enum Accuracy { EXACT, ESTIMATE, PARTIAL, NONE }

    public enum Status {
        MEASURED, PARTIAL, PENDING, MEASURING, INACCESSIBLE, NOT_FOUND, NO_PATH, NETWORK, TOO_BROAD,
        NOT_INSTALLED, CANCELLED, FAILED;

        /** Statuses that carry a usable size. */
        public boolean hasSize() {
            return this == MEASURED || this == PARTIAL;
        }
    }

    public StorageMeasurement {
        Objects.requireNonNull(gameId, "gameId");
        installDir = installDir == null ? "" : installDir;
        volumeId = volumeId == null ? "" : volumeId;
        source = source == null ? Source.NONE : source;
        accuracy = accuracy == null ? Accuracy.NONE : accuracy;
        status = status == null ? Status.FAILED : status;
        stamp = stamp == null ? "" : stamp;
        if (!status.hasSize()) logicalBytes = -1;
    }

    /** A game without a size (pending, inaccessible, no path...). */
    public static StorageMeasurement without(String gameId, String dir, String volumeId, Status status, Instant at) {
        return new StorageMeasurement(gameId, dir, volumeId, -1, -1, false, 0, Source.NONE, at, Accuracy.NONE, status, "");
    }

    public boolean hasSize() {
        return status.hasSize() && logicalBytes >= 0;
    }

    /**
     * Bytes used for the drive bar: real allocation when the file system reported it, otherwise the
     * logical size (manifest sizes and the portable walker); see {@link StorageAggregator}.
     */
    public long diskBytes() {
        if (!hasSize()) return 0;
        return allocatedExact && allocatedBytes >= 0 ? allocatedBytes : logicalBytes;
    }

    public StorageMeasurement withStatus(Status next) {
        return new StorageMeasurement(gameId, installDir, volumeId, logicalBytes, allocatedBytes, allocatedExact, files,
                source, measuredAt, accuracy, next, stamp);
    }
}
