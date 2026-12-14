package br.com.gameorbit.appearance;

import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;

import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import java.io.IOException;

/** Reads the GIF fields ImageIO exposes only as metadata trees (javax_imageio_gif_*_1.0). */
final class GifMetadata {
    private GifMetadata() {}

    enum Disposal { NONE, KEEP, BACKGROUND, PREVIOUS }

    /** One frame's placement and timing. Delay in milliseconds (0 when the file says 0). */
    record Frame(int x, int y, int width, int height, Disposal disposal, int delayMs, boolean transparent) {}

    static int[] screenSize(ImageReader reader) throws IOException {
        IIOMetadata stream = reader.getStreamMetadata();
        if (stream == null) return null;
        Node root = stream.getAsTree("javax_imageio_gif_stream_1.0");
        Node lsd = child(root, "LogicalScreenDescriptor");
        if (lsd == null) return null;
        return new int[] { attr(lsd, "logicalScreenWidth", 0), attr(lsd, "logicalScreenHeight", 0) };
    }

    /** NETSCAPE2.0 loop count: 0 = forever; -1 when absent (the animation plays once). */
    static int loopCount(ImageReader reader, int frameIndex) throws IOException {
        IIOMetadata meta = reader.getImageMetadata(frameIndex);
        Node root = meta.getAsTree("javax_imageio_gif_image_1.0");
        Node apps = child(root, "ApplicationExtensions");
        if (apps == null) return -1;
        for (Node n = apps.getFirstChild(); n != null; n = n.getNextSibling()) {
            NamedNodeMap a = n.getAttributes();
            if (a == null) continue;
            Node id = a.getNamedItem("applicationID"), auth = a.getNamedItem("authenticationCode");
            if (id == null || auth == null) continue;
            if (!"NETSCAPE".equalsIgnoreCase(id.getNodeValue()) && !"ANIMEXTS".equalsIgnoreCase(id.getNodeValue())) continue;
            if (n instanceof javax.imageio.metadata.IIOMetadataNode node && node.getUserObject() instanceof byte[] data && data.length >= 3 && data[0] == 1)
                return (data[1] & 0xff) | ((data[2] & 0xff) << 8);
        }
        return -1;
    }

    static Frame frame(ImageReader reader, int index) throws IOException {
        IIOMetadata meta = reader.getImageMetadata(index);
        Node root = meta.getAsTree("javax_imageio_gif_image_1.0");
        Node d = child(root, "ImageDescriptor");
        Node g = child(root, "GraphicControlExtension");
        int x = d == null ? 0 : attr(d, "imageLeftPosition", 0), y = d == null ? 0 : attr(d, "imageTopPosition", 0);
        int w = d == null ? reader.getWidth(index) : attr(d, "imageWidth", reader.getWidth(index));
        int h = d == null ? reader.getHeight(index) : attr(d, "imageHeight", reader.getHeight(index));
        Disposal disposal = Disposal.NONE;
        int delay = 0;
        boolean transparent = false;
        if (g != null) {
            String m = text(g, "disposalMethod");
            disposal = switch (m == null ? "" : m) {
                case "doNotDispose" -> Disposal.KEEP;
                case "restoreToBackgroundColor" -> Disposal.BACKGROUND;
                case "restoreToPrevious" -> Disposal.PREVIOUS;
                default -> Disposal.NONE;
            };
            delay = attr(g, "delayTime", 0) * 10;
            transparent = "TRUE".equalsIgnoreCase(text(g, "transparentColorFlag"));
        }
        return new Frame(x, y, w, h, disposal, delay, transparent);
    }

    private static Node child(Node parent, String name) {
        if (parent == null) return null;
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) if (name.equals(n.getNodeName())) return n;
        return null;
    }

    private static String text(Node n, String attribute) {
        Node a = n.getAttributes() == null ? null : n.getAttributes().getNamedItem(attribute);
        return a == null ? null : a.getNodeValue();
    }

    private static int attr(Node n, String attribute, int fallback) {
        try { String v = text(n, attribute); return v == null ? fallback : Integer.parseInt(v); } catch (NumberFormatException e) { return fallback; }
    }
}
