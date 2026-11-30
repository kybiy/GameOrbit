package br.com.gameorbit;

import java.time.*;
import java.util.*;

/**
 * Statistics of one {@link StatsPeriod}, computed from the recorded sessions (the SQLite
 * {@code sessions} table as loaded by {@link Library}; the running session is that same record,
 * updated at each checkpoint, so it counts exactly once). It only reads: no total is changed.
 * <ul>
 *   <li>Sessions are clipped to [start of the period, now]: one that began earlier counts only for
 *       its part inside the period, and daily buckets split sessions at local midnight.</li>
 *   <li>Total time is the union of all intervals: simultaneous games count once, the same policy as
 *       the activity calendar ({@link Activity}).</li>
 *   <li>Per game, the union of that game's intervals: simultaneous processes of one game count once.</li>
 *   <li>Full history: per-game values are the accumulated totals, which also hold hours recorded
 *       without detailed sessions (older versions). Those undated hours are added to the total but
 *       never assigned to a day.</li>
 * </ul>
 * Days and months follow the clock's time zone; {@link ZonedDateTime} gives 23/25-hour days on
 * daylight-saving changes.
 */
final class PlayStats {
    /** One chart bar: [from, to) in local time. */
    record Bucket(LocalDateTime start, Instant from, Instant to, long seconds) {}

    /** A game with activity in the period. {@code lastActivity} is epoch seconds, 0 when unknown (no sessions). */
    record GameStat(Game game, long seconds, long lastActivity) {}

    final StatsPeriod period;
    final ZonedDateTime now;
    /** Start of the period, or null for the full history. */
    final Instant from;
    /** Union of the period's intervals plus, for the full history, the undated hours. */
    final long total;
    /** Accumulated hours with no detailed sessions (full history only). */
    final long undated;
    /** Games played in the period, most played first. */
    final List<GameStat> games;
    final int sessions;
    final long longestSession;
    /** Hourly blocks for today, one bar per day otherwise (the last 7 days for the full history). */
    final List<Bucket> buckets;
    /** Union of every session, for the full-history charts (months, calendar). */
    final Activity activity;
    /** Platform → seconds of its games in the period. */
    final Map<String, Long> platforms;

    private PlayStats(StatsPeriod period, ZonedDateTime now, Instant from, long total, long undated, List<GameStat> games,
                      int sessions, long longestSession, List<Bucket> buckets, Activity activity, Map<String, Long> platforms) {
        this.period = period;
        this.now = now;
        this.from = from;
        this.total = total;
        this.undated = undated;
        this.games = games;
        this.sessions = sessions;
        this.longestSession = longestSession;
        this.buckets = buckets;
        this.activity = activity;
        this.platforms = platforms;
    }

    static PlayStats compute(StatsPeriod period, List<Session> history, List<Game> catalog, ZonedDateTime now) {
        ZoneId zone = now.getZone();
        LocalDate today = now.toLocalDate();
        LocalDate firstDay = period.firstDay(today);
        Instant to = now.toInstant();
        Instant from = firstDay == null ? null : firstDay.atStartOfDay(zone).toInstant();
        long fromSec = from == null ? Long.MIN_VALUE : from.getEpochSecond();
        long toSec = to.getEpochSecond();

        Map<String, Game> byId = new HashMap<>();
        for (Game g : catalog) byId.put(g.id(), g);
        Map<String, List<Session>> perGame = new HashMap<>();
        Map<String, Long> recorded = new HashMap<>();
        Map<String, Long> last = new HashMap<>();
        List<Session> inPeriod = new ArrayList<>();
        int count = 0;
        long longest = 0;
        for (Session s : history) {
            if (!byId.containsKey(s.gameId()) || s.end() <= s.start()) continue;
            recorded.merge(s.gameId(), s.seconds(), Long::sum);
            long a = Math.max(s.start(), fromSec), b = Math.min(s.end(), toSec);
            if (b <= a) continue;
            inPeriod.add(s);
            perGame.computeIfAbsent(s.gameId(), k -> new ArrayList<>()).add(s);
            count++;
            longest = Math.max(longest, b - a);
            last.merge(s.gameId(), b, Math::max);
        }

        Activity union = new Activity(inPeriod, true);
        Instant start = from == null ? Instant.EPOCH : from;
        long dated = clipped(union, start, to, to);

        long undated = 0;
        List<GameStat> games = new ArrayList<>();
        for (Game g : catalog) {
            long seconds;
            if (period == StatsPeriod.ALL_TIME) {
                seconds = g.seconds();
                undated += Math.max(0, g.seconds() - recorded.getOrDefault(g.id(), 0L));
            } else {
                List<Session> own = perGame.get(g.id());
                seconds = own == null ? 0 : clipped(new Activity(own, true), start, to, to);
            }
            if (seconds > 0) games.add(new GameStat(g, seconds, last.getOrDefault(g.id(), 0L)));
        }
        games.sort(Comparator.comparingLong(GameStat::seconds).reversed()
                .thenComparing(s -> s.game().name(), String.CASE_INSENSITIVE_ORDER));

        Map<String, Long> platforms = new TreeMap<>();
        for (GameStat s : games) platforms.merge(s.game().platform(), s.seconds(), Long::sum);

        List<Bucket> buckets = new ArrayList<>();
        if (period == StatsPeriod.TODAY) {
            for (int h = 0; h < 24; h += 3) {
                LocalDateTime a = today.atTime(h, 0);
                Instant ia = a.atZone(zone).toInstant();
                Instant ib = h + 3 < 24 ? today.atTime(h + 3, 0).atZone(zone).toInstant() : today.plusDays(1).atStartOfDay(zone).toInstant();
                buckets.add(new Bucket(a, ia, ib, clipped(union, ia, ib, to)));
            }
        } else {
            LocalDate first = firstDay == null ? today.minusDays(6) : firstDay;
            for (LocalDate d = first; !d.isAfter(today); d = d.plusDays(1)) {
                Instant ia = d.atStartOfDay(zone).toInstant(), ib = d.plusDays(1).atStartOfDay(zone).toInstant();
                buckets.add(new Bucket(d.atStartOfDay(), ia, ib, clipped(union, ia, ib, to)));
            }
        }
        return new PlayStats(period, now, from, dated + undated, undated, List.copyOf(games), count, longest,
                List.copyOf(buckets), union, Collections.unmodifiableMap(platforms));
    }

    /** Seconds of activity in [a, min(b, now)). */
    private static long clipped(Activity activity, Instant a, Instant b, Instant now) {
        Instant end = b.isAfter(now) ? now : b;
        return end.isAfter(a) ? activity.between(a, end) : 0;
    }

    /** Seconds of the full history between two local dates, for the monthly chart and the calendar. */
    long between(LocalDate a, LocalDate b) {
        ZoneId zone = now.getZone();
        return clipped(activity, a.atStartOfDay(zone).toInstant(), b.atStartOfDay(zone).toInstant(), now.toInstant());
    }

    boolean empty() {
        return games.isEmpty() && total == 0;
    }
}
