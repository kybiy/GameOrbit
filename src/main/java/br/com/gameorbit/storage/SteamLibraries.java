package br.com.gameorbit.storage;

import br.com.gameorbit.Detector;
import br.com.gameorbit.ManifestParser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Steam library folders (every drive and custom location) from {@code libraryfolders.vdf}, the same
 * file the Steam detector reads. Only existing folders are returned; an unreadable file contributes
 * nothing. No folder is walked.
 */
public final class SteamLibraries {
    private SteamLibraries() {}

    /** @param steamRoots Steam installation folders (see {@code SteamDetector.steamRoots()}) */
    public static List<Path> find(List<Path> steamRoots) {
        Set<Path> libs = new LinkedHashSet<>();
        for (Path root : steamRoots) {
            if (root == null) continue;
            libs.add(root);
            for (Path vdf : List.of(root.resolve("steamapps").resolve("libraryfolders.vdf"),
                    root.resolve("config").resolve("libraryfolders.vdf"))) {
                if (!Files.isRegularFile(vdf)) continue;
                try {
                    Map<String, Object> data = ManifestParser.map(ManifestParser.vdf(Detector.readManifest(vdf)).get("libraryfolders"));
                    for (var e : data.entrySet()) {
                        if (!e.getKey().matches("\\d+")) continue;
                        Object v = e.getValue();
                        String raw = v instanceof String s ? s : ManifestParser.str(ManifestParser.map(v), "path");
                        if (raw == null || raw.isBlank()) continue;
                        try {
                            libs.add(Path.of(raw.strip()));
                        } catch (RuntimeException ignored) {
                            // not a valid path on this system
                        }
                    }
                } catch (IOException | RuntimeException ignored) {
                    // an unreadable vdf is skipped; the root itself is still a library
                }
            }
        }
        List<Path> out = new ArrayList<>();
        for (Path p : libs) {
            try {
                if (Files.isDirectory(p)) out.add(p);
            } catch (RuntimeException ignored) {
                // disconnected drive
            }
        }
        return List.copyOf(out);
    }
}
