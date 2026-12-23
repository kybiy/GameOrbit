package br.com.gameorbit;

import java.util.*;

/**
 * A virtual folder of games (Beta 6). It only references stable game ids: games, sessions, artwork,
 * favorites and statistics are never copied. A manual collection keeps an ordered member list; a smart
 * collection keeps rules ({@link SmartRules}) and computes its members from the library on demand.
 *
 * @param position order in the sidebar (0 = first); pinned collections are listed before the others
 * @param members  manual collections only, in the order the games were added; empty for smart ones
 */
public record GameCollection(String id, String name, Kind kind, String icon, String color, int position,
                             boolean pinned, String rules, long created, List<String> members) {
    public enum Kind { MANUAL, SMART;
        String code() { return name().toLowerCase(Locale.ROOT); }
        static Kind parse(String s) { return "smart".equalsIgnoreCase(s) ? SMART : MANUAL; }
    }

    /** Icons offered in the collection editor; anything else falls back to the first. */
    public static final List<String> ICONS = List.of("folder", "heart", "game", "clock", "tag", "chart", "globe", "check", "gift", "storage");
    /** Default colors of new collections (also the editor's palette). */
    public static final List<String> COLORS = List.of("#929cff", "#63b7aa", "#da98c1", "#f4c15d", "#71d6a6", "#8ec5ff", "#f38b94", "#c8aae5");
    public static final int MAX_NAME = 60;

    public GameCollection {
        Objects.requireNonNull(id, "id");
        name = cleanName(name);
        kind = kind == null ? Kind.MANUAL : kind;
        icon = icon != null && ICONS.contains(icon) ? icon : (kind == Kind.SMART ? "filter" : ICONS.getFirst());
        color = color != null && color.matches("#[0-9a-fA-F]{6}") ? color.toLowerCase(Locale.ROOT) : COLORS.getFirst();
        rules = rules == null ? "" : rules;
        members = kind == Kind.SMART || members == null ? List.of() : List.copyOf(new LinkedHashSet<>(members));
    }

    public boolean smart() { return kind == Kind.SMART; }

    /** Trimmed, single line, at most {@value #MAX_NAME} characters; blank becomes "?" (the UI never offers a blank name). */
    static String cleanName(String raw) {
        String s = raw == null ? "" : raw.replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
        if (s.length() > MAX_NAME) s = s.substring(0, MAX_NAME).strip();
        return s.isEmpty() ? "?" : s;
    }

    GameCollection withName(String value) { return new GameCollection(id, value, kind, icon, color, position, pinned, rules, created, members); }
    GameCollection withStyle(String newIcon, String newColor) { return new GameCollection(id, name, kind, newIcon, newColor, position, pinned, rules, created, members); }
    GameCollection withPosition(int value) { return new GameCollection(id, name, kind, icon, color, value, pinned, rules, created, members); }
    GameCollection withPinned(boolean value) { return new GameCollection(id, name, kind, icon, color, position, value, rules, created, members); }
    GameCollection withRules(String value) { return new GameCollection(id, name, kind, icon, color, position, pinned, value, created, members); }
    GameCollection withMembers(List<String> value) { return new GameCollection(id, name, kind, icon, color, position, pinned, rules, created, value); }
}
