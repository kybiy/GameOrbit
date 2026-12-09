package br.com.gameorbit.ui;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

/** Deals chips and notes stay readable (WCAG AA, 4.5:1) on the translucent backgrounds of both themes. */
final class DealsThemeContrastTest {
    private static final String DARK_PANEL = "#1c202c", LIGHT_PANEL = "#ffffff", DARK_BG = "#11141c", LIGHT_BG = "#f2f3f8";

    /** Colour of {@code r,g,b} at {@code alpha} painted over an opaque hex background. */
    static String over(int r, int g, int b, double alpha, String bg) {
        int br = Integer.parseInt(bg.substring(1, 3), 16), bgG = Integer.parseInt(bg.substring(3, 5), 16), bb = Integer.parseInt(bg.substring(5, 7), 16);
        return String.format("#%02x%02x%02x",
                Math.round(r * alpha + br * (1 - alpha)), Math.round(g * alpha + bgG * (1 - alpha)), Math.round(b * alpha + bb * (1 - alpha)));
    }

    private static void readable(String text, String bg, String what) {
        double c = ThemeAccessibilityTestAccess.contrast(text, bg);
        assertTrue(c >= 4.5, what + ": " + text + " on " + bg + " = " + c);
    }

    @Test
    void chipsAndWarningsMeetAaInBothThemes() throws Exception {
        String css;
        try (InputStream in = getClass().getResourceAsStream("/css/gameorbit.css")) {
            css = new String(Objects.requireNonNull(in).readAllBytes(), StandardCharsets.UTF_8);
        }
        // Guard: the values checked below are the ones the stylesheet uses.
        assertTrue(css.contains(".deals-chip-temporary-free-trial { -fx-background-color: -orbit-warning-soft; -fx-text-fill: #f4c15d; }"));
        assertTrue(css.contains(".root.light .deals-chip-temporary-free-trial { -fx-text-fill: #7a5100; }"));
        assertTrue(css.contains("-orbit-warning-soft: rgba(244, 193, 93, 0.16)"));
        assertTrue(css.contains("-orbit-warning-soft: rgba(148, 98, 0, 0.12)"));
        assertTrue(css.contains(".deals-chip-low { -fx-background-color: rgba(113, 214, 166, 0.16); -fx-text-fill: -orbit-green; }"));
        // Prices keep the normal text colour; green is reserved for the special-offer chips.
        assertTrue(css.contains(".deals-price { -fx-font-size: 16px; -fx-font-weight: bold; }"));

        // Temporary trial chip and the stale warning share these colours.
        readable("#f4c15d", over(244, 193, 93, 0.16, DARK_PANEL), "trial/stale, dark panel");
        readable("#f4c15d", over(244, 193, 93, 0.16, DARK_BG), "stale, dark page");
        readable("#7a5100", over(148, 98, 0, 0.12, LIGHT_PANEL), "trial/stale, light panel");
        readable("#7a5100", over(148, 98, 0, 0.12, LIGHT_BG), "stale, light page");
        // Historical-low chip.
        readable("#71d6a6", over(113, 214, 166, 0.16, DARK_PANEL), "historical low, dark");
        readable("#187752", over(113, 214, 166, 0.16, LIGHT_PANEL), "historical low, light");
        // Default accent for the attribution links on the dark page.
        readable("#929cff", DARK_BG, "attribution link, dark");
    }
}
