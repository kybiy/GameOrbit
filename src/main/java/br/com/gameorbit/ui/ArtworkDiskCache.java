package br.com.gameorbit.ui;

import br.com.gameorbit.Game;
import br.com.gameorbit.GridDb;
import br.com.gameorbit.ManifestParser;
import br.com.gameorbit.NetworkPolicy;
import br.com.gameorbit.service.update.AppVersion;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.scene.image.Image;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

import br.com.gameorbit.ui.Artwork.Kind;

/**
 * Persistent image cache in {@code %LOCALAPPDATA%\\GameOrbit\\cache}: file naming per game and
 * kind, atomic writes (temporary file + move) and trimming to the size limit chosen in Settings,
 * removing the least recently modified files first. Only files with the cache naming pattern are
 * ever deleted.
 */
final class ArtworkDiskCache {
    private static final java.util.regex.Pattern CACHE_NAME = java.util.regex.Pattern.compile(
            "(?:[0-9]+-(?:COVER|BANNER)|(?:art-)?[a-f0-9-]{36})\\.jpg");

    private final Path cache;
    private volatile int limitMb = 256;
    private volatile long diskBytes = -1;

    ArtworkDiskCache(Path cache) {
        this.cache = cache;
    }

    Path directory() {
        return cache;
    }

    int limitMb() {
        return limitMb;
    }

    void limitMb(int mb) {
        limitMb = mb;
    }

    /** Size on disk after the last store/trim; -1 while unknown. */
    long sizeBytes() {
        return diskBytes;
    }

    Path fileFor(Game g, Kind kind, String custom) {
        if (GridDb.isOfficialCdnUrl(custom)) {
            return cache.resolve(UUID.nameUUIDFromBytes(custom.getBytes(StandardCharsets.UTF_8)) + ".jpg");
        }
        if (g.id().matches("steam:[0-9]+")) {
            return cache.resolve(g.id().substring(6) + "-" + kind + ".jpg");
        }
        return cache.resolve("art-" + UUID.nameUUIDFromBytes((g.id() + "-" + kind).getBytes(StandardCharsets.UTF_8)) + ".jpg");
    }

    void safeStore(Path file, byte[] bytes) {
        try {
            store(file, bytes);
        } catch (IOException ignored) {
        }
    }

    synchronized void store(Path file, byte[] bytes) throws IOException {
        Files.createDirectories(cache);
        long previous = Files.isRegularFile(file) ? Files.size(file) : 0;
        Path tmp = Files.createTempFile(cache, "art-", ".tmp");
        try {
            Files.write(tmp, bytes);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
        if (diskBytes >= 0) diskBytes += bytes.length - previous;
        if (diskBytes < 0 || diskBytes > limitMb * 1024L * 1024L) trim(limitMb);
    }

    public synchronized void trim(int mb) throws IOException {
        diskBytes = -1;
        if (!Files.isDirectory(cache)) { diskBytes = 0; return; }
        try (var entries = Files.list(cache)) {
            var files = entries.filter(f -> CACHE_NAME.matcher(f.getFileName().toString()).matches())
                    .map(Path::toFile)
                    .sorted(Comparator.comparingLong(File::lastModified).reversed())
                    .toList();
            long size = 0, kept = 0;
            for (var file : files) {
                long length = file.length();
                size += length;
                if (size > mb * 1024L * 1024L) Files.deleteIfExists(file.toPath());
                else kept += length;
            }
            diskBytes = kept;
        }
    }
}
