package br.com.gameorbit.localgames;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;

/**
 * Game engines recognised from their directory layout next to an executable. Only structures that are
 * specific to the engine count; a few file-system checks, no recursion beyond two levels.
 */
public enum GameEngine {
    UNITY, UNREAL, GODOT, GAMEMAKER;

    /** The engine whose layout surrounds this executable, if one is reliably identified. */
    public static Optional<GameEngine> detect(Path exe) {
        Path dir = exe.getParent();
        if (dir == null) return Optional.empty();
        String file = exe.getFileName().toString();
        String base = file.toLowerCase(Locale.ROOT).endsWith(".exe") ? file.substring(0, file.length() - 4) : file;
        // Unity: "<exe>_Data" next to the executable, with the player or its managed assemblies.
        Path data = dir.resolve(base + "_Data");
        if (Files.isDirectory(data) && (Files.isRegularFile(dir.resolve("UnityPlayer.dll")) || Files.isDirectory(data.resolve("Managed"))
                || Files.isRegularFile(data.resolve("globalgamemanagers")) || Files.isRegularFile(data.resolve("data.unity3d")))) {
            return Optional.of(UNITY);
        }
        // Godot: "<exe>.pck" next to the executable.
        if (Files.isRegularFile(dir.resolve(base + ".pck"))) return Optional.of(GODOT);
        // GameMaker: data.win next to the executable.
        if (Files.isRegularFile(dir.resolve("data.win"))) return Optional.of(GAMEMAKER);
        // Unreal: <Project>\Binaries\Win64\<exe> with a Content folder, or the root stub with Engine\ and <Project>\Binaries\Win64.
        Path parent = dir.getParent();
        if (dir.getFileName() != null && parent != null && parent.getFileName() != null
                && parent.getFileName().toString().equalsIgnoreCase("Binaries")
                && (dir.getFileName().toString().equalsIgnoreCase("Win64") || dir.getFileName().toString().equalsIgnoreCase("Win32"))) {
            Path project = parent.getParent();
            if (project != null && Files.isDirectory(project.resolve("Content"))) return Optional.of(UNREAL);
        }
        if (Files.isDirectory(dir.resolve("Engine"))) {
            try (DirectoryStream<Path> kids = Files.newDirectoryStream(dir)) {
                for (Path k : kids) {
                    if (Files.isDirectory(k) && Files.isDirectory(k.resolve("Binaries").resolve("Win64")) && Files.isDirectory(k.resolve("Content"))) {
                        return Optional.of(UNREAL);
                    }
                }
            } catch (IOException | RuntimeException ignored) {
                // unreadable folder: no engine claimed
            }
        }
        return Optional.empty();
    }
}
