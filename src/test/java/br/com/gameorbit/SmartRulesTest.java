package br.com.gameorbit;

import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static br.com.gameorbit.SmartRules.*;
import static org.junit.jupiter.api.Assertions.*;

/** Smart-collection rules: parsing, every field, AND/OR, sorting, limits and session-level periods. */
final class SmartRulesTest {
    static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");
    static final Instant NOW = LocalDateTime.of(2026, 12, 14, 12, 0).atZone(ZONE).toInstant();
    static final long DAY = 86_400;

    final Game steamBig = game("steam:1", "Elden Ring", "Steam", 40 * 3600, true);
    final Game steamSmall = game("steam:2", "Portal", "Steam", 2 * 3600, false);
    final Game epicNever = game("epic:1", "Alan Wake", "Epic Games", 0, false);
    final Game riotOld = game("riot:1", "Valorant", "Riot Games", 90 * 3600, false);
    final Game localUninstalled = game("local:1", "Indie", "Local", 12 * 3600, false);
    final List<Game> games = List.of(steamBig, steamSmall, epicNever, riotOld, localUninstalled);
    final long now = NOW.getEpochSecond();
    final List<Session> sessions = List.of(
            new Session("a", "steam:1", now - 2 * DAY, now - 2 * DAY + 7200, 7200),          // 2 h, 2 days ago
            new Session("b", "steam:2", now - 10 * DAY, now - 10 * DAY + 3600, 3600),        // 1 h, 10 days ago
            new Session("c", "riot:1", now - 60 * DAY, now - 60 * DAY + 36000, 36000),       // 10 h, 60 days ago
            new Session("d", "local:1", now - 20 * DAY, now - 20 * DAY + 5 * 3600, 5 * 3600), // 5 h, 20 days ago
            // Crosses the 7-day window start: only the part inside counts.
            new Session("e", "steam:2", now - 7 * DAY - 1800, now - 7 * DAY + 1800, 3600));
    final Map<String, Long> added = Map.of("epic:1", now - 3 * DAY, "steam:1", now - 400 * DAY);
    final Map<String, GameMetadata> meta = Map.of("steam:1", new GameMetadata("steam:1", "", "Action RPG", "", "", "", 0));

    static Game game(String id, String name, String platform, long seconds, boolean fav) {
        return new Game(id, name, platform, "", "", "", true, "", seconds, fav);
    }

    Context ctx() {
        return new Context(games, sessions, g -> g.id().equals("local:1") ? InstallState.NOT_INSTALLED
                : g.id().equals("riot:1") ? InstallState.UNAVAILABLE : InstallState.INSTALLED,
                id -> added.getOrDefault(id, 0L), id -> meta.getOrDefault(id, GameMetadata.empty(id)), Game::name, NOW, ZONE);
    }

    List<String> ids(SmartRules r) { return r.evaluate(ctx()).stream().map(Game::id).toList(); }

    @Test void steamGamesWithMoreThanTenHours() {
        assertEquals(List.of("steam:1"), ids(of(true, Sort.NAME, "30", 0,
                new Rule(Field.PLATFORM, "is", "Steam"), new Rule(Field.HOURS, "gt", "10"))));
    }

    @Test void installedGamesNotPlayedInTheLast30Days() {
        // Never played counts as "not played in the last 30 days" through OR with "never".
        var notRecent = of(false, Sort.NAME, "30", 0, new Rule(Field.LAST_PLAYED, "before", "30"), new Rule(Field.LAST_PLAYED, "never", ""));
        assertEquals(List.of("epic:1", "riot:1"), ids(notRecent));
        var installed = of(true, Sort.NAME, "30", 0, new Rule(Field.INSTALL, "is", "installed"), new Rule(Field.LAST_PLAYED, "before", "30"));
        assertEquals(List.of(), ids(installed), "the only old game is on a missing drive");
    }

    @Test void fiveMostPlayedThisMonthUseSessionsNotTotals() {
        var top = of(true, Sort.PERIOD, "month", 5, new Rule(Field.PERIOD_HOURS, "gt", "0"));
        // Riot has the largest total but no session this month; month started 13 days ago.
        assertEquals(List.of("steam:1", "steam:2"), ids(top));
        var top7 = of(true, Sort.PERIOD, "7", 1, new Rule(Field.PERIOD_HOURS, "gt", "0"));
        assertEquals(List.of("steam:1"), ids(top7), "limit");
        var h = new History(ctx());
        assertEquals(1800, h.periodSeconds("steam:2", "7"), "half of the session crossing the window");
        assertEquals(7200, h.periodSeconds("steam:1", "7"));
    }

    @Test void recentlyAddedNeverPlayed() {
        assertEquals(List.of("epic:1"), ids(of(true, Sort.ADDED, "30", 0,
                new Rule(Field.ADDED, "within", "14"), new Rule(Field.PLAYED, "is", "false"))));
    }

    @Test void orCombinationsNegationNameGenreFavorite() {
        assertEquals(List.of("epic:1", "riot:1"), ids(of(false, Sort.NAME, "30", 0,
                new Rule(Field.PLATFORM, "is", "Epic Games"), new Rule(Field.PLATFORM, "is", "Riot Games"))));
        assertEquals(List.of("epic:1", "local:1", "riot:1"), ids(of(true, Sort.NAME, "30", 0, new Rule(Field.PLATFORM, "not", "Steam"))));
        assertEquals(List.of("steam:2"), ids(of(true, Sort.NAME, "30", 0, new Rule(Field.NAME, "contains", "PORT"))));
        assertEquals(List.of("steam:1"), ids(of(true, Sort.NAME, "30", 0, new Rule(Field.GENRE, "contains", "rpg"))));
        assertEquals(List.of("steam:1"), ids(of(true, Sort.NAME, "30", 0, new Rule(Field.FAVORITE, "is", "true"))));
        assertEquals(List.of("local:1"), ids(of(true, Sort.NAME, "30", 0, new Rule(Field.INSTALL, "is", "notInstalled"))));
        assertEquals(5, ids(of(true, Sort.NAME, "30", 0)).size(), "no rules: every game");
    }

    @Test void sortingByPlaytimeAndLastPlayed() {
        assertEquals(List.of("riot:1", "steam:1", "local:1", "steam:2", "epic:1"), ids(of(true, Sort.PLAYTIME, "30", 0)));
        assertEquals(List.of("steam:1", "steam:2", "local:1", "riot:1", "epic:1"), ids(of(true, Sort.LAST, "30", 0)));
    }

    @Test void encodingRoundTripsAndToleratesGarbage() {
        var r = of(false, Sort.PERIOD, "7", 5, new Rule(Field.NAME, "contains", "a|b=c\nd"), new Rule(Field.HOURS, "lt", "2,5"));
        assertEquals(r, SmartRules.parse(r.encode()));
        var junk = SmartRules.parse("v9\nmatch=any\nrule=unknownField|x|y\nrule=broken\nsort=nonsense\nlimit=abc\nfuture=1\nrule=platform|is|Steam");
        assertFalse(junk.matchAll());
        assertEquals(List.of(new Rule(Field.PLATFORM, "is", "Steam")), junk.rules(), "unknown rules ignored, known ones kept");
        assertEquals(Sort.NAME, junk.sort());
        assertEquals(0, SmartRules.parse(null).limit());
        assertEquals(MAX_LIMIT, of(true, Sort.NAME, "30", 99999).limit());
        assertEquals("30", of(true, Sort.NAME, "1; DROP", 0).period());
        assertEquals(List.of("steam:2"), ids(SmartRules.parse(of(true, Sort.NAME, "30", 0, new Rule(Field.HOURS, "lt", "2,5"), new Rule(Field.PLAYED, "is", "true")).encode())));
    }

    @Test void everyPresetEvaluates() {
        for (Preset p : Preset.values()) assertNotNull(p.rules.evaluate(ctx()), p.name());
        assertEquals(List.of("riot:1", "local:1"), Preset.UNINSTALLED_HISTORY.rules.evaluate(ctx()).stream().map(Game::id).toList());
        assertEquals(List.of("epic:1"), Preset.NEVER_PLAYED.rules.evaluate(ctx()).stream().map(Game::id).toList());
        assertEquals(List.of("steam:1", "steam:2"), Preset.STEAM.rules.evaluate(ctx()).stream().map(Game::id).toList());
        assertEquals(List.of("riot:1", "steam:1", "local:1", "steam:2"), Preset.MOST_PLAYED.rules.evaluate(ctx()).stream().map(Game::id).toList());
    }

    @Test void selectableFieldsExcludePlayedAndLegacyPlayedRuleStillEvaluates() {
        assertFalse(SmartRules.SELECTABLE_FIELDS.contains(Field.PLAYED), "Already played must not be selectable in UI");
        assertEquals(9, SmartRules.SELECTABLE_FIELDS.size());
        for (Preset p : Preset.values()) {
            assertTrue(p.rules.rules().stream().noneMatch(r -> r.field() == Field.PLAYED), p.name() + " should not use legacy PLAYED");
        }
        SmartRules legacyTrue = SmartRules.parse("v1\nmatch=all\nsort=name\nperiod=30\nlimit=0\nrule=played|is|true\n");
        assertEquals(List.of("steam:1", "local:1", "steam:2", "riot:1"), ids(legacyTrue));
        SmartRules legacyFalse = SmartRules.parse("v1\nmatch=all\nsort=name\nperiod=30\nlimit=0\nrule=played|is|false\n");
        assertEquals(List.of("epic:1"), ids(legacyFalse));
        SmartRules legacyNotTrue = SmartRules.parse("v1\nmatch=all\nsort=name\nperiod=30\nlimit=0\nrule=played|not|true\n");
        assertEquals(List.of("epic:1"), ids(legacyNotTrue));
        SmartRules legacyNotFalse = SmartRules.parse("v1\nmatch=all\nsort=name\nperiod=30\nlimit=0\nrule=played|not|false\n");
        assertEquals(List.of("steam:1", "local:1", "steam:2", "riot:1"), ids(legacyNotFalse));
    }
}
