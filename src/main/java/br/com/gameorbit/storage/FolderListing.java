package br.com.gameorbit.storage;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;

/**
 * Immediate subfolders of a folder for the "largest folders" view. One directory listing, no recursion;
 * symbolic links, junctions and mount points are never listed (their target would be counted twice or on
 * another drive). A folder Windows will not list is reported as {@code denied}, not as empty.
 */
public final class FolderListing {
    public static final int MAX = 2000;

    public record Result(List<Path> folders, boolean truncated, boolean denied) {}

    private FolderListing() {}

    public static Result subfolders(Path dir) {
        List<Path> out = new ArrayList<>();
        boolean truncated = false;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            for (Path p : stream) {
                BasicFileAttributes a;
                try {
                    a = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                } catch (IOException | RuntimeException e) {
                    continue; // vanished or unreadable entry
                }
                if (!a.isDirectory() || a.isSymbolicLink() || a.isOther()) continue;
                if (out.size() >= MAX) {
                    truncated = true;
                    break;
                }
                out.add(p);
            }
        } catch (IOException | RuntimeException e) {
            return new Result(List.of(), false, true);
        }
        out.sort((x, y) -> x.getFileName().toString().compareToIgnoreCase(y.getFileName().toString()));
        return new Result(List.copyOf(out), truncated, false);
    }
}
