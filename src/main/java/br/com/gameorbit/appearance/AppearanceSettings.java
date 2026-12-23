package br.com.gameorbit.appearance;

import java.util.*;
import java.util.function.BiFunction;

/**
 * Every appearance preference in one immutable value (Beta 6). Stored as plain settings rows (the existing
 * {@code setting} table): {@code light} and {@code accent} keep their Beta 5 keys and meaning, the rest use the
 * {@code appearance.*} prefix. Anything missing, outdated or invalid falls back to the default, and the
 * default is exactly the Beta 5 look (dark, lavender accent, no wallpaper, opaque sidebar and cards).
 */
public record AppearanceSettings(boolean light, String accent, String wallpaper, Position position,
                                 int focusX, int focusY, int brightness, int blur, int sidebarOpacity,
                                 boolean sidebarBlur, int cardOpacity, Profile profile, boolean loop,
                                 boolean playing, boolean pauseMinimized, boolean pauseTray,
                                 boolean pauseGame, boolean pauseLocked) {
    public static final String DEFAULT_ACCENT = "#929cff";
    /** Preset accents offered next to the color picker (the first is the GameOrbit default). */
    public static final List<String> ACCENTS = List.of(DEFAULT_ACCENT, "#63b7aa", "#da98c1", "#f4c15d", "#71d6a6", "#8ec5ff", "#f38b94", "#c8aae5", "#ff9e64", "#e6e8f0");
    public static final int MIN_SIDEBAR_OPACITY = 35, MIN_CARD_OPACITY = 45, MAX_BLUR = 30;

    public enum Position { FILL, FIT, CENTER, STRETCH, TILE }

    /**
     * Animation profiles: frame-rate cap (frames shorter than 1/fps are merged, so the animation keeps
     * its speed), resolution scale of the decoded frames against the window, and the decoded-frame budget.
     */
    public enum Profile {
        ECONOMY(15, 0.5, 48L << 20), BALANCED(30, 0.75, 128L << 20), QUALITY(50, 1.0, 256L << 20);
        public final int maxFps;
        public final double scale;
        public final long frameBudgetBytes;
        Profile(int maxFps, double scale, long budget) { this.maxFps = maxFps; this.scale = scale; this.frameBudgetBytes = budget; }
    }

    public static final AppearanceSettings DEFAULT = new AppearanceSettings(false, DEFAULT_ACCENT, "", Position.FILL, 50, 50,
            0, 0, 100, false, 100, Profile.BALANCED, true, true, true, true, true, true);

    public AppearanceSettings {
        accent = accent != null && accent.matches("#[0-9a-fA-F]{6}") ? accent.toLowerCase(Locale.ROOT) : DEFAULT_ACCENT;
        wallpaper = wallpaper == null || !WallpaperStore.isManagedName(wallpaper) ? "" : wallpaper;
        position = position == null ? Position.FILL : position;
        focusX = Math.clamp(focusX, 0, 100);
        focusY = Math.clamp(focusY, 0, 100);
        brightness = Math.clamp(brightness, -80, 60);
        blur = Math.clamp(blur, 0, MAX_BLUR);
        sidebarOpacity = Math.clamp(sidebarOpacity, MIN_SIDEBAR_OPACITY, 100);
        cardOpacity = Math.clamp(cardOpacity, MIN_CARD_OPACITY, 100);
        profile = profile == null ? Profile.BALANCED : profile;
    }

    public boolean hasWallpaper() { return !wallpaper.isEmpty(); }
    public boolean isDefault() { return equals(DEFAULT); }

    /** Reads settings through {@code get(key, fallback)}; never throws. */
    public static AppearanceSettings load(BiFunction<String, String, String> get) {
        AppearanceSettings d = DEFAULT;
        return new AppearanceSettings(
                bool(get.apply("light", "false"), d.light),
                get.apply("accent", d.accent),
                get.apply(P + "wallpaper", ""),
                enumOf(Position.class, get.apply(P + "position", ""), d.position),
                integer(get.apply(P + "focusX", ""), d.focusX),
                integer(get.apply(P + "focusY", ""), d.focusY),
                integer(get.apply(P + "brightness", ""), d.brightness),
                integer(get.apply(P + "blur", ""), d.blur),
                integer(get.apply(P + "sidebarOpacity", ""), d.sidebarOpacity),
                bool(get.apply(P + "sidebarBlur", ""), d.sidebarBlur),
                integer(get.apply(P + "cardOpacity", ""), d.cardOpacity),
                enumOf(Profile.class, get.apply(P + "profile", ""), d.profile),
                bool(get.apply(P + "loop", ""), d.loop),
                bool(get.apply(P + "playing", ""), d.playing),
                bool(get.apply(P + "pause.minimized", ""), d.pauseMinimized),
                bool(get.apply(P + "pause.tray", ""), d.pauseTray),
                bool(get.apply(P + "pause.game", ""), d.pauseGame),
                bool(get.apply(P + "pause.locked", ""), d.pauseLocked));
    }

    static final String P = "appearance.";

    /** Every key this record owns, with its value (written in one save). */
    public Map<String, String> toSettings() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("light", Boolean.toString(light));
        m.put("accent", accent);
        m.put(P + "wallpaper", wallpaper);
        m.put(P + "position", position.name());
        m.put(P + "focusX", Integer.toString(focusX));
        m.put(P + "focusY", Integer.toString(focusY));
        m.put(P + "brightness", Integer.toString(brightness));
        m.put(P + "blur", Integer.toString(blur));
        m.put(P + "sidebarOpacity", Integer.toString(sidebarOpacity));
        m.put(P + "sidebarBlur", Boolean.toString(sidebarBlur));
        m.put(P + "cardOpacity", Integer.toString(cardOpacity));
        m.put(P + "profile", profile.name());
        m.put(P + "loop", Boolean.toString(loop));
        m.put(P + "playing", Boolean.toString(playing));
        m.put(P + "pause.minimized", Boolean.toString(pauseMinimized));
        m.put(P + "pause.tray", Boolean.toString(pauseTray));
        m.put(P + "pause.game", Boolean.toString(pauseGame));
        m.put(P + "pause.locked", Boolean.toString(pauseLocked));
        return m;
    }

    private static boolean bool(String s, boolean fallback) {
        return "true".equalsIgnoreCase(s) ? true : "false".equalsIgnoreCase(s) ? false : fallback;
    }

    private static int integer(String s, int fallback) {
        try { return Integer.parseInt(s.strip()); } catch (RuntimeException e) { return fallback; }
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, String s, E fallback) {
        try { return Enum.valueOf(type, s.strip().toUpperCase(Locale.ROOT)); } catch (RuntimeException e) { return fallback; }
    }

    // Copy helpers for the settings editor.
    public AppearanceSettings withLight(boolean v) { return new AppearanceSettings(v, accent, wallpaper, position, focusX, focusY, brightness, blur, sidebarOpacity, sidebarBlur, cardOpacity, profile, loop, playing, pauseMinimized, pauseTray, pauseGame, pauseLocked); }
    public AppearanceSettings withAccent(String v) { return new AppearanceSettings(light, v, wallpaper, position, focusX, focusY, brightness, blur, sidebarOpacity, sidebarBlur, cardOpacity, profile, loop, playing, pauseMinimized, pauseTray, pauseGame, pauseLocked); }
    public AppearanceSettings withWallpaper(String v) { return new AppearanceSettings(light, accent, v, position, focusX, focusY, brightness, blur, sidebarOpacity, sidebarBlur, cardOpacity, profile, loop, playing, pauseMinimized, pauseTray, pauseGame, pauseLocked); }
    public AppearanceSettings withPosition(Position v, int x, int y) { return new AppearanceSettings(light, accent, wallpaper, v, x, y, brightness, blur, sidebarOpacity, sidebarBlur, cardOpacity, profile, loop, playing, pauseMinimized, pauseTray, pauseGame, pauseLocked); }
    public AppearanceSettings withBrightness(int v) { return new AppearanceSettings(light, accent, wallpaper, position, focusX, focusY, v, blur, sidebarOpacity, sidebarBlur, cardOpacity, profile, loop, playing, pauseMinimized, pauseTray, pauseGame, pauseLocked); }
    public AppearanceSettings withBlur(int v) { return new AppearanceSettings(light, accent, wallpaper, position, focusX, focusY, brightness, v, sidebarOpacity, sidebarBlur, cardOpacity, profile, loop, playing, pauseMinimized, pauseTray, pauseGame, pauseLocked); }
    public AppearanceSettings withSidebar(int opacity, boolean frosted) { return new AppearanceSettings(light, accent, wallpaper, position, focusX, focusY, brightness, blur, opacity, frosted, cardOpacity, profile, loop, playing, pauseMinimized, pauseTray, pauseGame, pauseLocked); }
    public AppearanceSettings withCardOpacity(int v) { return new AppearanceSettings(light, accent, wallpaper, position, focusX, focusY, brightness, blur, sidebarOpacity, sidebarBlur, v, profile, loop, playing, pauseMinimized, pauseTray, pauseGame, pauseLocked); }
    public AppearanceSettings withAnimation(Profile p, boolean loopForever, boolean play) { return new AppearanceSettings(light, accent, wallpaper, position, focusX, focusY, brightness, blur, sidebarOpacity, sidebarBlur, cardOpacity, p, loopForever, play, pauseMinimized, pauseTray, pauseGame, pauseLocked); }
    public AppearanceSettings withPauses(boolean minimized, boolean tray, boolean game, boolean locked) { return new AppearanceSettings(light, accent, wallpaper, position, focusX, focusY, brightness, blur, sidebarOpacity, sidebarBlur, cardOpacity, profile, loop, playing, minimized, tray, game, locked); }
}
