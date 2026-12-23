package br.com.gameorbit;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.function.Function;

/**
 * Rules of a smart collection (Beta 6) and their evaluation. Pure: the caller passes the library's games,
 * sessions and installation state, so evaluation never queries the database and never polls.
 *
 * <p>Stored text format ({@code collection.rules}), one item per line, values URL-encoded:
 * <pre>
 * v1
 * match=all|any
 * sort=name|playtime|period|last|added
 * period=7|30|month          (window of "period" sorting and periodHours rules)
 * limit=0..500               (0 = no limit)
 * rule=field|op|value        (any number)
 * </pre>
 * Unknown lines and unknown fields are ignored (a newer GameOrbit may write more), so an older version
 * still shows a collection with the rules it understands.
 */
public record SmartRules(boolean matchAll, List<Rule> rules, Sort sort, String period, int limit) {
    /**
     * {@link Field#PLAYED} is retained solely for backward-compatible parsing and evaluation of previously saved
     * collections; new rules created in the UI use {@link #SELECTABLE_FIELDS} (e.g. {@link Field#HOURS} &gt; 0).
     */
    public enum Field { PLATFORM, INSTALL, FAVORITE, HOURS, PERIOD_HOURS, LAST_PLAYED, PLAYED, ADDED, NAME, GENRE }
    public static final List<Field> SELECTABLE_FIELDS = List.of(
            Field.PLATFORM, Field.INSTALL, Field.FAVORITE, Field.HOURS, Field.PERIOD_HOURS,
            Field.LAST_PLAYED, Field.ADDED, Field.NAME, Field.GENRE);
    public enum Sort { NAME, PLAYTIME, PERIOD, LAST, ADDED }
    public static final int MAX_LIMIT = 500, MAX_RULES = 20;

    /**
     * @param op    platform/install/favorite/played: {@code is} or {@code not}; hours/periodHours: {@code gt} or {@code lt};
     *              lastPlayed: {@code within}, {@code before} (played, but not in the last N days) or {@code never};
     *              added: {@code within}; name/genre: {@code contains} or {@code notContains}
     * @param value platform name, install state code, true/false, hours, days or text
     */
    public record Rule(Field field, String op, String value) {
        public Rule {
            Objects.requireNonNull(field);
            op = op == null ? "" : op;
            value = value == null ? "" : value.strip();
        }
    }

    public SmartRules {
        rules = rules == null ? List.of() : List.copyOf(rules.subList(0, Math.min(rules.size(), MAX_RULES)));
        sort = sort == null ? Sort.NAME : sort;
        period = Set.of("7", "30", "month").contains(period) ? period : "30";
        limit = Math.clamp(limit, 0, MAX_LIMIT);
    }

    public static SmartRules of(boolean all, Sort sort, String period, int limit, Rule... rules) {
        return new SmartRules(all, List.of(rules), sort, period, limit);
    }

    public String encode() {
        StringBuilder b = new StringBuilder("v1\n");
        b.append("match=").append(matchAll ? "all" : "any").append('\n');
        b.append("sort=").append(sort.name().toLowerCase(Locale.ROOT)).append('\n');
        b.append("period=").append(period).append('\n');
        b.append("limit=").append(limit).append('\n');
        for (Rule r : rules)
            b.append("rule=").append(r.field().name().toLowerCase(Locale.ROOT)).append('|').append(enc(r.op())).append('|').append(enc(r.value())).append('\n');
        return b.toString();
    }

    private static final int PARSE_CACHE_MAX = 128;
    private static final Map<String, SmartRules> PARSE_CACHE = new LinkedHashMap<>(32, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, SmartRules> eldest) {
            return size() > PARSE_CACHE_MAX;
        }
    };

    /** Cached version of {@link #parse(String)} for repeated sidebar/library evaluations. */
    public static SmartRules parseCached(String text) {
        String key = text == null ? "" : text;
        synchronized (PARSE_CACHE) {
            SmartRules cached = PARSE_CACHE.get(key);
            if (cached != null) return cached;
        }
        SmartRules parsed = parse(key);
        synchronized (PARSE_CACHE) {
            PARSE_CACHE.putIfAbsent(key, parsed);
            return PARSE_CACHE.get(key);
        }
    }

    /** Never throws: anything unreadable becomes "all games, by name". */
    public static SmartRules parse(String text) {
        boolean all = true;
        Sort sort = Sort.NAME;
        String period = "30";
        int limit = 0;
        List<Rule> rules = new ArrayList<>();
        if (text != null) for (String line : text.split("\\R")) {
            int eq = line.indexOf('=');
            if (eq < 0) continue;
            String key = line.substring(0, eq).strip(), value = line.substring(eq + 1).strip();
            try {
                switch (key) {
                    case "match" -> all = !value.equals("any");
                    case "sort" -> sort = Sort.valueOf(value.toUpperCase(Locale.ROOT));
                    case "period" -> period = value;
                    case "limit" -> limit = Integer.parseInt(value);
                    case "rule" -> {
                        String[] p = value.split("\\|", -1);
                        if (p.length == 3) rules.add(new Rule(Field.valueOf(p[0].toUpperCase(Locale.ROOT)), dec(p[1]), dec(p[2])));
                    }
                    default -> { /* unknown line: ignored (forward compatible) */ }
                }
            } catch (IllegalArgumentException ignored) { /* unknown field, sort or number: skipped */ }
        }
        return new SmartRules(all, rules, sort, period, limit);
    }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
    private static String dec(String s) { return URLDecoder.decode(s, StandardCharsets.UTF_8); }

    /** What a rule evaluation reads; built once per refresh from the in-memory library. */
    public record Context(List<Game> games, List<Session> sessions, Function<Game, InstallState> state,
                          Function<String, Long> added, Function<String, GameMetadata> metadata,
                          Function<Game, String> title, Instant now, ZoneId zone) {}

    /** Precomputed history (last session end and per-window playtime), shared by every smart collection of one refresh. */
    public static final class History {
        private final Context ctx;
        private final Map<String, Long> lastEnd = new HashMap<>();
        private final Set<String> withSessions = new HashSet<>();
        private final Map<String, Map<String, Long>> windows = new HashMap<>();

        public History(Context ctx) {
            this.ctx = ctx;
            for (Session s : ctx.sessions()) {
                lastEnd.merge(s.gameId(), Math.max(s.end(), s.start()), Math::max);
                if (s.seconds() > 0 || s.end() > s.start()) withSessions.add(s.gameId());
            }
        }

        long lastPlayed(String id) { return lastEnd.getOrDefault(id, 0L); }

        boolean played(Game g) { return g.seconds() > 0 || withSessions.contains(g.id()); }

        /** Seconds played inside the window, from session intervals (not from the game's total). */
        long periodSeconds(String id, String period) {
            return windows.computeIfAbsent(period, p -> {
                Instant from = Instant.ofEpochSecond(windowStart(p)), to = ctx.now();
                Map<String, Long> sums = new HashMap<>();
                // Same per-session clipping as the Statistics page (Session.inPeriod).
                for (Session s : ctx.sessions()) {
                    long counted = s.inPeriod(from, to);
                    if (counted > 0) sums.merge(s.gameId(), counted, Long::sum);
                }
                return sums;
            }).getOrDefault(id, 0L);
        }

        long windowStart(String period) {
            if (period.equals("month"))
                return ctx.now().atZone(ctx.zone()).toLocalDate().withDayOfMonth(1).atStartOfDay(ctx.zone()).toEpochSecond();
            return ctx.now().getEpochSecond() - Long.parseLong(period) * 86_400L;
        }
    }

    public List<Game> evaluate(Context ctx) { return evaluate(ctx, new History(ctx)); }

    public List<Game> evaluate(Context ctx, History h) {
        List<Game> out = new ArrayList<>();
        for (Game g : ctx.games()) if (matches(g, ctx, h)) out.add(g);
        Comparator<Game> byName = Comparator.comparing(ctx.title(), String.CASE_INSENSITIVE_ORDER);
        Comparator<Game> order = switch (sort) {
            case PLAYTIME -> Comparator.comparingLong(Game::seconds).reversed();
            case PERIOD -> Comparator.<Game>comparingLong(g -> h.periodSeconds(g.id(), period)).reversed();
            case LAST -> Comparator.<Game>comparingLong(g -> h.lastPlayed(g.id())).reversed();
            case ADDED -> Comparator.<Game>comparingLong(g -> ctx.added().apply(g.id())).reversed();
            case NAME -> byName;
        };
        out.sort(order.thenComparing(byName));
        return limit > 0 && out.size() > limit ? List.copyOf(out.subList(0, limit)) : List.copyOf(out);
    }

    boolean matches(Game g, Context ctx, History h) {
        if (rules.isEmpty()) return true;
        for (Rule r : rules) {
            boolean ok = test(r, g, ctx, h);
            if (matchAll && !ok) return false;
            if (!matchAll && ok) return true;
        }
        return matchAll;
    }

    private boolean test(Rule r, Game g, Context ctx, History h) {
        long now = ctx.now().getEpochSecond();
        boolean negate = r.op().equals("not") || r.op().equals("notContains");
        boolean result = switch (r.field()) {
            case PLATFORM -> g.platform().equals(r.value());
            case INSTALL -> stateCode(ctx.state().apply(g)).equals(r.value());
            case FAVORITE -> g.favorite() == Boolean.parseBoolean(r.value());
            case PLAYED -> h.played(g) == Boolean.parseBoolean(r.value());
            case HOURS -> compare(g.seconds() / 3600.0, r);
            case PERIOD_HOURS -> compare(h.periodSeconds(g.id(), period) / 3600.0, r);
            case LAST_PLAYED -> {
                long last = h.lastPlayed(g.id());
                long days = number(r.value());
                yield switch (r.op()) {
                    case "never" -> !h.played(g);
                    case "before" -> h.played(g) && (last == 0 || last < now - days * 86_400L);
                    default -> last > 0 && last >= now - days * 86_400L; // within
                };
            }
            case ADDED -> {
                long when = ctx.added().apply(g.id());
                yield when > 0 && when >= now - number(r.value()) * 86_400L;
            }
            case NAME -> ctx.title().apply(g).toLowerCase(Locale.ROOT).contains(r.value().toLowerCase(Locale.ROOT))
                    || g.name().toLowerCase(Locale.ROOT).contains(r.value().toLowerCase(Locale.ROOT));
            case GENRE -> {
                String genre = ctx.metadata().apply(g.id()).genre();
                yield !genre.isEmpty() && genre.toLowerCase(Locale.ROOT).contains(r.value().toLowerCase(Locale.ROOT));
            }
        };
        return negate != result;
    }

    private static boolean compare(double actual, Rule r) {
        double limit = Math.max(0, numberDouble(r.value()));
        return r.op().equals("lt") ? actual < limit : actual > limit;
    }

    private static long number(String s) { return Math.max(0, (long) numberDouble(s)); }

    private static double numberDouble(String s) {
        try { return Double.parseDouble(s.replace(',', '.')); } catch (NumberFormatException e) { return 0; }
    }

    public static String stateCode(InstallState s) {
        return switch (s) {
            case INSTALLED -> "installed";
            case UNAVAILABLE -> "unavailable";
            case NOT_INSTALLED -> "notInstalled";
            case UNKNOWN -> "unverified";
        };
    }

    /** Ready-made smart collections offered in the "new smart collection" menu (names come from i18n). */
    public enum Preset {
        RECENT("collections.preset.recent", of(true, Sort.LAST, "30", 0, new Rule(Field.LAST_PLAYED, "within", "14"))),
        LAST_7("collections.preset.last7", of(true, Sort.LAST, "7", 0, new Rule(Field.LAST_PLAYED, "within", "7"))),
        LAST_30("collections.preset.last30", of(true, Sort.LAST, "30", 0, new Rule(Field.LAST_PLAYED, "within", "30"))),
        MOST_PLAYED("collections.preset.mostPlayed", of(true, Sort.PLAYTIME, "30", 20, new Rule(Field.HOURS, "gt", "0"))),
        NEVER_PLAYED("collections.preset.neverPlayed", of(true, Sort.ADDED, "30", 0, new Rule(Field.LAST_PLAYED, "never", ""))),
        NOT_30("collections.preset.notPlayed30", of(true, Sort.LAST, "30", 0, new Rule(Field.LAST_PLAYED, "before", "30"))),
        INSTALLED("collections.preset.installed", of(true, Sort.NAME, "30", 0, new Rule(Field.INSTALL, "is", "installed"))),
        UNINSTALLED_HISTORY("collections.preset.uninstalledHistory", of(true, Sort.PLAYTIME, "30", 0,
                new Rule(Field.INSTALL, "not", "installed"), new Rule(Field.HOURS, "gt", "0"))),
        STEAM("collections.preset.steam", of(true, Sort.NAME, "30", 0, new Rule(Field.PLATFORM, "is", "Steam"))),
        EPIC("collections.preset.epic", of(true, Sort.NAME, "30", 0, new Rule(Field.PLATFORM, "is", "Epic Games"))),
        RIOT("collections.preset.riot", of(true, Sort.NAME, "30", 0, new Rule(Field.PLATFORM, "is", "Riot Games"))),
        XBOX("collections.preset.xbox", of(true, Sort.NAME, "30", 0, new Rule(Field.PLATFORM, "is", "Xbox"))),
        LOCAL("collections.preset.local", of(true, Sort.NAME, "30", 0, new Rule(Field.PLATFORM, "is", "Local")));

        public final String key;
        public final SmartRules rules;
        Preset(String key, SmartRules rules) { this.key = key; this.rules = rules; }
    }
}
