package br.com.gameorbit.appearance;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;

/**
 * Removes everything that is not the picture from an image that leaves the computer inside a theme: EXIF (camera,
 * date, GPS position), XMP, IPTC, comments, text, embedded thumbnails, application data and any bytes after the end
 * of the image.
 *
 * <p>JPEG, PNG and GIF are rebuilt from the parts needed to show them (an allow list, so an unknown block is
 * dropped). The compressed pixels are copied as they are: no quality is lost and an animation keeps its frames,
 * timing and loop count. BMP, whose headers can also embed other files, is decoded and written again as PNG (also
 * lossless). Color information (ICC profile, gamma) is kept, because without it the colors would change.
 */
final class ImageSanitizer {
    private ImageSanitizer() {}

    /** A clean image and the format it is in (BMP becomes PNG). */
    record Clean(byte[] data, WallpaperStore.Format format) {}

    static Clean clean(byte[] image) throws IOException {
        WallpaperStore.Probe before = WallpaperStore.probe(image);
        Clean clean;
        try {
            clean = switch (before.format()) {
                case JPEG -> new Clean(jpeg(image), WallpaperStore.Format.JPEG);
                case PNG -> new Clean(png(image), WallpaperStore.Format.PNG);
                case GIF -> new Clean(gif(image), WallpaperStore.Format.GIF);
                case BMP -> new Clean(png(pixelsAsPng(image)), WallpaperStore.Format.PNG);
            };
        } catch (IndexOutOfBoundsException e) {
            throw new EOFException("Truncated image");
        }
        // The importing side runs the same checks: never write a theme it would refuse.
        WallpaperStore.Probe after = WallpaperStore.probe(clean.data());
        if (after.width() != before.width() || after.height() != before.height() || after.frames() != before.frames())
            throw new IOException("Image changed while removing metadata");
        return clean;
    }

    // ---- PNG ----------------------------------------------------------------------------------------------

    /** Pixels, palette, transparency and color. Left out: text (tEXt, zTXt, iTXt with XMP), eXIf, tIME, private chunks... */
    private static final Set<String> PNG_KEEP = Set.of("IHDR", "PLTE", "IDAT", "IEND", "tRNS", "gAMA", "cHRM", "sRGB", "iCCP",
            "cICP", "sBIT", "bKGD", "pHYs");

    private static byte[] png(byte[] in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(in.length);
        out.write(in, 0, 8);
        int p = 8;
        while (true) {
            long length = ((long) u16(in, p) << 16) | u16(in, p + 2);
            if (length > in.length - p - 12L) throw new EOFException("Truncated PNG");
            String type = new String(in, p + 4, 4, StandardCharsets.ISO_8859_1);
            int size = (int) length + 12;
            if (PNG_KEEP.contains(type)) out.write(in, p, size);
            p += size;
            if (type.equals("IEND")) return out.toByteArray();
        }
    }

    private static byte[] pixelsAsPng(byte[] image) throws IOException {
        BufferedImage pixels = ImageIO.read(new ByteArrayInputStream(image));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (pixels == null || !ImageIO.write(pixels, "png", out)) throw new IOException("Image could not be rewritten");
        return out.toByteArray();
    }

    // ---- JPEG ---------------------------------------------------------------------------------------------

    private static final byte[] JFIF = {(byte) 0xFF, (byte) 0xE0, 0, 16, 'J', 'F', 'I', 'F', 0, 1, 1, 0, 0, 1, 0, 1, 0, 0};

    private static byte[] jpeg(byte[] in) throws IOException {
        // A JPEG with EXIF but no JFIF header is read as YCbCr because of the EXIF block: a plain JFIF header says the same.
        boolean jfif = false, adobe = false, exif = false, scan = false;
        ByteArrayOutputStream out = new ByteArrayOutputStream(in.length);
        int p = 2;
        while (p < in.length) {
            if (in[p] != (byte) 0xFF) { p++; continue; }              // bytes between segments: skipped, as decoders do
            while (p < in.length && in[p] == (byte) 0xFF) p++;        // fill bytes
            if (p >= in.length) break;
            int marker = in[p++] & 0xFF;
            if (marker == 0xD9) break;                                // end of image: whatever follows is dropped
            if (marker == 0 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD8)) continue;
            int length = u16(in, p);
            if (length < 2) throw new IOException("Invalid JPEG segment");
            int end = p + length;
            if (end > in.length) throw new EOFException("Truncated JPEG");
            if (marker == 0xE0) {
                if (startsWith(in, p + 2, "JFIF\0") && length >= 16) {
                    byte[] header = JFIF.clone();
                    System.arraycopy(in, p + 7, header, 9, 7);        // version and density; the thumbnail is left out
                    out.write(header);
                    jfif = true;
                }
            } else if (marker == 0xE1) {
                exif |= startsWith(in, p + 2, "Exif\0");
            } else if (marker == 0xE2 && startsWith(in, p + 2, "ICC_PROFILE\0")) {
                segment(out, marker, in, p, length);
            } else if (marker == 0xEE && startsWith(in, p + 2, "Adobe") && length >= 14) {
                out.write(new byte[] {(byte) 0xFF, (byte) marker, 0, 14});
                out.write(in, p + 2, 12);                             // color transform; anything longer is left out
                adobe = true;
            } else if ((marker >= 0xC0 && marker <= 0xCF) || (marker >= 0xDA && marker <= 0xDF)) {
                segment(out, marker, in, p, length);
                if (marker == 0xDA) {
                    scan = true;
                    int from = end;
                    // Compressed data runs to the next real marker (FF 00 is data, FF D0-D7 restart markers).
                    while (end < in.length && !(in[end] == (byte) 0xFF && end + 1 < in.length && in[end + 1] != 0
                            && !((in[end + 1] & 0xF8) == 0xD0))) end++;
                    out.write(in, from, end - from);
                }
            }
            // Everything else is metadata: APPn, COM and reserved segments.
            p = end;
        }
        if (!scan) throw new IOException("JPEG without image data");
        ByteArrayOutputStream result = new ByteArrayOutputStream(out.size() + 32);
        result.write(new byte[] {(byte) 0xFF, (byte) 0xD8});
        if (exif && !jfif && !adobe) result.write(JFIF);
        out.writeTo(result);
        result.write(new byte[] {(byte) 0xFF, (byte) 0xD9});
        return result.toByteArray();
    }

    private static void segment(ByteArrayOutputStream out, int marker, byte[] in, int p, int length) {
        out.write(0xFF);
        out.write(marker);
        out.write(in, p, length);
    }

    // ---- GIF ----------------------------------------------------------------------------------------------

    private static byte[] gif(byte[] in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(in.length);
        int p = 13 + colorTable(in[10]);
        out.write(in, 0, p);
        while (p < in.length) {
            int block = in[p] & 0xFF;
            if (block == 0x2C) {
                int data = p + 10 + colorTable(in[p + 9]) + 1;        // descriptor, local colors, LZW code size
                int end = subBlocksEnd(in, data);
                if (end < 0) {                                        // cut in the middle of a frame: kept as it was
                    out.write(in, p, in.length - p);
                    return out.toByteArray();
                }
                out.write(in, p, end - p);
                p = end;
            } else if (block == 0x21) {
                int end = subBlocksEnd(in, p + 2);
                if (end < 0) break;
                int label = in[p + 1] & 0xFF;
                if (label == 0xF9) out.write(in, p, end - p);         // delay, disposal, transparency
                else if (label == 0xFF) loop(in, p, end, out);
                // Comments, plain text and other application data (XMP, ICC, editors) are left out.
                p = end;
            } else {
                break;                                                // trailer: whatever follows is dropped
            }
        }
        out.write(0x3B);
        return out.toByteArray();
    }

    /** Of the application blocks only the loop count (NETSCAPE2.0, ANIMEXTS1.0) is written, and nothing else in it. */
    private static void loop(byte[] in, int p, int end, ByteArrayOutputStream out) {
        if (in[p + 2] != 11 || !(startsWith(in, p + 3, "NETSCAPE") || startsWith(in, p + 3, "ANIMEXTS"))) return;
        for (int b = p + 14; b < end && in[b] != 0; b += (in[b] & 0xFF) + 1) {
            if (in[b] == 3 && in[b + 1] == 1) {
                out.write(in, p, 3);
                out.write(startsWith(in, p + 3, "NETSCAPE") ? "NETSCAPE2.0".getBytes(StandardCharsets.US_ASCII)
                        : "ANIMEXTS1.0".getBytes(StandardCharsets.US_ASCII), 0, 11);
                out.write(in, b, 4);
                out.write(0);
                return;
            }
        }
    }

    private static int colorTable(byte flags) { return (flags & 0x80) == 0 ? 0 : 3 << ((flags & 7) + 1); }

    /** Position after the sub-blocks starting at {@code p}, or -1 when the file ends first. */
    private static int subBlocksEnd(byte[] in, int p) {
        while (p < in.length) {
            int n = in[p] & 0xFF;
            p += n + 1;
            if (n == 0) return p;
        }
        return -1;
    }

    private static int u16(byte[] b, int p) { return ((b[p] & 0xFF) << 8) | (b[p + 1] & 0xFF); }

    private static boolean startsWith(byte[] in, int p, String text) {
        byte[] t = text.getBytes(StandardCharsets.ISO_8859_1);
        return p + t.length <= in.length && Arrays.equals(in, p, p + t.length, t, 0, t.length);
    }
}
