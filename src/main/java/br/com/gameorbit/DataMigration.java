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
        NO_LEGACY_DATA
    }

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
                if (e instanceof IOException io) throw io;
                throw new UserMessageException("error.migration.failed", "Migration failed: " + e.getMessage(), e);
            }
            return new Result(Status.MIGRATED, backupDir, "Migrated safely from GameShelf to GameOrbit");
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
        Path backupDir = legacy.resolve("backup-before-gameorbit-" + TS.format(Instant.now()) + "-" + UUID.randomUUID().toString().substring(0, 6));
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
