package br.com.gameorbit.appearance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.CRC32;

import static br.com.gameorbit.appearance.GifFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

/** An exported theme carries the picture only: no EXIF, XMP, IPTC, comments, thumbnails or appended data. */
final class ThemeImageMetadataTest {
    @TempDir Path dir;

    /** Appears in every metadata block of the fixtures; must never be in an exported image. */
    private static final String SECRET = "GPS-23.5505,-46.6333-SECRET";

    // ---- fixtures -----------------------------------------------------------------------------------------

    private static byte[] ascii(String s) { return s.getBytes(StandardCharsets.ISO_8859_1); }

    private static byte[] join(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.writeBytes(p);
        return out.toByteArray();
    }

    private static byte[] slice(byte[] b, int from, int to) { return java.util.Arrays.copyOfRange(b, from, to); }

    private static BufferedImage picture(int type) {
        BufferedImage img = new BufferedImage(64, 48, type);
        for (int y = 0; y < 48; y++) for (int x = 0; x < 64; x++) img.setRGB(x, y, 0xff000000 | (x * 4) << 16 | (y * 5) << 8 | (x ^ y) * 3);
        return img;
    }

    private static byte[] encoded(BufferedImage img, String format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(img, format, out), format);
        return out.toByteArray();
    }

    private static byte[] segment(int marker, byte[] data) {
        int n = data.length + 2;
        return join(new byte[] {(byte) 0xFF, (byte) marker, (byte) (n >> 8), (byte) n}, data);
    }

    private static byte[] chunk(String type, byte[] data) {
        byte[] body = join(ascii(type), data);
        CRC32 crc = new CRC32();
        crc.update(body);
        return ByteBuffer.allocate(body.length + 8).putInt(data.length).put(body).putInt((int) crc.getValue()).array();
    }

    private static byte[] extension(int label, byte[]... subBlocks) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x21);
        out.write(label);
        for (byte[] b : subBlocks) { out.write(b.length); out.writeBytes(b); }
        out.write(0);
        return out.toByteArray();
    }

    // ---- through the real export and import -----------------------------------------------------------------

    /** Imports the file as a wallpaper, exports a theme with it, reads the theme back and returns its image. */
    private ThemePackage.Preview exported(String name, byte[] image) throws Exception {
        assertTrue(contains(image, SECRET), "the fixture has metadata");
        var store = new WallpaperStore(Files.createDirectories(dir.resolve("data-" + name)));
        String managed = store.importFile(write(dir, name, image)).name();
        Path theme = dir.resolve(name + ThemePackage.EXTENSION);
        ThemePackage.export(AppearanceSettings.DEFAULT.withWallpaper(managed), "Theme", store.resolve(managed), theme, "x");
        assertArrayEquals(image, Files.readAllBytes(store.resolve(managed)), "the user's own copy is not changed");
        ThemePackage.Preview p = ThemePackage.read(theme);
        assertFalse(contains(p.wallpaper(), "SECRET"), "metadata in the exported image");
        // Another computer accepts it, and it can be shown.
        var other = new WallpaperStore(Files.createDirectories(dir.resolve("other-" + name)));
        var imported = other.importBytes(p.wallpaper());
        assertEquals(p.wallpaperType(), imported.probe().format().extension, "entry name and content agree");
        assertFalse(decode(other.resolve(imported.name())).frames().isEmpty());
        return p;
    }

    private static boolean contains(byte[] data, String text) { return new String(data, StandardCharsets.ISO_8859_1).contains(text); }

    private static WallpaperDecoder.Decoded decode(Path file) throws Exception {
        return WallpaperDecoder.decode(file, WallpaperStore.probe(file), new WallpaperDecoder.Target(320, 240),
                AppearanceSettings.Profile.QUALITY, 0, false, () -> false);
    }

    private static void assertSamePixels(byte[] expected, byte[] actual) throws IOException {
        BufferedImage a = ImageIO.read(new ByteArrayInputStream(expected)), b = ImageIO.read(new ByteArrayInputStream(actual));
        assertEquals(a.getWidth(), b.getWidth());
        assertEquals(a.getHeight(), b.getHeight());
        assertArrayEquals(a.getRGB(0, 0, a.getWidth(), a.getHeight(), null, 0, a.getWidth()),
                b.getRGB(0, 0, b.getWidth(), b.getHeight(), null, 0, b.getWidth()));
    }

    @Test void jpegLosesExifXmpIptcCommentsThumbnailAndAppendedData() throws Exception {
        byte[] plain = encoded(picture(BufferedImage.TYPE_INT_RGB), "jpg");
        assertEquals((byte) 0xE0, plain[3], "ImageIO writes a JFIF header first");
        int afterJfif = 4 + ((plain[4] & 0xFF) << 8 | plain[5] & 0xFF);
        byte[] thumbnail = join(ascii("JFXX\0"), new byte[] {0x13, 1, 1}, ascii(SECRET));
        byte[] dirty = join(slice(plain, 0, afterJfif),
                segment(0xE0, thumbnail),
                segment(0xE1, join(ascii("Exif\0\0MM\0*"), ascii(SECRET))),
                segment(0xE1, join(ascii("http://ns.adobe.com/xap/1.0/\0<x:xmpmeta>"), ascii(SECRET))),
                segment(0xE2, join(ascii("MPF\0"), ascii(SECRET))),
                segment(0xED, join(ascii("Photoshop 3.0\0008BIM"), ascii(SECRET))),
                segment(0xFE, ascii(SECRET)),
                slice(plain, afterJfif, plain.length),
                ascii("motion photo video " + SECRET));
        var p = exported("photo.jpg", dirty);
        assertEquals("jpg", p.wallpaperType());
        assertSamePixels(plain, p.wallpaper());
        for (String block : List.of("Exif", "xmpmeta", "8BIM", "JFXX", "MPF")) assertFalse(contains(p.wallpaper(), block), block);
    }

    @Test void cameraJpegWithExifAndNoJfifHeaderKeepsItsColors() throws Exception {
        byte[] plain = encoded(picture(BufferedImage.TYPE_INT_RGB), "jpg");
        int afterJfif = 4 + ((plain[4] & 0xFF) << 8 | plain[5] & 0xFF);
        byte[] camera = join(slice(plain, 0, 2), segment(0xE1, join(ascii("Exif\0\0MM\0*"), ascii(SECRET))), slice(plain, afterJfif, plain.length));
        assertSamePixels(camera, exported("camera.jpg", camera).wallpaper());
    }

    @Test void jpegKeepsItsColorProfileAndEveryScanOfAProgressiveFile() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        var writer = ImageIO.getImageWritersByFormatName("jpg").next();
        try (var out = ImageIO.createImageOutputStream(bytes)) {
            var param = writer.getDefaultWriteParam();
            param.setProgressiveMode(javax.imageio.ImageWriteParam.MODE_DEFAULT);
            writer.setOutput(out);
            writer.write(null, new javax.imageio.IIOImage(picture(BufferedImage.TYPE_INT_RGB), null, null), param);
        } finally {
            writer.dispose();
        }
        byte[] plain = bytes.toByteArray();
        int afterJfif = 4 + ((plain[4] & 0xFF) << 8 | plain[5] & 0xFF);
        byte[] icc = java.awt.color.ICC_Profile.getInstance(java.awt.color.ColorSpace.CS_sRGB).getData();
        byte[] dirty = join(slice(plain, 0, afterJfif), segment(0xE2, join(ascii("ICC_PROFILE\0"), new byte[] {1, 1}, icc)),
                segment(0xFE, ascii(SECRET)), slice(plain, afterJfif, plain.length));
        byte[] clean = exported("progressive.jpg", dirty).wallpaper();
        assertTrue(contains(clean, "ICC_PROFILE"));
        assertSamePixels(dirty, clean);
    }

    @Test void pngLosesTextXmpExifTimeAndAppendedData() throws Exception {
        byte[] plain = encoded(picture(BufferedImage.TYPE_INT_ARGB), "png");
        int afterHeader = 8 + 25;
        byte[] dirty = join(slice(plain, 0, afterHeader),
                chunk("tEXt", ascii("Author\0" + SECRET)),
                chunk("iTXt", ascii("XML:com.adobe.xmp\0\0\0\0\0" + SECRET)),
                chunk("eXIf", ascii("MM\0*" + SECRET)),
                chunk("tIME", new byte[] {7, (byte) 0xEA, 12, 23, 1, 2, 3}),
                chunk("prVt", ascii(SECRET)),
                slice(plain, afterHeader, plain.length),
                ascii(SECRET));
        var p = exported("drawing.png", dirty);
        assertArrayEquals(plain, p.wallpaper(), "only the added blocks are gone");
    }

    @Test void bmpIsWrittenAgainFromItsPixels() throws Exception {
        byte[] plain = encoded(picture(BufferedImage.TYPE_INT_RGB), "bmp");
        var p = exported("old.bmp", join(plain, ascii(SECRET)));
        assertEquals("png", p.wallpaperType());
        assertSamePixels(plain, p.wallpaper());
    }

    @Test void animatedGifLosesCommentsAndXmpButKeepsFramesTimingAndLoops() throws Exception {
        byte[] plain = gif(List.of(Frame.fill(0, 0, 40, 30, RED, 7, "doNotDispose"),
                Frame.fill(5, 5, 10, 10, BLUE, 12, "restoreToPrevious"),
                Frame.fill(20, 10, 10, 10, GREEN, 30, "restoreToBackgroundColor")), 3);
        int blocks = 13 + ((plain[10] & 0x80) == 0 ? 0 : 3 << ((plain[10] & 7) + 1));
        byte[] xmpTrailer = new byte[257];
        for (int i = 0; i < 256; i++) xmpTrailer[i] = (byte) (255 - i);
        // XMP is stored without real sub-blocks; its trailer makes any reader land on the terminator.
        byte[] xmp = join(new byte[] {0x21, (byte) 0xFF, 11}, ascii("XMP DataXMP"), ascii("<x:xmpmeta>" + SECRET), new byte[] {1}, xmpTrailer);
        byte[] dirty = join(slice(plain, 0, blocks),
                extension(0xFE, ascii(SECRET)),
                xmp,
                extension(0xFF, ascii("EDITOR  1.0"), ascii(SECRET)),
                slice(plain, blocks, plain.length - 1),
                extension(0xFE, ascii("end " + SECRET)),
                new byte[] {0x3B}, ascii(SECRET));
        byte[] clean = exported("animation.gif", dirty).wallpaper();

        var before = decode(write(dir, "before.gif", plain));
        var after = decode(write(dir, "after.gif", clean));
        assertEquals(3, after.frames().size());
        assertEquals(before.loops(), after.loops());
        assertEquals(3, after.loops());
        for (int i = 0; i < 3; i++) {
            assertEquals(before.frames().get(i).delayMs(), after.frames().get(i).delayMs(), "frame " + i);
            assertArrayEquals(before.frames().get(i).argb(), after.frames().get(i).argb(), "frame " + i);
        }
    }

    @Test void aGifThatPlaysOnceDoesNotStartLooping() throws Exception {
        byte[] plain = gif(List.of(Frame.fill(0, 0, 20, 20, RED, 10, "none"), Frame.fill(0, 0, 20, 20, BLUE, 10, "none")), null);
        int blocks = 13 + ((plain[10] & 0x80) == 0 ? 0 : 3 << ((plain[10] & 7) + 1));
        byte[] clean = exported("once.gif", join(slice(plain, 0, blocks), extension(0xFE, ascii(SECRET)), slice(plain, blocks, plain.length))).wallpaper();
        assertEquals(-1, decode(write(dir, "once-clean.gif", clean)).loops());
        assertArrayEquals(plain, clean);
    }

    @Test void aDamagedImageFailsTheExportAndLeavesNoFile() throws Exception {
        Path broken = write(dir, "broken.png", slice(encoded(picture(BufferedImage.TYPE_INT_RGB), "png"), 0, 60));
        Path theme = dir.resolve("broken.gotheme");
        assertThrows(IOException.class, () -> ThemePackage.export(AppearanceSettings.DEFAULT, "x", broken, theme, "x"));
        assertFalse(Files.exists(theme));
        assertFalse(Files.exists(dir.resolve("broken.gotheme.tmp")));
    }
}
