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

import static br.com.gameorbit.ui.ArtworkHttp.MAX_IMAGE_BYTES;
import static br.com.gameorbit.ui.ArtworkHttp.hasMinimumDimensions;

/**
 * Finds artwork the game's own launcher already keeps on disk (Steam library cache, launcher image
 * folders), so no download is needed. Files are read with the same 12 MB limit and minimum size
 * checks used for downloads.
 */
final class LocalArtworkFinder {
    private final Supplier<List<Path>> steamRootsSupplier;

    LocalArtworkFinder(Supplier<List<Path>> steamRootsSupplier) {
        this.steamRootsSupplier = steamRootsSupplier;
    }

    record LocalAssetResult(String source, byte[] bytes, String detail) {}

    LocalAssetResult find(Game g, Kind kind) {
        if (g.id().matches("steam:[0-9]+")) {
            String appId = g.id().substring("steam:".length());
            List<String> preferredNames = kind == Kind.COVER
                    ? List.of("library_600x900.jpg", "library_capsule.jpg", "header.jpg", "library_header.jpg")
                    : List.of("library_hero.jpg", "library_header.jpg", "header.jpg");

            for (Path steamRoot : steamRootsSupplier.get()) {
                if (steamRoot == null) continue;
                Path libCache = steamRoot.resolve("appcache").resolve("librarycache");
                if (!Files.isDirectory(libCache)) continue;

                // Direct & hashed subdirs inside appcache/librarycache/<appId> (depth <= 2)
                Path appDir = libCache.resolve(appId);
                if (Files.isDirectory(appDir)) {
                    for (String targetName : preferredNames) {
                        Path match = findFileShallow(appDir, targetName, 2);
                        if (match != null) {
                            byte[] bytes = readBoundedImageFile(match);
                            if (bytes != null) {
                                return new LocalAssetResult("Steam local librarycache", bytes, match.getFileName().toString());
                            }
                        }
                    }
                }
                // Flat legacy librarycache/<appId>_library_600x900.jpg
                for (String targetName : preferredNames) {
                    Path flat = libCache.resolve(appId + "_" + targetName);
                    if (Files.isRegularFile(flat)) {
                        byte[] bytes = readBoundedImageFile(flat);
                        if (bytes != null) {
                            return new LocalAssetResult("Steam local librarycache", bytes, flat.getFileName().toString());
                        }
                    }
                }
            }
        }

        // Xbox / Store local package assets (shallow depth <= 1 inside Assets / Images)
        if (g.id().startsWith("xbox:") && !g.folder().isBlank()) {
            Path folder = Artwork.safePath(g.folder());
            if (folder != null && Files.isDirectory(folder)) {
                Path best = null;
                long bestSize = 10_000L;
                for (String sub : List.of("Assets", "Images", "")) {
                    Path dir = sub.isEmpty() ? folder : folder.resolve(sub);
                    if (!Files.isDirectory(dir)) continue;
                    try (DirectoryStream<Path> files = Files.newDirectoryStream(dir)) {
                        for (Path f : files) {
                            if (!Files.isRegularFile(f)) continue;
                            String fn = f.getFileName().toString().toLowerCase(Locale.ROOT);
                            if (!(fn.endsWith(".png") || fn.endsWith(".jpg") || fn.endsWith(".jpeg"))) continue;
                            if (fn.contains("badge") || fn.contains("small") || fn.contains("tiny")) continue;
                            long size = Files.size(f);
                            if (size > bestSize && size <= MAX_IMAGE_BYTES) {
                                byte[] bytes = readBoundedImageFile(f);
                                if (bytes != null && hasMinimumDimensions(bytes, 150, 150)) {
                                    best = f;
                                    bestSize = size;
                                }
                            }
                        }
                    } catch (IOException ignored) {
                    }
                }
                if (best != null) {
                    byte[] bytes = readBoundedImageFile(best);
                    if (bytes != null) {
                        return new LocalAssetResult("Microsoft Store local assets", bytes, best.getFileName().toString());
                    }
                }
            }
        }
        return null;
    }

    static Path findFileShallow(Path dir, String exactFileName, int maxDepth) {
        Path direct = dir.resolve(exactFileName);
        if (Files.isRegularFile(direct)) return direct;
        try (Stream<Path> walk = Files.walk(dir, maxDepth)) {
            return walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().equalsIgnoreCase(exactFileName))
                    .findFirst()
                    .orElse(null);
        } catch (IOException e) {
            return null;
        }
    }

    static byte[] readBoundedImageFile(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            byte[] bytes = in.readNBytes(MAX_IMAGE_BYTES + 1);
            return bytes.length > MAX_IMAGE_BYTES ? null : bytes;
        } catch (IOException e) {
            return null;
        }
    }
}
