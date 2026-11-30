package br.com.gameorbit;

import br.com.gameorbit.service.i18n.LanguagePreference;
import br.com.gameorbit.service.i18n.LocalizationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Period statistics computed from sessions: clipping, midnight, overlaps, DST, legacy hours. */
final class PlayStatsTest {
    private static final ZoneId SAO_PAULO = ZoneId.of("America/Sao_Paulo");
    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final ZonedDateTime NOW = ZonedDateTime.of(2026, 11, 30, 15, 0, 0, 0, SAO_PAULO);

    @TempDir Path dir;
    private int ids;

    private static Game game(String id, long seconds) {
        return new Game(id, id.toUpperCase(Locale.ROOT), "Steam", "", "", "", true, "", seconds, false);
    }

    private Session session(String game, ZonedDateTime start, long minutes) {
        long a = start.toEpochSecond();
        return new Session("s" + (ids++), game, a, a + minutes * 60, minutes * 60);
    }

    private static ZonedDateTime at(int month, int day, int hour, int minute) {
        return ZonedDateTime.of(2026, month, day, hour, minute, 0, 0, SAO_PAULO);
    }

    private static long minutes(long seconds) {
        return seconds / 60;
    }

    @Test
    void allSixPeriodsUseLocalCalendarDays() {
        List<Session> s = List.of(
                session("a", at(11, 30, 10, 0), 60),   // today
                session("a", at(11, 29, 20, 0), 30),   // yesterday
                session("b", at(11, 27, 9, 0), 20),    // 3 days ago (outside "last 3 days")
                session("b", at(11, 20, 9, 0), 40),    // 10 days ago
                session("c", at(11, 5, 9, 0), 50),     // this month
                session("c", at(10, 10, 9, 0), 70));   // last month
        List<Game> games = List.of(game("a", 90 * 60), game("b", 60 * 60), game("c", 120 * 60));
        Map<StatsPeriod, Long> expected = Map.of(
                StatsPeriod.TODAY, 60L, StatsPeriod.LAST_3_DAYS, 90L, StatsPeriod.LAST_7_DAYS, 110L,
                StatsPeriod.LAST_14_DAYS, 150L, StatsPeriod.THIS_MONTH, 200L, StatsPeriod.ALL_TIME, 270L);
        Map<StatsPeriod, Integer> bars = Map.of(
                StatsPeriod.TODAY, 8, StatsPeriod.LAST_3_DAYS, 3, StatsPeriod.LAST_7_DAYS, 7,
                StatsPeriod.LAST_14_DAYS, 14, StatsPeriod.THIS_MONTH, 30, StatsPeriod.ALL_TIME, 7);
        for (StatsPeriod p : StatsPeriod.values()) {
            PlayStats stats = PlayStats.compute(p, s, games, NOW);
            assertEquals(expected.get(p), minutes(stats.total), p.name());
            assertEquals(bars.get(p), stats.buckets.size(), p.name());
            if (p != StatsPeriod.ALL_TIME)
                assertEquals(stats.total, stats.buckets.stream().mapToLong(PlayStats.Bucket::seconds).sum(), "bars add up to the total: " + p);
        }
        assertEquals(LocalDate.of(2026, 11, 28), StatsPeriod.LAST_3_DAYS.firstDay(NOW.toLocalDate()));
        assertEquals(LocalDate.of(2026, 11, 24), StatsPeriod.LAST_7_DAYS.firstDay(NOW.toLocalDate()));
        assertEquals(LocalDate.of(2026, 11, 17), StatsPeriod.LAST_14_DAYS.firstDay(NOW.toLocalDate()));
        assertEquals(LocalDate.of(2026, 11, 1), StatsPeriod.THIS_MONTH.firstDay(NOW.toLocalDate()));
        assertEquals(NOW.toLocalDate(), StatsPeriod.TODAY.firstDay(NOW.toLocalDate()));
        assertNull(StatsPeriod.ALL_TIME.firstDay(NOW.toLocalDate()));
        assertEquals(at(11, 30, 0, 0).toInstant(), PlayStats.compute(StatsPeriod.TODAY, s, games, NOW).from,
                "today starts at local midnight");
    }

    @Test
    void sessionsAcrossMidnightAreSplitPerDay() {
        List<Session> s = List.of(session("a", at(11, 29, 23, 0), 120));
        List<Game> games = List.of(game("a", 120 * 60));
        PlayStats today = PlayStats.compute(StatsPeriod.TODAY, s, games, NOW);
        assertEquals(60, minutes(today.total), "only the part after midnight belongs to today");
        assertEquals(60, minutes(today.buckets.getFirst().seconds()), "00h–03h block");
        PlayStats week = PlayStats.compute(StatsPeriod.LAST_7_DAYS, s, games, NOW);
        assertEquals(60, minutes(week.buckets.get(5).seconds()), "Nov 29");
        assertEquals(60, minutes(week.buckets.get(6).seconds()), "Nov 30");
        assertEquals(120, minutes(week.total));
        assertEquals(1, week.sessions);
    }

    @Test
    void sessionsStartedBeforeThePeriodCountOnlyTheirPartInside() {
        List<Session> s = List.of(session("a", at(11, 27, 22, 0), 180)); // until Nov 28 01:00
        List<Game> games = List.of(game("a", 180 * 60));
        PlayStats three = PlayStats.compute(StatsPeriod.LAST_3_DAYS, s, games, NOW);
        assertEquals(60, minutes(three.total));
        assertEquals(60, minutes(three.games.getFirst().seconds()));
        assertEquals(60, minutes(three.longestSession), "the longest session is measured inside the period");
        assertEquals(180, minutes(PlayStats.compute(StatsPeriod.LAST_7_DAYS, s, games, NOW).total));
    }

    @Test
    void simultaneousGamesAndProcessesCountOnce() {
        List<Session> s = List.of(
                session("a", at(11, 30, 10, 0), 120),   // A 10:00–12:00
                session("b", at(11, 30, 11, 0), 120),   // B 11:00–13:00 (another game at the same time)
                session("c", at(11, 30, 8, 0), 60),     // C 08:00–09:00
                session("c", at(11, 30, 8, 30), 60));   // C 08:30–09:30 (second process of the same game)
        List<Game> games = List.of(game("a", 7200), game("b", 7200), game("c", 7200));
        PlayStats stats = PlayStats.compute(StatsPeriod.TODAY, s, games, NOW);
        assertEquals(180 + 90, minutes(stats.total), "union: 10–13 and 8–9:30");
        Map<String, Long> per = new HashMap<>();
        stats.games.forEach(g -> per.put(g.game().id(), minutes(g.seconds())));
        assertEquals(Map.of("a", 120L, "b", 120L, "c", 90L), per, "per game, its own overlapping sessions count once");
        assertEquals(4, stats.sessions);
        assertEquals(Map.of("Steam", (120L + 120 + 90) * 60), stats.platforms);
    }

    @Test
    void theRunningSessionCountsOnceFromTheLibrary() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        lib.add(game("a", 0));
        long start = at(11, 30, 14, 0).toEpochSecond();
        lib.checkpoint(new Session("live", "a", start, start + 1200, 1200), 1200);
        lib.checkpoint(new Session("live", "a", start, start + 1800, 1800), 600); // same session, later checkpoint
        PlayStats stats = PlayStats.compute(StatsPeriod.TODAY, lib.history(null), lib.snapshot(), NOW);
        assertEquals(30, minutes(stats.total));
        assertEquals(1, stats.sessions);
        assertEquals(start + 1800, stats.games.getFirst().lastActivity());
        assertEquals(1800, lib.get("a").seconds(), "the accumulated total is not touched");
        // A checkpoint slightly ahead of the clock is clipped to now.
        PlayStats early = PlayStats.compute(StatsPeriod.TODAY, lib.history(null), lib.snapshot(), at(11, 30, 14, 10));
        assertEquals(10, minutes(early.total));
    }

    @Test
    void monthAndYearChanges() {
        ZonedDateTime now = ZonedDateTime.of(2027, 1, 2, 10, 0, 0, 0, SAO_PAULO);
        ZonedDateTime newYearsEve = ZonedDateTime.of(2026, 12, 31, 23, 30, 0, 0, SAO_PAULO);
        List<Session> s = List.of(session("a", newYearsEve, 60));      // 23:30 → 00:30 on Jan 1
        List<Game> games = List.of(game("a", 3600));
        assertEquals(30, minutes(PlayStats.compute(StatsPeriod.THIS_MONTH, s, games, now).total), "January only");
        PlayStats three = PlayStats.compute(StatsPeriod.LAST_3_DAYS, s, games, now);
        assertEquals(60, minutes(three.total));
        assertEquals(List.of(LocalDate.of(2026, 12, 31), LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 2)),
                three.buckets.stream().map(b -> b.start().toLocalDate()).toList());
        assertEquals(List.of(30L, 30L, 0L), three.buckets.stream().map(b -> minutes(b.seconds())).toList());
        assertEquals(2, PlayStats.compute(StatsPeriod.THIS_MONTH, s, games, now).buckets.size());
        assertEquals(0, PlayStats.compute(StatsPeriod.TODAY, s, games, now).total);
    }

    @Test
    void daylightSavingAndTimeZoneChanges() {
        // Berlin, 2026-03-29: 02:00 → 03:00 (23-hour day). 01:00–04:00 local is two real hours.
        ZonedDateTime spring = ZonedDateTime.of(2026, 3, 29, 12, 0, 0, 0, BERLIN);
        long a = ZonedDateTime.of(2026, 3, 29, 1, 0, 0, 0, BERLIN).toEpochSecond();
        long b = ZonedDateTime.of(2026, 3, 29, 4, 0, 0, 0, BERLIN).toEpochSecond();
        List<Session> s = List.of(new Session("x", "a", a, b, b - a));
        List<Game> games = List.of(game("a", b - a));
        PlayStats today = PlayStats.compute(StatsPeriod.TODAY, s, games, spring);
        assertEquals(120, minutes(today.total));
        assertEquals(60, minutes(today.buckets.get(0).seconds()), "00h–03h block lasts two real hours");
        assertEquals(60, minutes(today.buckets.get(1).seconds()));
        PlayStats week = PlayStats.compute(StatsPeriod.LAST_7_DAYS, s, games, spring);
        PlayStats.Bucket day = week.buckets.getLast();
        assertEquals(23 * 3600, day.to().getEpochSecond() - day.from().getEpochSecond());

        // 2026-10-25: 03:00 → 02:00 (25-hour day). 01:30 CEST → 03:30 CET is three real hours.
        ZonedDateTime autumn = ZonedDateTime.of(2026, 10, 25, 12, 0, 0, 0, BERLIN);
        long c = ZonedDateTime.of(2026, 10, 25, 1, 30, 0, 0, BERLIN).toEpochSecond();
        long d = ZonedDateTime.of(2026, 10, 25, 3, 30, 0, 0, BERLIN).toEpochSecond();
        PlayStats fall = PlayStats.compute(StatsPeriod.TODAY, List.of(new Session("y", "a", c, d, d - c)), games, autumn);
        assertEquals(180, minutes(fall.total));
        assertEquals(180, minutes(fall.buckets.stream().mapToLong(PlayStats.Bucket::seconds).sum()));

        // The same instant seen from another zone moves day boundaries, never the total.
        List<Session> early = List.of(session("a", at(11, 30, 1, 0), 60));   // 13:00 on Nov 30 in Tokyo
        ZonedDateTime tokyo = NOW.withZoneSameInstant(ZoneId.of("Asia/Tokyo")); // already Dec 1 there
        assertEquals(60, minutes(PlayStats.compute(StatsPeriod.TODAY, early, games, NOW).total));
        assertEquals(0, PlayStats.compute(StatsPeriod.TODAY, early, games, tokyo).total);
        List<Session> late = early;
        assertEquals(PlayStats.compute(StatsPeriod.LAST_7_DAYS, late, games, NOW).total,
                PlayStats.compute(StatsPeriod.LAST_7_DAYS, late, games, tokyo).total);
    }

    @Test
    void emptyPeriodsShowZero() {
        List<Game> games = List.of(game("a", 3600));
        List<Session> old = List.of(session("a", at(10, 1, 9, 0), 60));
        for (StatsPeriod p : StatsPeriod.values()) {
            PlayStats stats = PlayStats.compute(p, p == StatsPeriod.ALL_TIME ? List.of() : old, p == StatsPeriod.ALL_TIME ? List.of() : games, NOW);
            assertTrue(stats.empty(), p.name());
            assertEquals(0, stats.total);
            assertEquals(0, stats.sessions);
            assertEquals(0, stats.longestSession);
            assertTrue(stats.platforms.isEmpty());
            assertTrue(stats.buckets.stream().allMatch(b -> b.seconds() == 0));
        }
    }

    @Test
    void legacyHoursWithoutSessionsStayInTheFullHistoryOnly() {
        Game legacy = game("legacy", 10 * 3600);          // imported total, no sessions
        Game mixed = game("mixed", 90 * 60);              // 60 min of sessions + 30 undated minutes
        List<Session> s = List.of(session("mixed", at(11, 30, 9, 0), 60));
        List<Game> games = List.of(legacy, mixed);

        PlayStats all = PlayStats.compute(StatsPeriod.ALL_TIME, s, games, NOW);
        assertEquals(10 * 60 + 30, minutes(all.undated));
        assertEquals(60 + 10 * 60 + 30, minutes(all.total));
        assertEquals(List.of("legacy", "mixed"), all.games.stream().map(g -> g.game().id()).toList());
        assertEquals(10 * 3600, all.games.getFirst().seconds(), "full history shows the accumulated totals");
        assertEquals(0, all.games.getFirst().lastActivity(), "no date is invented for undated hours");
        assertEquals(60, minutes(all.buckets.stream().mapToLong(PlayStats.Bucket::seconds).sum()), "undated hours never reach a day");

        PlayStats week = PlayStats.compute(StatsPeriod.LAST_7_DAYS, s, games, NOW);
        assertEquals(60, minutes(week.total));
        assertEquals(0, week.undated);
        assertEquals(List.of("mixed"), week.games.stream().map(g -> g.game().id()).toList());
        assertEquals(10 * 3600, legacy.seconds());
        assertEquals(90 * 60, mixed.seconds());
    }

    @Test
    void rankingIsSortedByTimeInThePeriodAndSkipsIdleGames() {
        List<Session> s = List.of(
                session("small", at(11, 30, 8, 0), 10),
                session("big", at(11, 30, 9, 0), 50),
                session("tie-b", at(11, 30, 11, 0), 20),
                session("tie-a", at(11, 30, 12, 0), 20),
                session("old", at(11, 1, 12, 0), 500));
        List<Game> games = List.of(game("small", 600), game("big", 3000), game("tie-b", 1200), game("tie-a", 1200),
                game("old", 30000), game("never", 0));
        PlayStats today = PlayStats.compute(StatsPeriod.TODAY, s, games, NOW);
        assertEquals(List.of("big", "tie-a", "tie-b", "small"), today.games.stream().map(g -> g.game().id()).toList());
        PlayStats all = PlayStats.compute(StatsPeriod.ALL_TIME, s, games, NOW);
        assertEquals("old", all.games.getFirst().game().id());
        assertFalse(all.games.stream().anyMatch(g -> g.game().id().equals("never")));
        List<Session> ghost = new ArrayList<>(s);
        ghost.add(session("removed-game", at(11, 30, 13, 0), 30));
        assertEquals(today.total, PlayStats.compute(StatsPeriod.TODAY, ghost, games, NOW).total,
                "sessions of games no longer in the library are ignored");
    }

    @Test
    void largeHistoriesAreComputedQuickly() {
        Random random = new Random(42);
        List<Game> games = new ArrayList<>();
        for (int i = 0; i < 400; i++) games.add(game("g" + i, 0));
        List<Session> s = new ArrayList<>();
        long base = NOW.minusDays(1000).toEpochSecond();
        for (int i = 0; i < 40_000; i++) {
            long start = base + (long) i * 2100 + random.nextInt(600);
            s.add(new Session("p" + i, "g" + random.nextInt(400), start, start + 1800, 1800));
        }
        PlayStats.compute(StatsPeriod.ALL_TIME, s, games, NOW); // warm-up
        long t0 = System.nanoTime();
        for (StatsPeriod p : StatsPeriod.values()) PlayStats.compute(p, s, games, NOW);
        long millis = (System.nanoTime() - t0) / 1_000_000;
        assertTrue(millis < 1500, "six periods over 40 000 sessions took " + millis + " ms");
    }

    @Test
    void periodCodesLabelsAndFallback() {
        assertEquals(StatsPeriod.ALL_TIME, StatsPeriod.fromCode(null));
        assertEquals(StatsPeriod.ALL_TIME, StatsPeriod.fromCode("bogus"));
        for (StatsPeriod p : StatsPeriod.values()) assertEquals(p, StatsPeriod.fromCode(p.code));
        Map<LanguagePreference, List<String>> expected = Map.of(
                LanguagePreference.PT_BR, List.of("Hoje", "Últimos 3 dias", "Últimos 7 dias", "Últimos 14 dias", "Este mês", "Todo o período"),
                LanguagePreference.EN_US, List.of("Today", "Last 3 days", "Last 7 days", "Last 14 days", "This month", "All time"));
        expected.forEach((lang, labels) -> {
            var i18n = new LocalizationService(lang);
            assertEquals(labels, Arrays.stream(StatsPeriod.values()).map(p -> i18n.t(p.labelKey())).toList());
        });
    }
}
