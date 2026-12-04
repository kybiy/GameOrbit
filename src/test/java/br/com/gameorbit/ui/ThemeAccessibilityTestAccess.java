package br.com.gameorbit.ui;

/** Lets tests in other packages reuse the WCAG contrast formula of {@link ThemeAccessibilityTest}. */
public final class ThemeAccessibilityTestAccess {
    private ThemeAccessibilityTestAccess() {}

    public static double contrast(String a, String b) {
        return ThemeAccessibilityTest.contrast(a, b);
    }
}
