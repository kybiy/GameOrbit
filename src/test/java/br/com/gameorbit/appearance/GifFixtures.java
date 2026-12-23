package br.com.gameorbit.appearance;

import javax.imageio.*;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageOutputStream;
import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.List;
import java.util.zip.CRC32;

/** Synthetic GIFs and images for the wallpaper tests (generated, never real user files). */
final class GifFixtures {
    private GifFixtures() {}

    /** Palette: 0 transparent, 1 red, 2 blue, 3 green, 4 white, 5 black. */
    static final int T = 0, RED = 1, BLUE = 2, GREEN = 3, WHITE = 4, BLACK = 5;
    static final int[] ARGB = {0x00000000, 0xffff0000, 0xff0000ff, 0xff00ff00, 0xffffffff, 0xff000000};
    private static final IndexColorModel PALETTE = new IndexColorModel(8, 6,
            new byte[] {0, (byte) 255, 0, 0, (byte) 255, 0},
            new byte[] {0, 0, 0, (byte) 255, (byte) 255, 0},
            new byte[] {0, 0, (byte) 255, 0, (byte) 255, 0}, 0);

    record Frame(int x, int y, int[][] pixels, int delayCs, String disposal) {
        static Frame fill(int x, int y, int w, int h, int color, int delayCs, String disposal) {
            int[][] p = new int[h][w];
            for (int[] row : p) java.util.Arrays.fill(row, color);
            return new Frame(x, y, p, delayCs, disposal);
        }
    }

    static BufferedImage indexed(int[][] pixels) {
        int h = pixels.length, w = pixels[0].length;
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_INDEXED, PALETTE);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) img.getRaster().setSample(x, y, 0, pixels[y][x]);
        return img;
    }

    /** @param loop NETSCAPE loop count, or null for no loop block */
    static byte[] gif(List<Frame> frames, Integer loop) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageWriter writer = ImageIO.getImageWritersByFormatName("gif").next();
        try (ImageOutputStream out = ImageIO.createImageOutputStream(bytes)) {
            writer.setOutput(out);
            writer.prepareWriteSequence(null);
            boolean first = true;
            for (Frame f : frames) {
                BufferedImage img = indexed(f.pixels());
                ImageWriteParam param = writer.getDefaultWriteParam();
                IIOMetadata meta = writer.getDefaultImageMetadata(new ImageTypeSpecifier(img), param);
                String fmt = meta.getNativeMetadataFormatName();
                IIOMetadataNode root = (IIOMetadataNode) meta.getAsTree(fmt);
                IIOMetadataNode gce = node(root, "GraphicControlExtension");
                gce.setAttribute("disposalMethod", f.disposal());
                gce.setAttribute("userInputFlag", "FALSE");
                gce.setAttribute("transparentColorFlag", "TRUE");
                gce.setAttribute("delayTime", Integer.toString(f.delayCs()));
                gce.setAttribute("transparentColorIndex", "0");
                IIOMetadataNode desc = node(root, "ImageDescriptor");
                desc.setAttribute("imageLeftPosition", Integer.toString(f.x()));
                desc.setAttribute("imageTopPosition", Integer.toString(f.y()));
                // The JDK writer interlaces by default and its reader loses rows of tiny interlaced frames.
                desc.setAttribute("interlaceFlag", "FALSE");
                if (first && loop != null) {
                    IIOMetadataNode apps = node(root, "ApplicationExtensions");
                    IIOMetadataNode app = new IIOMetadataNode("ApplicationExtension");
                    app.setAttribute("applicationID", "NETSCAPE");
                    app.setAttribute("authenticationCode", "2.0");
                    app.setUserObject(new byte[] {1, (byte) (loop & 0xff), (byte) ((loop >> 8) & 0xff)});
                    apps.appendChild(app);
                }
                meta.setFromTree(fmt, root);
                writer.writeToSequence(new IIOImage(img, null, meta), param);
                first = false;
            }
            writer.endWriteSequence();
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }

    private static IIOMetadataNode node(IIOMetadataNode root, String name) {
        for (int i = 0; i < root.getLength(); i++) if (root.item(i).getNodeName().equals(name)) return (IIOMetadataNode) root.item(i);
        IIOMetadataNode n = new IIOMetadataNode(name);
        root.appendChild(n);
        return n;
    }

    /** A valid tiny GIF whose logical screen claims {@code w} x {@code h}. */
    static byte[] gifHeaderClaiming(int w, int h) {
        return new byte[] {'G', 'I', 'F', '8', '9', 'a', (byte) w, (byte) (w >> 8), (byte) h, (byte) (h >> 8), (byte) 0x80, 0, 0,
                0, 0, 0, (byte) 255, (byte) 255, (byte) 255,
                0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0,
                2, 2, 0x44, 0x01, 0, 0x3B};
    }

    /** A PNG with only a (valid) IHDR claiming the size; enough for the size check before decoding. */
    static byte[] pngHeaderClaiming(int w, int h) {
        ByteBuffer ihdr = ByteBuffer.allocate(17);
        ihdr.put("IHDR".getBytes()).putInt(w).putInt(h).put((byte) 8).put((byte) 6).put((byte) 0).put((byte) 0).put((byte) 0);
        CRC32 crc = new CRC32();
        crc.update(ihdr.array());
        ByteBuffer png = ByteBuffer.allocate(8 + 4 + 17 + 4 + 12);
        png.put(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'}).putInt(13).put(ihdr.array()).putInt((int) crc.getValue());
        CRC32 end = new CRC32();
        end.update("IEND".getBytes());
        png.putInt(0).put("IEND".getBytes()).putInt((int) end.getValue());
        return png.array();
    }

    static Path write(Path dir, String name, byte[] data) throws IOException {
        return Files.write(dir.resolve(name), data);
    }

    static Path png(Path dir, String name, int w, int h, int argb) throws IOException {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) img.setRGB(x, y, argb);
        Path p = dir.resolve(name);
        ImageIO.write(img, "png", p.toFile());
        return p;
    }
}
