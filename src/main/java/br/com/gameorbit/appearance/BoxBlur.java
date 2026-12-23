package br.com.gameorbit.appearance;

/** Separable box blur on ARGB pixels; three passes approximate a Gaussian. Runs once per decoded frame. */
final class BoxBlur {
    private BoxBlur() {}

    static void blur(int[] px, int w, int h, int radius, int passes) {
        if (radius < 1 || w < 2 || h < 2) return;
        int[] tmp = new int[px.length];
        for (int p = 0; p < passes; p++) {
            horizontal(px, tmp, w, h, radius);
            vertical(tmp, px, w, h, radius);
        }
    }

    private static void horizontal(int[] in, int[] out, int w, int h, int r) {
        int div = 2 * r + 1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            long a = 0, rr = 0, g = 0, b = 0;
            for (int i = -r; i <= r; i++) {
                int c = in[row + Math.clamp(i, 0, w - 1)];
                a += c >>> 24; rr += (c >> 16) & 0xff; g += (c >> 8) & 0xff; b += c & 0xff;
            }
            for (int x = 0; x < w; x++) {
                out[row + x] = (int) ((a / div) << 24 | (rr / div) << 16 | (g / div) << 8 | (b / div));
                int add = in[row + Math.min(w - 1, x + r + 1)], sub = in[row + Math.max(0, x - r)];
                a += (add >>> 24) - (sub >>> 24);
                rr += ((add >> 16) & 0xff) - ((sub >> 16) & 0xff);
                g += ((add >> 8) & 0xff) - ((sub >> 8) & 0xff);
                b += (add & 0xff) - (sub & 0xff);
            }
        }
    }

    private static void vertical(int[] in, int[] out, int w, int h, int r) {
        int div = 2 * r + 1;
        for (int x = 0; x < w; x++) {
            long a = 0, rr = 0, g = 0, b = 0;
            for (int i = -r; i <= r; i++) {
                int c = in[Math.clamp(i, 0, h - 1) * w + x];
                a += c >>> 24; rr += (c >> 16) & 0xff; g += (c >> 8) & 0xff; b += c & 0xff;
            }
            for (int y = 0; y < h; y++) {
                out[y * w + x] = (int) ((a / div) << 24 | (rr / div) << 16 | (g / div) << 8 | (b / div));
                int add = in[Math.min(h - 1, y + r + 1) * w + x], sub = in[Math.max(0, y - r) * w + x];
                a += (add >>> 24) - (sub >>> 24);
                rr += ((add >> 16) & 0xff) - ((sub >> 16) & 0xff);
                g += ((add >> 8) & 0xff) - ((sub >> 8) & 0xff);
                b += (add & 0xff) - (sub & 0xff);
            }
        }
    }
}
