package br.com.gameshelf.ui;

import br.com.gameshelf.Game;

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
