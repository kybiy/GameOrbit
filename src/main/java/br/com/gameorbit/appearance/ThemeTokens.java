package br.com.gameorbit.appearance;

import java.util.Locale;

/**
 * The CSS tokens that personalization changes (Beta 6). All colours of the stylesheet stay in
 * {@code gameorbit.css}; this only computes the few values that depend on the user's choices:
 * the accent (and readable text on it) and the translucent backgrounds of the sidebar, footer, page and cards.
 * Opacity is applied to these background colours only, never to the nodes, so text and icons stay fully opaque.
 */
public final class ThemeTokens {
    private ThemeTokens() {}

    // Must match .root / .root.light in gameorbit.css.
    static final int[] DARK_BG = {0x11, 0x14, 0x1c}, DARK_SIDE = {0x16, 0x19, 0x22}, DARK_PANEL = {0x1c, 0x20, 0x2c};
    static final int[] LIGHT_BG = {0xf2, 0xf3, 0xf8}, LIGHT_SIDE = {0xfa, 0xfa, 0xff}, LIGHT_PANEL = {0xff, 0xff, 0xff};
    /** How much of the page background stays behind the content over a wallpaper (readability). */
    static final double PAGE_SCRIM = 0.30;

    /** Accent style for the main window and its dialogs (opaque; dialogs never see the wallpaper). */
    public static String accentStyle(String accent) {
        String a = accent != null && accent.matches("#[0-9a-fA-F]{6}") ? accent.toLowerCase(Locale.ROOT) : AppearanceSettings.DEFAULT_ACCENT;
        return "-orbit-accent: " + a + "; -orbit-on-accent: " + (luminance(a) > .179 ? "black" : "white") + ";";
    }

    /**
     * Background tokens for the window shell. Without a wallpaper the cards and sidebar sit on the plain page
     * colour, so an empty string (the stylesheet's opaque defaults, identical to Beta 5) is returned when
     * nothing is translucent.
     */
    public static String glassStyle(AppearanceSettings s, boolean wallpaperShown) {
        if (!wallpaperShown && s.sidebarOpacity() >= 100 && s.cardOpacity() >= 100) return "";
        int[] bg = s.light() ? LIGHT_BG : DARK_BG, side = s.light() ? LIGHT_SIDE : DARK_SIDE, panel = s.light() ? LIGHT_PANEL : DARK_PANEL;
        double sideA = s.sidebarOpacity() / 100.0, cardA = s.cardOpacity() / 100.0;
        double pageA = wallpaperShown ? PAGE_SCRIM : 1.0;
        return "-orbit-page-bg: " + rgba(bg, pageA) + "; -orbit-side-bg: " + rgba(side, sideA)
                + "; -orbit-footer-bg: " + rgba(side, Math.min(1, sideA + 0.1)) + "; -orbit-card-bg: " + rgba(panel, cardA) + ";";
    }

    /** Sidebar text gets a soft shadow when it sits over a wallpaper through a mostly transparent sidebar. */
    public static boolean needsContrastShadow(AppearanceSettings s, boolean wallpaperShown) {
        return wallpaperShown && s.sidebarOpacity() < 70;
    }

    static String rgba(int[] c, double a) {
        return String.format(Locale.ROOT, "rgba(%d, %d, %d, %.2f)", c[0], c[1], c[2], Math.clamp(a, 0, 1));
    }

    public static double luminance(String hex) {
        int v = Integer.parseInt(hex.substring(1), 16);
        return .2126 * linear(((v >> 16) & 0xff) / 255.0) + .7152 * linear(((v >> 8) & 0xff) / 255.0) + .0722 * linear((v & 0xff) / 255.0);
    }

    /** WCAG contrast ratio between two #rrggbb colours. */
    public static double contrast(String a, String b) {
        double x = luminance(a) + .05, y = luminance(b) + .05;
        return Math.max(x, y) / Math.min(x, y);
    }

    private static double linear(double c) { return c <= .04045 ? c / 12.92 : Math.pow((c + .055) / 1.055, 2.4); }
}
