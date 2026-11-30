package br.com.gameorbit;

import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.io.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static br.com.gameorbit.Detector.*;
import static br.com.gameorbit.WindowsRegistry.*;

/** Roblox: newest RobloxPlayerBeta.exe under %LOCALAPPDATA%\Roblox\Versions (shown under Local games). */
public final class RobloxDetector implements PlatformDetector {
    static List<Game> roblox(Path versions) throws IOException {
        if (!Files.isDirectory(versions)) return List.of();
        try (Stream<Path> paths = Files.list(versions)) {
            Optional<Path> latest = paths.map(p -> p.resolve("RobloxPlayerBeta.exe")).filter(Files::isRegularFile).max(Comparator.comparingLong(RobloxDetector::modified));
            return latest.map(p -> List.of(new Game("roblox:player", "Roblox", "Local", versions.toAbsolutePath().normalize().toString(), p.toAbsolutePath().normalize().toString(), "https://www.roblox.com/games", true, "", 0, false))).orElse(List.of());
        }
    }

    private static long modified(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (IOException e) {
            return 0;
        }
    }

    @Override public String platform() { return "Roblox"; }

    @Override public PlatformScan scan(Context context) throws IOException {
        PlatformScan.Collector c = new PlatformScan.Collector();
        c.games.addAll(roblox(Path.of(env("LOCALAPPDATA", "Roblox/Versions"))));
        return c.build(platform());
    }
}
