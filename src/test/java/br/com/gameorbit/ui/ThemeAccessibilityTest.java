package br.com.gameorbit.ui;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Stage 5: text contrast of both themes (WCAG 2.1 AA, 4.5:1 for normal text) and visible keyboard
 * focus, checked directly on the stylesheet so a colour change cannot silently break it.
 */
class ThemeAccessibilityTest {
    private static String css() throws IOException {
        try (InputStream in = ThemeAccessibilityTest.class.getResourceAsStream("/css/gameorbit.css")) {
            assertNotNull(in);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Map<String, String> palette(String css, String selector) {
        int start = css.indexOf(selector);
        assertTrue(start >= 0, selector);
        String block = css.substring(css.indexOf('{', start) + 1, css.indexOf('}', start));
        Map<String, String> out = new HashMap<>();
        Matcher m = Pattern.compile("(-orbit-[a-z-]+):\\s*(#[0-9a-fA-F]{6})").matcher(block);
        while (m.find()) out.put(m.group(1), m.group(2));
        return out;
    }

    private static double luminance(String hex) {
        double[] c = new double[3];
        for (int i = 0; i < 3; i++) {
            double v = Integer.parseInt(hex.substring(1 + 2 * i, 3 + 2 * i), 16) / 255.0;
            c[i] = v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
        }
        return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
    }

    static double contrast(String a, String b) {
        double x = luminance(a), y = luminance(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    @Test
    void textColoursMeetAaContrastInBothThemes() throws IOException {
        String css = css();
        Map<String, String> dark = palette(css, ".root, .dialog-pane {");
        Map<String, String> light = new HashMap<>(dark);
        light.putAll(palette(css, ".root.light, .dialog-pane.light {"));
        for (var theme : Map.of("dark", dark, "light", light).entrySet()) {
            Map<String, String> p = theme.getValue();
            for (String text : new String[]{"-orbit-ink", "-orbit-muted"}) {
                for (String bg : new String[]{"-orbit-bg", "-orbit-side", "-orbit-panel", "-orbit-field"}) {
                    double ratio = contrast(p.get(text), p.get(bg));
                    assertTrue(ratio >= 4.5, theme.getKey() + " " + text + " on " + bg + " = " + ratio);
                }
            }
        }
        // Default accent with the default on-accent text (black) on primary buttons.
        assertTrue(contrast(dark.get("-orbit-accent"), "#000000") >= 4.5);
    }

    @Test
    void accentTextIsDarkenedOnTheLightThemeAndKeyboardFocusIsVisible() throws IOException {
        String css = css();
        assertTrue(css.contains(".root.light .accent-text"), "light theme overrides accent text colour");
        // The default accent alone would fail on the light background, which is why the override exists.
        assertTrue(contrast("#929cff", "#f2f3f8") < 4.5);
        for (String selector : new String[]{".button:focus-visible", ".game-tile:focus-visible",
                ".text-field:focus-visible", ".combo-box:focus-visible", ".expander:focus-visible"}) {
            assertTrue(css.contains(selector), "missing focus style " + selector);
        }
    }
}
