package br.com.gameorbit.appearance;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.*;

/**
 * GameOrbit theme files (Beta 6): a ZIP with {@code theme.properties} and, optionally, one wallpaper image.
 *
 * <p>What a theme contains is fixed: appearance values only (theme, accent, wallpaper position and effects,
 * translucency, animation profile). It never contains credentials, the game library, playtime, folder paths,
 * databases or logs — export writes only those keys, and import reads only those keys. The image is exported without
 * its metadata ({@link ImageSanitizer}): a photo can record where and when it was taken.
 *
 * <p>Import is defensive: the archive is read in memory with size limits (no extraction to disk), only the two
 * known entry names are accepted, anything else (folders, "..", absolute names, executables, a second image)
 * refuses the whole file, and the image is validated by its content before it is copied to the data folder.
 */
public final class ThemePackage {
    public static final String EXTENSION = ".gotheme";
    public static final String FORMAT = "gameorbit-theme";
    /** Format version written; files with a newer major version are refused with a clear message. */
    public static final int VERSION = 1;
    static final String MANIFEST = "theme.properties";
    static final long MAX_FILE = 110L << 20, MAX_MANIFEST = 64 << 10, MAX_ENTRIES = 4;
    private static final Pattern IMAGE = Pattern.compile("wallpaper\\.(png|jpg|jpeg|bmp|gif)");
    private static final Pattern EXECUTABLE = Pattern.compile("(?i).*\\.(exe|dll|bat|cmd|com|ps1|psm1|vbs|vbe|js|jse|wsf|wsh|msi|msp|scr|lnk|jar|hta|cpl|reg|sh|py)$");
    /** The keys a theme may carry (appearance only). */
    static final Set<String> KEYS = Set.of("light", "accent", "position", "focusX", "focusY", "brightness", "blur",
            "sidebarOpacity", "sidebarBlur", "cardOpacity", "profile", "loop", "playing");

    private ThemePackage() {}

    public static final class ThemeException extends Exception {
        public final String key;
        public ThemeException(String key, String message) { super(message); this.key = key; }
    }

    /** What an import would apply, shown before anything changes. The wallpaper is not stored yet. */
    public record Preview(String name, int version, AppearanceSettings settings, byte[] wallpaper, String wallpaperType) {
        public boolean hasWallpaper() { return wallpaper != null; }
    }

    // ---- export -------------------------------------------------------------------------------------------

    /** Writes the settings (and the wallpaper file, when there is one) to {@code target}, atomically. */
    public static void export(AppearanceSettings s, String name, Path wallpaperFile, Path target, String appVersion) throws IOException {
        Properties p = new Properties();
        p.setProperty("format", FORMAT);
        p.setProperty("version", Integer.toString(VERSION));
        p.setProperty("name", clean(name));
        p.setProperty("app", appVersion == null ? "" : appVersion);
        Map<String, String> all = s.toSettings();
        for (String k : KEYS) {
            String full = k.equals("light") || k.equals("accent") ? k : AppearanceSettings.P + k;
            p.setProperty(k, all.get(full));
        }
        String imageEntry = null;
        ImageSanitizer.Clean image = null;
        if (wallpaperFile != null && Files.isRegularFile(wallpaperFile)) {
            image = ImageSanitizer.clean(Files.readAllBytes(wallpaperFile));
            imageEntry = "wallpaper." + image.format().extension;
            p.setProperty("wallpaper", imageEntry);
        }
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(tmp))) {
            zip.putNextEntry(new ZipEntry(MANIFEST));
            StringWriter w = new StringWriter();
            p.store(w, "GameOrbit theme");
            zip.write(w.toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            if (imageEntry != null) {
                zip.putNextEntry(new ZipEntry(imageEntry));
                zip.write(image.data());
                zip.closeEntry();
            }
        } catch (IOException e) {
            Files.deleteIfExists(tmp);
            throw e;
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    // ---- import -------------------------------------------------------------------------------------------

    public static Preview read(Path file) throws ThemeException {
        long size;
        try {
            if (!Files.isRegularFile(file)) throw new ThemeException("theme.error.missing", "not a file");
            size = Files.size(file);
        } catch (IOException e) {
            throw new ThemeException("theme.error.missing", e.getMessage());
        }
        if (size > MAX_FILE) throw new ThemeException("theme.error.tooLarge", size + " bytes");
        byte[] manifest = null, image = null;
        String imageName = null;
        Set<String> seen = new HashSet<>();
        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(Files.newInputStream(file)), StandardCharsets.UTF_8)) {
            ZipEntry e;
            int entries = 0;
            while ((e = zip.getNextEntry()) != null) {
                if (++entries > MAX_ENTRIES) throw new ThemeException("theme.error.unexpected", "too many entries");
                String n = e.getName();
                if (!seen.add(n.toLowerCase(Locale.ROOT))) throw new ThemeException("theme.error.unexpected", "duplicate entry");
                if (EXECUTABLE.matcher(n).matches()) throw new ThemeException("theme.error.executable", "executable entry");
                if (e.isDirectory() || n.contains("/") || n.contains("\\") || n.contains("..") || n.contains(":"))
                    throw new ThemeException("theme.error.unexpected", "path in entry name");
                if (n.equals(MANIFEST)) {
                    manifest = readLimited(zip, MAX_MANIFEST);
                } else if (IMAGE.matcher(n).matches() && image == null) {
                    image = readLimited(zip, WallpaperStore.MAX_FILE_BYTES);
                    imageName = n;
                } else {
                    throw new ThemeException("theme.error.unexpected", "unknown entry");
                }
            }
        } catch (ThemeException e) {
            throw e;
        } catch (ZipException e) {
            throw new ThemeException("theme.error.corrupt", e.getMessage());
        } catch (IOException e) {
            throw new ThemeException("theme.error.corrupt", e.getClass().getSimpleName());
        }
        if (manifest == null) throw new ThemeException("theme.error.corrupt", "no manifest");
        Properties p = new Properties();
        try {
            p.load(new StringReader(new String(manifest, StandardCharsets.UTF_8)));
        } catch (IOException | IllegalArgumentException e) {
            throw new ThemeException("theme.error.corrupt", "manifest");
        }
        if (!FORMAT.equals(p.getProperty("format"))) throw new ThemeException("theme.error.corrupt", "format");
        int version;
        try {
            version = Integer.parseInt(p.getProperty("version", "").strip());
        } catch (NumberFormatException e) {
            throw new ThemeException("theme.error.corrupt", "version");
        }
        if (version < 1) throw new ThemeException("theme.error.corrupt", "version");
        if (version > VERSION) throw new ThemeException("theme.error.newer", "version " + version);
        String declared = p.getProperty("wallpaper", "");
        if (!declared.isEmpty() && !declared.equals(imageName)) throw new ThemeException("theme.error.corrupt", "wallpaper entry");
        if (declared.isEmpty() && image != null) throw new ThemeException("theme.error.unexpected", "undeclared image");
        // Only appearance keys are read; anything else in the manifest is ignored.
        AppearanceSettings s = AppearanceSettings.load((k, fallback) -> {
            String shortKey = k.startsWith(AppearanceSettings.P) ? k.substring(AppearanceSettings.P.length()) : k;
            if (!KEYS.contains(shortKey)) return k.equals(AppearanceSettings.P + "wallpaper") ? "" : fallback;
            String v = p.getProperty(shortKey);
            return v == null ? fallback : v.strip();
        });
        // Pause options stay the user's own (they are about this computer, not the look).
        return new Preview(clean(p.getProperty("name", "")), version, s, image, imageName == null ? "" : imageName.substring(imageName.indexOf('.') + 1));
    }

    /** Applies a previewed theme onto the user's settings; the wallpaper must already be in the store. */
    public static AppearanceSettings merge(AppearanceSettings mine, Preview theme, String wallpaperName) {
        AppearanceSettings t = theme.settings();
        return new AppearanceSettings(t.light(), t.accent(), wallpaperName == null ? "" : wallpaperName, t.position(), t.focusX(), t.focusY(),
                t.brightness(), t.blur(), t.sidebarOpacity(), t.sidebarBlur(), t.cardOpacity(), t.profile(), t.loop(), t.playing(),
                mine.pauseMinimized(), mine.pauseTray(), mine.pauseGame(), mine.pauseLocked());
    }

    private static byte[] readLimited(InputStream in, long max) throws IOException, ThemeException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[64 * 1024];
        long total = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            total += n;
            // Counted while inflating: a small archive that expands enormously is refused early.
            if (total > max) throw new ThemeException("theme.error.tooLarge", "entry over limit");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    static String clean(String name) {
        String v = name == null ? "" : name.replaceAll("[\\p{Cntrl}]+", " ").strip();
        return v.length() > 60 ? v.substring(0, 60).strip() : v;
    }
}
