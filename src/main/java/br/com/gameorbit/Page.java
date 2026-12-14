package br.com.gameorbit;

import java.util.Objects;

/**
 * A destination of the sidebar navigation, independent of the interface language.
 *
 * <p>Before the Alpha 4 refactoring, pages were identified by Portuguese labels such as
 * {@code "Configurações"}. Labels now come only from the ResourceBundles; navigation uses this type.
 * A platform page carries the canonical platform name ({@code "Steam"}, {@code "Local"}...), which is
 * the value stored in the database and is never translated.
 */
public record Page(Kind kind, String key) {
    public enum Kind { ALL_GAMES, FAVORITES, RECENT, STATS, STORAGE, DEALS, DIAGNOSTICS, SETTINGS, ABOUT, PLATFORM, COLLECTION }

    public static final Page ALL_GAMES = new Page(Kind.ALL_GAMES, null);
    public static final Page FAVORITES = new Page(Kind.FAVORITES, null);
    public static final Page RECENT = new Page(Kind.RECENT, null);
    public static final Page STATS = new Page(Kind.STATS, null);
    /** Beta 3: installed games on every local drive ({@link StorageView}). */
    public static final Page STORAGE = new Page(Kind.STORAGE, null);
    /** Beta 4 (experimental): prices and free games from a GameOrbit Deals feed ({@link DealsView}). */
    public static final Page DEALS = new Page(Kind.DEALS, null);
    public static final Page DIAGNOSTICS = new Page(Kind.DIAGNOSTICS, null);
    public static final Page SETTINGS = new Page(Kind.SETTINGS, null);
    public static final Page ABOUT = new Page(Kind.ABOUT, null);

    public Page {
        Objects.requireNonNull(kind, "kind");
        boolean keyed = kind == Kind.PLATFORM || kind == Kind.COLLECTION;
        if (keyed == (key == null || key.isBlank())) {
            throw new IllegalArgumentException("Platform and collection pages need a key; other pages must not have one");
        }
    }

    /** The canonical platform name of a platform page, otherwise null. */
    public String platform() {
        return kind == Kind.PLATFORM ? key : null;
    }

    /** Beta 6: the id of a collection page ({@link GameCollection}), otherwise null. */
    public String collection() {
        return kind == Kind.COLLECTION ? key : null;
    }

    public static Page collection(String id) {
        return new Page(Kind.COLLECTION, id);
    }

    /** Library filtered to one canonical platform name. */
    public static Page platform(String canonicalPlatform) {
        return new Page(Kind.PLATFORM, canonicalPlatform);
    }

    /** True for pages that show the game library (grid/list). */
    public boolean isLibrary() {
        return kind == Kind.ALL_GAMES || kind == Kind.FAVORITES || kind == Kind.RECENT || kind == Kind.PLATFORM || kind == Kind.COLLECTION;
    }
}
