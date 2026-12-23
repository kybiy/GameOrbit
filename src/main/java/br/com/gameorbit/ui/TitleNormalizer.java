package br.com.gameorbit.ui;

import br.com.gameorbit.Game;

import java.text.Normalizer;
import java.util.*;

/**
 * Normalizes game titles across stores/launchers, expands safe known aliases,
 * and scores candidates to prevent spin-off or soundtrack/DLC mismatches.
 */
public final class TitleNormalizer {
    private static final Set<String> REJECT_SUFFIX_TOKENS = Set.of(
            "soundtrack", "ost", "dlc", "artbook", "server", "sdk",
            "pack", "expansion", "upgrade", "bundle", "pass", "season"
    );

    private static final List<String> REJECT_PHRASES = List.of(
            "high resolution pack",
            "enabling in game performance",
            "dedicated server",
            "beta test",
            "soundtrack",
            "original soundtrack",
            "digital artbook"
    );

    private static final Map<String, Set<String>> CONFLICTING_SPINOFFS = Map.of(
            "minecraft", Set.of("dungeons", "legends", "story", "education", "earth")
    );

    private TitleNormalizer() {}

    public static String normalize(String title) {
        if (title == null || title.isBlank()) return "";
        String cleaned = title
                .replace("®", " ")
                .replace("™", " ")
                .replace("©", " ");
        cleaned = Normalizer.normalize(cleaned, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
        cleaned = cleaned.replace('&', ' ')
                .replaceAll("[^\\p{Alnum}]+", " ")
                .toLowerCase(Locale.ROOT)
                .strip()
                .replaceAll("\\s+", " ");
        return cleaned;
    }

    /** Roman numerals II–XVI as numbers ("Final Fantasy VII" = "Final Fantasy 7"). "X" and "I" are left alone (Mega Man X). */
    private static final Map<String, String> ROMAN = Map.ofEntries(
            Map.entry("ii", "2"), Map.entry("iii", "3"), Map.entry("iv", "4"), Map.entry("v", "5"), Map.entry("vi", "6"),
            Map.entry("vii", "7"), Map.entry("viii", "8"), Map.entry("ix", "9"), Map.entry("xi", "11"), Map.entry("xii", "12"),
            Map.entry("xiii", "13"), Map.entry("xiv", "14"), Map.entry("xv", "15"), Map.entry("xvi", "16"));
    /** Store edition words at the end of a title; the base title is the same game for artwork purposes. */
    private static final java.util.regex.Pattern EDITION = java.util.regex.Pattern.compile(
            "\\s+(?:game of the year|goty|deluxe|digital deluxe|definitive|complete|standard|ultimate|gold|anniversary|special|legendary|premium|collector s)"
                    + "(?:\\s+(?:edition|version|cut))?$|\\s+(?:pc|windows 10|for windows|windows)(?:\\s+(?:edition|version))?$");

    /**
     * Beta 6: comparison form of a title — {@link #normalize} plus "&" read as "and", a leading "the" ignored and
     * roman numerals read as numbers. Only used to compare; queries keep the original spelling.
     */
    public static String canonical(String title) {
        String n = normalize(title == null ? "" : title.replace("&", " and "));
        List<String> out = new ArrayList<>();
        for (String t : n.split(" ")) if (!t.isEmpty()) out.add(ROMAN.getOrDefault(t, t));
        if (out.size() > 1 && out.getFirst().equals("the")) out.removeFirst();
        return String.join(" ", out);
    }

    /** The canonical title without a trailing store edition ("Skyrim Special Edition" → "skyrim"). */
    public static String withoutEdition(String canonicalTitle) {
        String s = canonicalTitle, prev;
        do { prev = s; s = EDITION.matcher(s).replaceFirst(""); } while (!s.equals(prev) && !s.isBlank());
        return s.isBlank() ? canonicalTitle : s;
    }

    /** Queries for a game: the name the user gave it first (when different), then the detected name. */
    public static List<String> searchQueries(Game game, String displayName) {
        if (game == null) return List.of();
        LinkedHashSet<String> q = new LinkedHashSet<>();
        if (displayName != null && !displayName.isBlank() && !displayName.equals(game.name())) q.addAll(searchQueries(game.id(), displayName));
        q.addAll(searchQueries(game));
        return List.copyOf(q);
    }

    public static List<String> searchQueries(Game game) {
        if (game == null) return List.of();
        return searchQueries(game.id(), game.name());
    }

    public static List<String> searchQueries(String gameId, String title) {
        LinkedHashSet<String> queries = new LinkedHashSet<>();
        String trimmed = title == null ? "" : title
                .replace("®", "")
                .replace("™", "")
                .replace("©", "")
                .replaceAll("\\s+", " ")
                .strip();
        if (!trimmed.isBlank()) queries.add(trimmed);

        String norm = normalize(title);
        if (norm.equals("2xko") || "riot:lion".equalsIgnoreCase(gameId)) {
            queries.add("2XKO");
            queries.add("Project L");
        }
        if (norm.equals("teamfight tactics") || "riot:teamfighttactics".equalsIgnoreCase(gameId)) {
            queries.add("Teamfight Tactics");
            queries.add("TFT");
        }
        if (norm.equals("grand theft auto v enhanced")) {
            queries.add("Grand Theft Auto V Enhanced");
            queries.add("Grand Theft Auto V");
        }
        if (norm.equals("minecraft java edition") || "xbox:minecraft_java".equalsIgnoreCase(gameId)) {
            queries.add("Minecraft: Java Edition");
            queries.add("Minecraft");
        }
        if (norm.equals("solitaire casual games") || "xbox:microsoft_microsoftsolitairecollection".equalsIgnoreCase(gameId)) {
            queries.add("Microsoft Solitaire Collection");
            queries.add("Solitaire & Casual Games");
        }
        if (norm.endsWith(" demo")) {
            String base = stripTrailingDemo(trimmed);
            if (!base.isBlank()) queries.add(base);
        }
        // Beta 6: a store edition suffix ("Deluxe Edition", "GOTY", "- PC") last, as a fallback search.
        String edition = trimmed.replaceFirst("(?i)\\s*[-–:(]?\\s*(game of the year|goty|deluxe|digital deluxe|definitive|complete|standard|ultimate|gold|anniversary|special|legendary|premium)(\\s+(edition|version|cut))?\\)?\\s*$", "")
                .replaceFirst("(?i)\\s*[-–:(]\\s*(pc|windows 10|for windows)\\)?\\s*$", "").strip();
        if (!edition.isBlank() && !edition.equalsIgnoreCase(trimmed)) queries.add(edition);
        return List.copyOf(queries);
    }

    private static String stripTrailingDemo(String title) {
        return title.replaceFirst("(?i)\\s*[-–:]?\\s*demo$", "").strip();
    }

    public static boolean isAcceptableMatch(String requestedTitle, String candidateTitle) {
        return scoreMatch(requestedTitle, candidateTitle) >= 80;
    }

    public static int scoreMatch(String requestedTitle, String candidateTitle) {
        String req = normalize(requestedTitle);
        String cand = normalize(candidateTitle);
        if (req.isBlank() || cand.isBlank()) return 0;

        for (String bad : REJECT_PHRASES) {
            if (!req.contains(bad) && cand.contains(bad)) return 0;
        }

        List<String> reqTokens = Arrays.asList(req.split(" "));
        List<String> candTokens = Arrays.asList(cand.split(" "));
        Set<String> reqSet = new LinkedHashSet<>(reqTokens);
        Set<String> candSet = new LinkedHashSet<>(candTokens);

        for (String extra : candSet) {
            if (!reqSet.contains(extra) && REJECT_SUFFIX_TOKENS.contains(extra)) return 0;
        }
        for (var entry : CONFLICTING_SPINOFFS.entrySet()) {
            if (reqSet.contains(entry.getKey())) {
                for (String blocked : entry.getValue()) {
                    if (!reqSet.contains(blocked) && candSet.contains(blocked)) return 0;
                }
            }
        }

        if (req.equals(cand)) return 100;

        // Beta 6: same title written differently (& / and, "The", roman numerals) or a store edition of it.
        String reqC = canonical(requestedTitle), candC = canonical(candidateTitle);
        if (reqC.equals(candC)) return 97;
        String reqEd = withoutEdition(reqC), candEd = withoutEdition(candC);
        if (!reqEd.equals(reqC) || !candEd.equals(candC)) {
            if (reqEd.equals(candEd)) return 87;
        }

        // Known safe aliases
        if (req.equals("2xko") && cand.equals("project l")) return 92;
        if (req.equals("teamfight tactics") && cand.equals("tft")) return 90;
        if (req.equals("minecraft java edition") && (cand.equals("minecraft") || cand.equals("minecraft java edition"))) {
            return 94;
        }
        if (req.equals("solitaire casual games") && cand.equals("microsoft solitaire collection")) {
            return 92;
        }

        // Enhanced edition preference
        if (req.equals("grand theft auto v enhanced") && cand.equals("grand theft auto v")) {
            return 85;
        }

        // Demo -> base game fallback only when exact base matches cleanly
        if (req.endsWith(" demo")) {
            String reqBase = normalize(stripTrailingDemo(requestedTitle));
            if (!reqBase.isBlank() && reqBase.equals(cand)) {
                return 88;
            }
        }

        // Strict token Jaccard fallback (must share virtually all meaningful tokens)
        if (reqSet.equals(candSet)) return 96;
        Set<String> intersection = new LinkedHashSet<>(reqSet);
        intersection.retainAll(candSet);
        Set<String> union = new LinkedHashSet<>(reqSet);
        union.addAll(candSet);
        double jaccard = union.isEmpty() ? 0.0 : (double) intersection.size() / union.size();
        if (jaccard >= 0.85 && Math.abs(reqSet.size() - candSet.size()) <= 1) {
            return 82;
        }
        return 0;
    }
}
