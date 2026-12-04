package br.com.gameorbit;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Safely migrates user data from %LOCALAPPDATA%\GameShelf to %LOCALAPPDATA%\GameOrbit.
 * Idempotent, backup-first, WAL-aware, integrity-checked, and never deletes the legacy folder.
 */
public final class DataMigration {
    public enum Status {
        MIGRATED,
        ALREADY_EXISTS,
        NO_LEGACY_DATA,
        /** GameShelf was already migrated before: its data is older than what GameOrbit had, so it is not imported again. */
        STALE_LEGACY_SKIPPED
    }

    /** Written into the legacy folder after a successful migration; the legacy data is never imported again. */
    static final String LEGACY_MIGRATED_MARKER = ".migrated-to-gameorbit";
    static final String BACKUP_PREFIX = "backup-before-gameorbit-";
    static final String INCOMPLETE_BACKUP_PREFIX = "incomplete-backup-before-gameorbit-";

    public record Result(Status status, Path backupDir, String message) {}

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    private DataMigration() {}

    public static Result migrateIfNeeded(Path legacyDir, Path targetDir) throws IOException {
        if (legacyDir == null || targetDir == null) {
            return new Result(Status.NO_LEGACY_DATA, null, "No directory specified");
        }
        Path legacy = legacyDir.toAbsolutePath().normalize();
        Path target = targetDir.toAbsolutePath().normalize();
        if (legacy.equals(target)) {
            return new Result(Status.ALREADY_EXISTS, null, "Target matches legacy directory");
        }
        if (Files.isRegularFile(target.resolve("library.db")) || Files.exists(target.resolve(".migrated-from-gameshelf"))) {
            return new Result(Status.ALREADY_EXISTS, null, "GameOrbit data already exists");
        }
        if (!Files.isDirectory(legacy)) {
            return new Result(Status.NO_LEGACY_DATA, null, "Legacy directory not found");
        }
        boolean hasLegacyDb = Files.isRegularFile(legacy.resolve("library.db"));
        boolean hasLegacyProps = Files.isRegularFile(legacy.resolve("library.properties"));
        if (!hasLegacyDb && !hasLegacyProps) {
            return new Result(Status.NO_LEGACY_DATA, null, "No legacy library database found");
        }
        String evidence = previousMigrationEvidence(legacy, target);
        if (evidence != null) {
            // GameOrbit data existed before and is gone now (for example, removed by an old installer).
            // Importing GameShelf again would bring back data from before the first migration, so start
            // without it; GameShelf and any recovery copy stay untouched for a manual restore.
            String message = "GameShelf data was already migrated to GameOrbit (" + evidence + "); it was not imported again. "
                    + "Recovery copies, if any, are in " + target.resolveSibling(InstallerRecovery.RECOVERY_DIR);
            log(target, message);
            return new Result(Status.STALE_LEGACY_SKIPPED, null, message);
        }

        try (FileChannel ch = FileChannel.open(legacy.resolve("instance.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             FileLock lock = tryAcquireLock(ch)) {
            if (lock == null) {
                throw new UserMessageException("error.migration.legacyRunning", "Legacy GameShelf instance is still running. Close it before migrating to GameOrbit.");
            }

            Path backupDir = createBackup(legacy);
            Path parent = target.getParent();
            if (parent != null) Files.createDirectories(parent);
            Path staging = target.resolveSibling(".gameorbit-migration-" + UUID.randomUUID());
            Files.createDirectories(staging);

            try {
                if (hasLegacyDb) {
                    migrateSqlite(legacy.resolve("library.db"), staging.resolve("library.db"));
                }
                if (hasLegacyProps) {
                    Files.copy(legacy.resolve("library.properties"), staging.resolve("library.properties"), StandardCopyOption.REPLACE_EXISTING);
                }
                Path legacyCache = legacy.resolve("cache");
                if (Files.isDirectory(legacyCache)) {
                    copyDirectory(legacyCache, staging.resolve("cache"));
                }
                Files.writeString(staging.resolve(".migrated-from-gameshelf"),
                        "migratedAt=" + Instant.now() + System.lineSeparator() + "backup=" + backupDir + System.lineSeparator(),
                        StandardCharsets.UTF_8);

                commitStaging(staging, target);
            } catch (Exception e) {
                deleteQuietly(staging);
                markIncomplete(backupDir);
                if (e instanceof IOException io) throw io;
                throw new UserMessageException("error.migration.failed", "Migration failed: " + e.getMessage(), e);
            }
            try {
                Files.writeString(legacy.resolve(LEGACY_MIGRATED_MARKER),
                        "migratedAt=" + Instant.now() + System.lineSeparator() + "target=" + target + System.lineSeparator(),
                        StandardCharsets.UTF_8);
            } catch (IOException e) {
                // The backup folder written above is also evidence of this migration.
                log(target, "Could not write " + LEGACY_MIGRATED_MARKER + ": " + e.getMessage());
            }
            return new Result(Status.MIGRATED, backupDir, "Migrated safely from GameShelf to GameOrbit");
        }
    }

    /** Returns why GameShelf counts as already migrated, or null when it never was. */
    static String previousMigrationEvidence(Path legacy, Path target) throws IOException {
        if (Files.exists(legacy.resolve(LEGACY_MIGRATED_MARKER))) return LEGACY_MIGRATED_MARKER;
        try (var entries = Files.list(legacy)) {
            var backup = entries.filter(Files::isDirectory)
                    .map(p -> p.getFileName().toString())
                    .filter(n -> n.startsWith(BACKUP_PREFIX))
                    .findFirst();
            if (backup.isPresent()) return backup.get();
        }
        Path recoveryRoot = target.resolveSibling(InstallerRecovery.RECOVERY_DIR);
        if (Files.isDirectory(recoveryRoot) && !InstallerRecovery.verifiedCopies(recoveryRoot).isEmpty()) {
            return InstallerRecovery.RECOVERY_DIR;
        }
        return null;
    }

    /** A backup of a failed migration does not count as evidence that GameShelf was migrated. */
    private static void markIncomplete(Path backupDir) {
        try {
            Files.move(backupDir, backupDir.resolveSibling(
                    INCOMPLETE_BACKUP_PREFIX + backupDir.getFileName().toString().substring(BACKUP_PREFIX.length())));
        } catch (IOException | RuntimeException ignored) {
            // Kept as is: the next start then skips the import instead of risking stale data.
        }
    }

    private static void log(Path target, String message) {
        try {
            Files.createDirectories(target);
            new br.com.gameorbit.service.diagnostics.AppLogger(target).warn("Migration", message);
        } catch (IOException | RuntimeException ignored) {
            // Logging is optional here.
        }
    }

    private static FileLock tryAcquireLock(FileChannel ch) throws IOException {
        try {
            return ch.tryLock();
        } catch (OverlappingFileLockException e) {
            return null;
        }
    }

    private static Path createBackup(Path legacy) throws IOException {
        Path backupDir = legacy.resolve(BACKUP_PREFIX + TS.format(Instant.now()) + "-" + UUID.randomUUID().toString().substring(0, 6));
        Files.createDirectories(backupDir);
        for (String file : List.of("library.db", "library.db-wal", "library.db-shm", "library.properties")) {
            Path src = legacy.resolve(file);
            if (Files.isRegularFile(src)) {
                Files.copy(src, backupDir.resolve(file), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        return backupDir;
    }

    private static void migrateSqlite(Path sourceDb, Path destDb) throws IOException {
        var config = new org.sqlite.SQLiteConfig();
        config.setBusyTimeout(5000);
        try (Connection src = config.createConnection("jdbc:sqlite:" + sourceDb.toAbsolutePath());
             Statement st = src.createStatement()) {
            try {
                st.execute("PRAGMA wal_checkpoint(TRUNCATE)");
            } catch (SQLException ignored) {
                // Non-WAL databases or read-only journal states can skip checkpoint
            }
            verifyIntegrity(st, "Source");
            try (var vacuum = src.prepareStatement("VACUUM INTO ?")) {
                vacuum.setString(1, destDb.toAbsolutePath().toString());
                vacuum.execute();
            }
        } catch (SQLException e) {
            throw new IOException("Failed to read legacy SQLite database: " + e.getMessage(), e);
        }

        try (Connection dst = config.createConnection("jdbc:sqlite:" + destDb.toAbsolutePath());
             Statement st = dst.createStatement()) {
            verifyIntegrity(st, "Migrated");
        } catch (SQLException e) {
            throw new IOException("Failed to verify migrated SQLite database: " + e.getMessage(), e);
        }
    }

    private static void verifyIntegrity(Statement st, String label) throws SQLException, IOException {
        try (ResultSet rs = st.executeQuery("PRAGMA integrity_check")) {
            if (!rs.next() || !"ok".equalsIgnoreCase(rs.getString(1))) {
                String detail = rs.getRow() > 0 ? rs.getString(1) : "empty";
                throw new IOException(label + " SQLite integrity check failed: " + detail);
            }
        }
    }

    private static void commitStaging(Path staging, Path target) throws IOException {
        Files.createDirectories(target);
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(staging)) {
            for (Path entry : entries) {
                Path dest = target.resolve(entry.getFileName());
                if (Files.isDirectory(entry) && Files.exists(dest)) {
                    copyDirectory(entry, dest);
                    deleteQuietly(entry);
                } else {
                    Files.move(entry, dest, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
        deleteQuietly(staging);
    }

    private static void copyDirectory(Path source, Path target) throws IOException {
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Files.createDirectories(target.resolve(source.relativize(dir)));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Path dst = target.resolve(source.relativize(file));
                if (!Files.exists(dst)) {
                    Files.copy(file, dst);
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void deleteQuietly(Path root) {
        if (root == null || !Files.exists(root)) return;
        try (var walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        } catch (IOException ignored) {}
    }
}
