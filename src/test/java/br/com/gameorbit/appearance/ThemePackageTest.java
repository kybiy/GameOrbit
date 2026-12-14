package br.com.gameorbit.appearance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

import static org.junit.jupiter.api.Assertions.*;

/** Theme files: round trip, what is never exported, and every kind of hostile archive is refused. */
final class ThemePackageTest {
    @TempDir Path dir;

    private static final AppearanceSettings LOOK = AppearanceSettings.DEFAULT.withLight(true).withAccent("#ff9e64")
            .withPosition(AppearanceSettings.Position.FIT, 20, 80).withBrightness(-30).withBlur(6).withSidebar(60, true)
            .withCardOpacity(75).withAnimation(AppearanceSettings.Profile.ECONOMY, false, true);

    private Path zip(String name, Map<String, byte[]> entries) throws IOException {
        Path f = dir.resolve(name);
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(f))) {
            for (var e : entries.entrySet()) {
                z.putNextEntry(new ZipEntry(e.getKey()));
                z.write(e.getValue());
                z.closeEntry();
            }
        }
        return f;
    }

    private static byte[] manifest(String extra) {
        return ("format=gameorbit-theme\nversion=1\nname=Test\naccent=#63b7aa\n" + extra).getBytes(StandardCharsets.UTF_8);
    }

    private static String refused(Path f) {
        return assertThrows(ThemePackage.ThemeException.class, () -> ThemePackage.read(f)).key;
    }

    @Test void exportAndImportRoundTripWithoutAnythingPersonal() throws Exception {
        Path data = Files.createDirectories(dir.resolve("data"));
        var store = new WallpaperStore(data);
        Path png = GifFixtures.png(dir, "my-picture.png", 64, 32, 0xff123456);
        String managed = store.importFile(png).name();
        AppearanceSettings mine = LOOK.withWallpaper(managed).withPauses(false, true, false, true);
        Path theme = dir.resolve("Sunset" + ThemePackage.EXTENSION);
        ThemePackage.export(mine, "Sunset", store.resolve(managed), theme, "0.1.0-beta.6");

        List<String> names = new ArrayList<>();
        String manifestText;
        try (ZipFile z = new ZipFile(theme.toFile())) {
            z.stream().forEach(e -> names.add(e.getName()));
            manifestText = new String(z.getInputStream(z.getEntry("theme.properties")).readAllBytes(), StandardCharsets.UTF_8);
        }
        assertEquals(List.of("theme.properties", "wallpaper.png"), names);
        for (String forbidden : List.of(data.toString(), dir.toString(), managed, "gridDbKey", "library", "seconds", "session", "Users", ":\\\\", "pause"))
            assertFalse(manifestText.contains(forbidden), "theme must not contain " + forbidden + ":\n" + manifestText);

        var preview = ThemePackage.read(theme);
        assertEquals("Sunset", preview.name());
        assertEquals(1, preview.version());
        assertArrayEquals(Files.readAllBytes(png), preview.wallpaper());
        assertEquals("", preview.settings().wallpaper(), "the managed file name is never taken from the theme");

        // Importing on another computer: the look comes from the theme, the pause options stay that user's own.
        AppearanceSettings other = AppearanceSettings.DEFAULT.withPauses(true, false, true, false);
        String copied = new WallpaperStore(Files.createDirectories(dir.resolve("other"))).importBytes(preview.wallpaper()).name();
        AppearanceSettings merged = ThemePackage.merge(other, preview, copied);
        assertEquals(LOOK.withWallpaper(copied).withPauses(true, false, true, false), merged);
    }

    @Test void themeWithoutWallpaper() throws Exception {
        Path theme = dir.resolve("plain.gotheme");
        ThemePackage.export(AppearanceSettings.DEFAULT.withAccent("#63b7aa"), "Plain", null, theme, "x");
        var p = ThemePackage.read(theme);
        assertFalse(p.hasWallpaper());
        assertEquals("#63b7aa", p.settings().accent());
    }

    @Test void unknownAndPersonalKeysInAManifestAreIgnored() throws Exception {
        Path f = zip("keys.gotheme", Map.of("theme.properties", manifest(
                "gridDbKey=secret\nappearance.wallpaper=C:\\\\Users\\\\someone\\\\x.png\nwallpaperPath=../../x\nsidebarOpacity=5\nfuture.option=1\n")));
        var p = ThemePackage.read(f);
        assertEquals("", p.settings().wallpaper());
        assertEquals(AppearanceSettings.MIN_SIDEBAR_OPACITY, p.settings().sidebarOpacity(), "values are clamped");
        assertEquals("#63b7aa", p.settings().accent());
    }

    @Test void hostileArchivesAreRefusedWithoutWritingAnything() throws Exception {
        byte[] png = Files.readAllBytes(GifFixtures.png(dir, "p.png", 8, 8, 0xff00ff00));
        Map<String, byte[]> base = new LinkedHashMap<>();
        base.put("theme.properties", manifest("wallpaper=wallpaper.png\n"));
        assertEquals("theme.error.unexpected", refused(zip("traversal.gotheme", Map.of("theme.properties", manifest(""), "../wallpaper.png", png))));
        assertEquals("theme.error.unexpected", refused(zip("folder.gotheme", Map.of("theme.properties", manifest(""), "images/wallpaper.png", png))));
        assertEquals("theme.error.unexpected", refused(zip("absolute.gotheme", Map.of("theme.properties", manifest(""), "C:/wallpaper.png", png))));
        assertEquals("theme.error.unexpected", refused(zip("backslash.gotheme", Map.of("theme.properties", manifest(""), "..\\wallpaper.png", png))));
        assertEquals("theme.error.executable", refused(zip("exe.gotheme", Map.of("theme.properties", manifest(""), "setup.exe", new byte[] {'M', 'Z'}))));
        assertEquals("theme.error.executable", refused(zip("script.gotheme", Map.of("theme.properties", manifest(""), "run.ps1", "x".getBytes()))));
        assertEquals("theme.error.unexpected", refused(zip("extra.gotheme", Map.of("theme.properties", manifest(""), "readme.txt", "hi".getBytes()))));
        Map<String, byte[]> two = new LinkedHashMap<>(base);
        two.put("wallpaper.png", png);
        two.put("wallpaper.gif", png);
        assertEquals("theme.error.unexpected", refused(zip("two.gotheme", two)));
        assertEquals("theme.error.unexpected", refused(zip("undeclared.gotheme", Map.of("theme.properties", manifest(""), "wallpaper.png", png))));
        assertEquals("theme.error.corrupt", refused(zip("nomanifest.gotheme", Map.of("wallpaper.png", png))));
        assertEquals("theme.error.corrupt", refused(zip("format.gotheme", Map.of("theme.properties", "format=other\nversion=1\n".getBytes()))));
        assertEquals("theme.error.newer", refused(zip("newer.gotheme", Map.of("theme.properties", "format=gameorbit-theme\nversion=7\n".getBytes()))));
        assertEquals("theme.error.corrupt", refused(Files.write(dir.resolve("garbage.gotheme"), new byte[] {1, 2, 3, 4, 5, 6, 7})));
        assertEquals("theme.error.missing", refused(dir.resolve("nothing.gotheme")));
        // Zip bomb: 200 MB of zeros compress to a few hundred KB; refused while inflating, before it is all read.
        Path bomb = dir.resolve("bomb.gotheme");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(bomb))) {
            z.putNextEntry(new ZipEntry("theme.properties"));
            z.write(manifest("wallpaper=wallpaper.png\n"));
            z.closeEntry();
            z.putNextEntry(new ZipEntry("wallpaper.png"));
            byte[] zeros = new byte[1 << 20];
            for (int i = 0; i < 200; i++) z.write(zeros);
            z.closeEntry();
        }
        assertTrue(Files.size(bomb) < 2L << 20, "the archive itself is small");
        assertEquals("theme.error.tooLarge", refused(bomb));
        // An image that is not an image is refused by the store's content check when applied.
        var fake = ThemePackage.read(zip("fake.gotheme", Map.of("theme.properties", manifest("wallpaper=wallpaper.png\n"), "wallpaper.png", "MZ not a picture".getBytes())));
        Path data = Files.createDirectories(dir.resolve("data2"));
        assertThrows(WallpaperStore.WallpaperException.class, () -> new WallpaperStore(data).importBytes(fake.wallpaper()));
        try (var files = Files.list(data)) {
            assertTrue(files.allMatch(p -> !Files.isDirectory(p) || isEmpty(p)), "nothing left behind");
        }
    }

    private static boolean isEmpty(Path p) {
        try (var s = Files.list(p)) { return s.findAny().isEmpty(); } catch (IOException e) { return false; }
    }
}
