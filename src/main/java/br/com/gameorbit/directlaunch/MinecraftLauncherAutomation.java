package br.com.gameorbit.directlaunch;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

import static br.com.gameorbit.directlaunch.AccessibleNode.*;

/**
 * Official Minecraft Launcher (Xbox app / Microsoft Store, {@code Minecraft.exe}, window class
 * {@code MCLWindow}). Its content is a Chromium (CEF) page, visible to MSAA only when the launcher
 * runs with the {@code force-renderer-accessibility} CEF option ({@link MinecraftLauncherSettings}).
 *
 * <p>Structure observed on the real launcher 2.6.2.0 (2026-12-02, Portuguese UI):
 * game tabs (role tab) "MINECRAFT: JAVA EDITION" (selected state when shown), page tabs "Jogar",
 * "Instalações", ..., and the button "JOGAR" (role button, default action "press"). The English
 * names ("PLAY"/"Play") follow the launcher's own translation and still need confirmation on a
 * launcher in English. Nothing is pressed unless the Java Edition tab and the Play page are the
 * selected ones and exactly one enabled Play button is visible; any dialog stops the automation.
 */
public final class MinecraftLauncherAutomation implements LauncherAutomation {
    public static final String GAME_ID = "xbox:minecraft_java";
    static final AccessibilityBridge.WindowQuery WINDOW = new AccessibilityBridge.WindowQuery("Minecraft.exe", "MCLWindow");
    private static final String JAVA_TAB = "minecraft: java edition";
    private static final Set<String> PLAY_PAGE = Set.of("jogar", "play");
    private static final Set<String> PLAY_BUTTON = Set.of("jogar", "play");
    /** MSAA roles that take user action: link, list item, edit, button, checkbox, radio, combo box, button dropdown, menu item. */
    private static final Set<Integer> INTERACTIVE_ROLES = Set.of(30, 34, 42, ROLE_BUTTON, 44, 45, 46, 56, 57, 12);

    /** Consecutive reads of a fully shown Play-page structure without any known name before giving up. */
    static final int UNRECOGNIZED_READS = 3;

    private final Supplier<String> locale;

    public MinecraftLauncherAutomation() { this(() -> ""); }

    /** @param locale the launcher's own {@code locale} setting (e.g. "pt-BR"); empty when unknown. */
    public MinecraftLauncherAutomation(Supplier<String> locale) {
        this.locale = locale == null ? () -> "" : locale;
    }

    @Override public String gameId() { return GAME_ID; }
    @Override public AccessibilityBridge.WindowQuery window() { return WINDOW; }

    @Override
    public Decision inspect(AccessibleNode root) {
        // The launcher's locale setting is the language-independent evidence: names are known only in
        // Portuguese (validated) and English. Any other language is left manual right away.
        if (!supportedLocale(locale())) return new Decision.Stop("unsupported_language");
        if (root == null || root.children().isEmpty()) return new Decision.Wait("no_content");
        List<AccessibleNode> overlays = root.find(n -> (n.role() == ROLE_DIALOG || n.role() == ROLE_ALERT) && n.visible());
        // A prompt that asks for something (sign-in, update, purchase, terms) has controls: never act around it.
        if (overlays.stream().anyMatch(MinecraftLauncherAutomation::interactive)) return new Decision.Stop("dialog");
        // A passive one is the launcher's own status (the "Loading" spinner is an alert marked busy): wait.
        if (!overlays.isEmpty()) return new Decision.Wait("busy_indicator");
        List<AccessibleNode> java = root.find(n -> n.role() == ROLE_TAB && JAVA_TAB.equals(normalize(n.name())));
        if (java.isEmpty()) return new Decision.Wait("loading");
        if (java.stream().noneMatch(n -> n.has(STATE_SELECTED))) return new Decision.Stop("not_java_page");
        List<AccessibleNode> pages = root.find(n -> n.role() == ROLE_TAB && PLAY_PAGE.contains(normalize(n.name())));
        if (!pages.isEmpty() && pages.stream().noneMatch(n -> n.has(STATE_SELECTED))) return new Decision.Stop("not_play_page");
        List<AccessibleNode> buttons = root.find(n -> n.role() == ROLE_BUTTON && n.visible() && PLAY_BUTTON.contains(normalize(n.name())));
        if (buttons.isEmpty()) {
            // A page tab other than the game tab is selected, yet no tab or button has a known name:
            // the page is shown in a language whose names are unknown (or the launcher changed).
            // Loading never looks like this (no page tab is selected yet), and nothing is pressed.
            boolean pageShown = !root.find(n -> n.role() == ROLE_TAB && n.has(STATE_SELECTED) && !JAVA_TAB.equals(normalize(n.name()))).isEmpty();
            if (pages.isEmpty() && pageShown) return new Decision.Wait("unrecognized_page", UNRECOGNIZED_READS);
            return new Decision.Wait("no_play_button");
        }
        if (buttons.size() > 1) return new Decision.Stop("ambiguous_play_button");
        AccessibleNode play = buttons.get(0);
        if (play.has(STATE_UNAVAILABLE)) return new Decision.Wait("play_disabled");
        return new Decision.Press(play);
    }

    private static boolean interactive(AccessibleNode overlay) {
        return !overlay.find(n -> n != overlay && n.visible() && INTERACTIVE_ROLES.contains(n.role())).isEmpty();
    }

    private String locale() {
        try { return normalize(locale.get()); } catch (RuntimeException e) { return ""; }
    }

    /** Unknown (empty) is allowed: the names then decide, and an unknown page stops after a few reads. */
    static boolean supportedLocale(String normalized) {
        return normalized.isEmpty() || normalized.startsWith("pt") || normalized.startsWith("en");
    }

    static String normalize(String s) {
        String n = Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFKC).strip().replaceAll("\\s+", " ");
        return n.toLowerCase(Locale.ROOT);
    }
}
