package br.com.gameorbit.storage;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;

/**
 * Lists one directory for {@link DirectorySizer}. Never follows links: an entry that is a symbolic
 * link, junction or mount point is reported as {@code nameSurrogate}, and the sizer skips it.
 */
interface DirectoryLister {
    enum Listing { OK, ACCESS_DENIED, GONE, FAILED }

    interface Entries {
        /**
         * @param allocated bytes allocated on disk, or -1 when this lister cannot tell
         * @param fileId    file id for hard link detection, or 0 when unknown
         */
        void entry(String name, boolean directory, boolean nameSurrogate, long logical, long allocated, long fileId);

        /** An entry disappeared between listing and reading its attributes. */
        default void vanished() {}
    }

    Listing list(String directory, Entries out);

    /** Child path in the same string form the lister accepts. */
    default String child(String directory, String name) {
        return directory.endsWith("\\") || directory.endsWith("/") ? directory + name
                : directory + java.io.File.separator + name;
    }

    /** True when sizes include the real allocation (no estimate needed). */
    boolean reportsAllocation();

    /** True when {@code fileId} values are reported (hard links can be deduplicated). */
    boolean reportsFileIds();

    /**
     * Portable lister on {@link DirectoryStream}. On Windows the stream already carries the
     * attributes read by FindNextFile, so this costs one native listing per directory.
     *
     * <p>Windows reports a junction as a directory that is also "other" (a reparse point that is not a
     * symbolic link): such directories are never entered. Files that are "other" (for example files
     * compressed by Windows, which are reparse points too) are real files and keep their size.
     */
    final class Nio implements DirectoryLister {
        @Override public Listing list(String directory, Entries out) {
            Path dir = Path.of(directory);
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
                for (Path p : stream) {
                    BasicFileAttributes a;
                    try {
                        a = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    } catch (NoSuchFileException e) {
                        out.vanished();
                        continue;
                    } catch (IOException | SecurityException e) {
                        out.vanished();
                        continue;
                    }
                    String name = p.getFileName().toString();
                    if (a.isSymbolicLink()) {
                        out.entry(name, false, true, 0, -1, 0);
                    } else if (a.isDirectory()) {
                        out.entry(name, true, a.isOther(), 0, -1, 0);
                    } else {
                        out.entry(name, false, false, a.size(), -1, 0);
                    }
                }
                return Listing.OK;
            } catch (NoSuchFileException | NotDirectoryException e) {
                return Listing.GONE;
            } catch (AccessDeniedException | SecurityException e) {
                return Listing.ACCESS_DENIED;
            } catch (DirectoryIteratorException e) {
                return e.getCause() instanceof AccessDeniedException ? Listing.ACCESS_DENIED : Listing.FAILED;
            } catch (IOException e) {
                return Listing.FAILED;
            }
        }

        @Override public boolean reportsAllocation() { return false; }

        @Override public boolean reportsFileIds() { return false; }
    }
}
