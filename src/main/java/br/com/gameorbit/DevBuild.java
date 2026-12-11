package br.com.gameorbit;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;

/**
 * Identifier of a development package (R1, R2, R3...), so two builds with the same version number can be told
 * apart on screen. It exists only when the package was built with {@code build-windows.ps1 -DevBuildId}:
 * {@code app\dev-build.properties} next to the program's JAR. Release builds never have it.
 */
final class DevBuild {
    static final String FILE = "dev-build.properties";

    private DevBuild() {}

    /** "R3 · 1a2b3c4 · 2026-12-10 20:15 UTC", or empty for a release or a run from the IDE. */
    static Optional<String> label() {
        String appPath = System.getProperty("jpackage.app-path");
        if (appPath == null || appPath.isBlank()) return Optional.empty();
        Path dir = Path.of(appPath).getParent();
        return dir == null ? Optional.empty() : label(dir.resolve("app").resolve(FILE));
    }

    static Optional<String> label(Path file) {
        if (!Files.isRegularFile(file)) return Optional.empty();
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
        } catch (IOException | IllegalArgumentException e) {
            return Optional.empty();
        }
        String id = p.getProperty("id", "").strip();
        if (id.isEmpty() || id.length() > 32) return Optional.empty();
        StringBuilder s = new StringBuilder(id);
        String commit = p.getProperty("commit", "").strip();
        String built = p.getProperty("built", "").strip();
        if (!commit.isEmpty()) s.append(" · ").append(commit.length() > 16 ? commit.substring(0, 16) : commit);
        if (!built.isEmpty()) s.append(" · ").append(built.length() > 24 ? built.substring(0, 24) : built);
        return Optional.of(s.toString());
    }
}
