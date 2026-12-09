package br.com.gameorbit;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Single-instance lock for the GameOrbit data folder. It is acquired before anything touches the
 * data, including the GameShelf → GameOrbit migration, so only the instance that owns the lock can
 * migrate; a second instance only asks the first one to show its window and exits.
 */
final class InstanceGuard implements AutoCloseable {
    static final String LOCK_FILE = "instance.lock";
    static final String SHOW_REQUEST = "show-window.request";
    /**
     * Written by the installer before it replaces or removes the program (scripts/new-installer-resources.ps1).
     * Only the instance that holds this folder's lock reads it, saves, and exits normally; nothing is killed.
     */
    static final String CLOSE_FOR_UPDATE_REQUEST = "close-for-update.request";

    private final FileChannel channel;
    private final FileLock lock;

    private InstanceGuard(FileChannel channel, FileLock lock) {
        this.channel = channel;
        this.lock = lock;
    }

    /** Returns the guard, or null when another instance (any process) already holds the lock. */
    static InstanceGuard tryAcquire(Path dataDir) throws IOException {
        Files.createDirectories(dataDir);
        FileChannel channel = FileChannel.open(dataDir.resolve(LOCK_FILE), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            FileLock lock;
            try {
                lock = channel.tryLock();
            } catch (OverlappingFileLockException sameProcess) {
                lock = null;
            }
            if (lock == null) {
                channel.close();
                return null;
            }
            return new InstanceGuard(channel, lock);
        } catch (IOException | RuntimeException e) {
            channel.close();
            throw e;
        }
    }

    /** Asks the running instance to bring its window to the front (it polls for this file). */
    static void signalRunningInstance(Path dataDir) throws IOException {
        try {
            Files.createFile(dataDir.resolve(SHOW_REQUEST));
        } catch (FileAlreadyExistsException pending) {
            // A request is already waiting to be picked up.
        }
    }

    /**
     * Startup order: lock the GameOrbit folder, then migrate legacy GameShelf data (which itself
     * requires the legacy GameShelf lock). On any failure the lock is released before rethrowing.
     *
     * @return the held guard, or null after signalling an instance that is already running
     */
    static InstanceGuard acquireAndMigrate(Path legacyDir, Path dataDir) throws IOException {
        return acquireAndMigrate(legacyDir, dataDir, true);
    }

    /**
     * @param showRunning false for an automatic start at Windows sign-in: when GameOrbit is already
     *                    running, this start exits without bringing the running window to the front
     */
    static InstanceGuard acquireAndMigrate(Path legacyDir, Path dataDir, boolean showRunning) throws IOException {
        InstanceGuard guard = tryAcquire(dataDir);
        if (guard == null) {
            if (showRunning) signalRunningInstance(dataDir);
            return null;
        }
        try {
            DataMigration.migrateIfNeeded(legacyDir, dataDir);
            return guard;
        } catch (IOException | RuntimeException e) {
            guard.close();
            throw e;
        }
    }

    @Override public void close() throws IOException {
        try {
            if (lock.isValid()) lock.release();
        } finally {
            channel.close();
        }
    }
}
