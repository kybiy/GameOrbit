package br.com.gameorbit;

import br.com.gameorbit.service.i18n.LanguagePreference;
import br.com.gameorbit.service.i18n.LocalizationService;
import br.com.gameorbit.storage.StorageInsights;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Singular and plural texts ("há 1 dia", not "há 1 dias") in pt-BR and en-US. */
final class PluralFormattingTest {
    private static final LocalizationService PT = new LocalizationService(LanguagePreference.PT_BR);
    private static final LocalizationService EN = new LocalizationService(LanguagePreference.EN_US);
    private static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");
    private static final Game GAME = new Game("steam:1", "Game", "Steam", "D:\\G", "", "", true, "", 3600, false);

    private static StorageInsights.Insight lastPlayed(ZonedDateTime end, ZonedDateTime now) {
        long e = end.toEpochSecond();
        return StorageInsights.of(GAME, List.of(new Session("s", GAME.id(), e - 600, e, 600)), now.toInstant(), ZONE);
    }

    @Test
    void storageLastSessionSaysTodayOneDayAndManyDays() {
        ZonedDateTime now = ZonedDateTime.of(2026, 12, 4, 10, 0, 0, 0, ZONE);
        var today = lastPlayed(now.minusHours(2), now);
        var one = lastPlayed(now.minusDays(1), now);
        var two = lastPlayed(now.minusDays(2), now);
        var thirty = lastPlayed(now.minusDays(30), now);

        assertEquals("Última sessão hoje", StorageView.playedText(PT, today));
        assertEquals("Last played today", StorageView.playedText(EN, today));
        assertTrue(StorageView.playedText(PT, one).endsWith("(há 1 dia)"), StorageView.playedText(PT, one));
        assertTrue(StorageView.playedText(EN, one).endsWith("(1 day ago)"), StorageView.playedText(EN, one));
        assertTrue(StorageView.playedText(PT, two).endsWith("(há 2 dias)"));
        assertTrue(StorageView.playedText(EN, two).endsWith("(2 days ago)"));
        assertTrue(StorageView.playedText(PT, thirty).endsWith("(há 30 dias)"));
        assertTrue(StorageView.playedText(EN, thirty).endsWith("(30 days ago)"));
    }

    @Test
    void daysAreCalendarDaysNotBlocksOf24Hours() {
        ZonedDateTime now = ZonedDateTime.of(2026, 12, 4, 1, 0, 0, 0, ZONE);
        var lastNight = lastPlayed(now.minusHours(3), now); // 22:00 yesterday, only 3 hours ago
        assertEquals(1, lastNight.daysSince(), "yesterday is 1 day ago, not today");
        assertTrue(StorageView.playedText(PT, lastNight).endsWith("(há 1 dia)"));
        var earlyToday = lastPlayed(ZonedDateTime.of(2026, 12, 4, 0, 30, 0, 0, ZONE), now);
        assertEquals(0, earlyToday.daysSince());
    }

    @Test
    void countTextsAgreeWithTheirNumber() {
        assertEquals("1 jogo · 5 GB", PT.plural("storage.count", 1, 1, "5 GB"));
        assertEquals("2 jogos · 5 GB", PT.plural("storage.count", 2, 2, "5 GB"));
        assertEquals("0 jogos · 0 B", PT.plural("storage.count", 0, 0, "0 B"));
        assertEquals("1 game · 5 GB", EN.plural("storage.count", 1, 1, "5 GB"));
        assertEquals("2 games · 5 GB", EN.plural("storage.count", 2, 2, "5 GB"));
        assertEquals("Biblioteca atualizada · 1 detectado", PT.plural("status.updated", 1, 1));
        assertEquals("Biblioteca atualizada · 3 detectados", PT.plural("status.updated", 3, 3));
        assertEquals("Medindo pastas: falta 1", PT.plural("storage.state.measuring", 1, 1));
        assertEquals("Medindo pastas: faltam 4", PT.plural("storage.state.measuring", 4, 4));
        assertTrue(PT.plural("storage.unmeasured", 1, 1).startsWith("1 jogo nesta"));
        assertTrue(EN.plural("storage.unmeasured", 1, 1).startsWith("1 game on this drive has"));
        assertTrue(EN.plural("storage.unmeasured", 2, 2).startsWith("2 games on this drive have"));
        assertEquals("Buscando capas para 1 jogo…", PT.plural("actions.art.fetchingMissing", 1, 1));
        assertEquals("Recovered 1 of 1 missing cover.", EN.plural("actions.art.missingResult", 1, 1, 1));
        assertEquals("0 de 2 capas ausentes recuperadas.", PT.plural("actions.art.missingResult", 2, 0, 2));
        assertEquals("1 backup automático antigo removido (2 MB).", PT.plural("settings.backups.cleaned", 1, 1, "2 MB"));
        assertEquals("Sempre mantidos: 1 backup de migração/recuperação (1 MB) e 2 outros arquivos de banco (3 MB)",
                PT.t("settings.backups.kept", PT.plural("settings.backups.keptCritical", 1, 1, "1 MB"),
                        PT.plural("settings.backups.keptOther", 2, 2, "3 MB")));
        assertEquals("2 old automatic backups removed; 1 could not be removed and was kept.",
                EN.t("settings.backups.cleanedPartial", EN.plural("settings.backups.cleanedPartial.removed", 2, 2),
                        EN.plural("settings.backups.cleanedPartial.failed", 1, 1)));
        assertEquals("Consultas: 1 · resolvidas: 0", PT.t("diag.artwork.summary", 0, 1));
    }

    @Test
    void durationsUseAbbreviationsThatNeedNoPlural() {
        assertEquals("1 min", EN.formatDurationShort(60));
        assertEquals("2 min", EN.formatDurationShort(120));
        assertEquals("1s", EN.formatDurationShort(1));
        assertEquals("1h 01min", EN.formatDurationShort(3660));
        assertEquals("1h 01min 01s", PT.formatDurationClock(3661));
    }
}
