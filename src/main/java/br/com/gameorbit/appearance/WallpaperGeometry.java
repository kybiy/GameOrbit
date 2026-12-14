package br.com.gameorbit.appearance;

/** Where the wallpaper is drawn for each positioning mode (pure, used by {@link WallpaperLayer}). */
public final class WallpaperGeometry {
    private WallpaperGeometry() {}

    /** {x, y, width, height} of the image for a positioning mode; focus 0..1 chooses the visible part when cropped. */
    public static double[] of(AppearanceSettings.Position mode, double sw, double sh, double w, double h, double fx, double fy) {
        double dw, dh;
        switch (mode) {
            case STRETCH -> { return new double[] {0, 0, w, h}; }
            case FIT -> { double s = Math.min(w / sw, h / sh); dw = sw * s; dh = sh * s; }
            case CENTER, TILE -> { dw = sw; dh = sh; }
            default -> { double s = Math.max(w / sw, h / sh); dw = sw * s; dh = sh * s; } // FILL
        }
        return new double[] {(w - dw) * fx, (h - dh) * fy, dw, dh};
    }
}
