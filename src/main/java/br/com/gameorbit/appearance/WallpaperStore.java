package br.com.gameorbit.appearance;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Wallpapers chosen by the user are copied into {@code <data>\wallpapers} under a content-derived name, so a
 * wallpaper keeps working after the original is moved or deleted. The original file is only read. The image
 * format is checked from the file content (not the extension) and its size is validated before any decoding.
 */
public final class WallpaperStore {
    public static final long MAX_FILE_BYTES = 100L << 20;
    /** Still images: per side and total pixels (decoding is subsampled to the window size, see {@link WallpaperDecoder}). */
    public static final int MAX_STATIC_SIDE = 16_384;
    public static final long MAX_STATIC_PIXELS = 100_000_000L;
    /** Animated GIFs are composed at full size frame by frame: the logical screen is bounded more tightly. */
    public static final int MAX_GIF_SIDE = 4096;
    public static final long MAX_GIF_PIXELS = 3840L * 2160L;
    public static final int MAX_GIF_FRAMES = 2000;

    private static final Pattern NAME = Pattern.compile("wp-[0-9a-f]{16}\\.(png|jpg|bmp|gif)");
    private final Path dir;

    public enum Format { PNG("png"), JPEG("jpg"), BMP("bmp"), GIF("gif");
        public final String extension;
        Format(String ext) { extension = ext; }
    }

    /** What a file is, read from its header (no pixel decoding except counting GIF frames). */
    public record Probe(Format format, int width, int height, int frames) {
        public boolean animated() { return format == Format.GIF && frames > 1; }
    }

    /** A refused file; {@link #key} is the i18n key of the explanation shown to the user. */
    public static final class WallpaperException extends IOException {
        public final String key;
        public WallpaperException(String key, String message) { super(message); this.key = key; }
        public WallpaperException(String key, String message, Throwable cause) { super(message, cause); this.key = key; }
    }

    public WallpaperStore(Path dataDir) { this.dir = dataDir.resolve("wallpapers"); }

    public Path directory() { return dir; }

    public static boolean isManagedName(String name) { return name != null && NAME.matcher(name).matches(); }

    /** The managed file for a stored name, or null when the name is not one this store writes. */
    public Path resolve(String name) { return isManagedName(name) ? dir.resolve(name) : null; }

    public static Probe probe(Path file) throws WallpaperException {
        if (file == null || !Files.isRegularFile(file)) throw new WallpaperException("appearance.error.missing", "Wallpaper file not found");
        try {
            long size = Files.size(file);
            if (size == 0) throw new WallpaperException("appearance.error.corrupt", "Empty file");
            if (size > MAX_FILE_BYTES) throw new WallpaperException("appearance.error.tooLarge", "File larger than " + MAX_FILE_BYTES);
        } catch (WallpaperException e) {
            throw e;
        } catch (IOException e) {
            throw new WallpaperException("appearance.error.missing", "Unreadable file", e);
        }
        return probe(() -> ImageIO.createImageInputStream(file.toFile()));
    }

    /** The same checks for an image held in memory (a theme file), before anything decodes it. */
    public static Probe probe(byte[] data) throws WallpaperException {
        if (data.length == 0) throw new WallpaperException("appearance.error.corrupt", "Empty file");
        if (data.length > MAX_FILE_BYTES) throw new WallpaperException("appearance.error.tooLarge", "Larger than " + MAX_FILE_BYTES);
        return probe(() -> new MemoryCacheImageInputStream(new ByteArrayInputStream(data)));
    }

    private interface Source { ImageInputStream open() throws IOException; }

    private static Probe probe(Source source) throws WallpaperException {
        try (ImageInputStream in = source.open()) {
            if (in == null) throw new WallpaperException("appearance.error.unsupported", "No image stream");
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) throw new WallpaperException("appearance.error.unsupported", "Unknown image format");
            ImageReader reader = readers.next();
            try {
                Format format = switch (reader.getFormatName().toLowerCase(Locale.ROOT)) {
                    case "png" -> Format.PNG;
                    case "jpeg", "jpg" -> Format.JPEG;
                    case "bmp" -> Format.BMP;
                    case "gif" -> Format.GIF;
                    default -> throw new WallpaperException("appearance.error.unsupported", "Unsupported format " + reader.getFormatName());
                };
                reader.setInput(in, false, true);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                int frames = 1;
                if (format == Format.GIF) {
                    // Logical screen size, not the first frame's: frames are composed on it.
                    int[] screen = GifMetadata.screenSize(reader);
                    if (screen != null) { w = Math.max(w, screen[0]); h = Math.max(h, screen[1]); }
                    frames = countFrames(reader);
                    if (w > MAX_GIF_SIDE || h > MAX_GIF_SIDE || (long) w * h > MAX_GIF_PIXELS)
                        throw new WallpaperException("appearance.error.dimensions", "GIF too large: " + w + "x" + h);
                    if (frames > MAX_GIF_FRAMES) throw new WallpaperException("appearance.error.frames", "Too many frames: " + frames);
                } else if (w > MAX_STATIC_SIDE || h > MAX_STATIC_SIDE || (long) w * h > MAX_STATIC_PIXELS) {
                    throw new WallpaperException("appearance.error.dimensions", "Image too large: " + w + "x" + h);
                }
                if (w <= 0 || h <= 0) throw new WallpaperException("appearance.error.corrupt", "Invalid dimensions");
                return new Probe(format, w, h, frames);
            } finally {
                reader.dispose();
            }
        } catch (WallpaperException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new WallpaperException("appearance.error.corrupt", "Unreadable image", e);
        }
    }

    /** Counts frames, stopping one past the limit (never reads a huge file to the end only to refuse it). */
    private static int countFrames(ImageReader reader) throws IOException {
        int n = 0;
        try {
            while (n <= MAX_GIF_FRAMES) { reader.getWidth(n); n++; }
        } catch (IndexOutOfBoundsException end) {
            // past the last frame
        }
        return Math.max(1, n);
    }

    public record Imported(String name, Probe probe) {}

    /** Validates and copies a file into the managed folder. The same content imported twice is stored once. */
    public synchronized Imported importFile(Path source) throws WallpaperException {
        Probe probe = probe(source);
        try {
            Files.createDirectories(dir);
            Path temp = Files.createTempFile(dir, "import-", ".tmp");
            try {
                MessageDigest sha = MessageDigest.getInstance("SHA-256");
                try (InputStream in = Files.newInputStream(source, StandardOpenOption.READ);
                     OutputStream out = Files.newOutputStream(temp, StandardOpenOption.TRUNCATE_EXISTING)) {
                    byte[] buffer = new byte[64 * 1024];
                    long total = 0;
                    for (int n; (n = in.read(buffer)) > 0; ) {
                        total += n;
                        if (total > MAX_FILE_BYTES) throw new WallpaperException("appearance.error.tooLarge", "File grew while copying");
                        sha.update(buffer, 0, n);
                        out.write(buffer, 0, n);
                    }
                }
                String name = "wp-" + HexFormat.of().formatHex(sha.digest()).substring(0, 16) + "." + probe.format().extension;
                Path target = dir.resolve(name);
                if (Files.exists(target)) Files.deleteIfExists(temp);
                else Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
                return new Imported(name, probe);
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (WallpaperException e) {
            throw e;
        } catch (IOException | java.security.NoSuchAlgorithmException e) {
            throw new WallpaperException("appearance.error.copy", "Wallpaper could not be copied", e);
        }
    }

    /** Writes bytes (a theme package's asset) as a managed wallpaper after the same validation as a file. */
    public synchronized Imported importBytes(byte[] data) throws WallpaperException {
        try {
            Files.createDirectories(dir);
            Path temp = Files.createTempFile(dir, "asset-", ".tmp");
            try {
                Files.write(temp, data);
                return importFile(temp);
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (WallpaperException e) {
            throw e;
        } catch (IOException e) {
            throw new WallpaperException("appearance.error.copy", "Wallpaper could not be stored", e);
        }
    }

    /** Removes managed wallpapers that are not in {@code keep}; files this store did not write are never touched. */
    public synchronized int prune(Set<String> keep) {
        int removed = 0;
        if (!Files.isDirectory(dir)) return 0;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir)) {
            for (Path p : files) {
                String n = p.getFileName().toString();
                boolean stale = (isManagedName(n) && !keep.contains(n)) || ((n.startsWith("import-") || n.startsWith("asset-")) && n.endsWith(".tmp"));
                if (stale && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) {
                    try { Files.delete(p); removed++; } catch (IOException ignored) { /* in use: next start */ }
                }
            }
        } catch (IOException ignored) {
            // listing failed: nothing removed
        }
        return removed;
    }
}
