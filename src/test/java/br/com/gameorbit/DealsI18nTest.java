package br.com.gameorbit;

import br.com.gameorbit.deals.DealsFeed;
import br.com.gameorbit.deals.DealsQuery;
import br.com.gameorbit.deals.DealsService;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Keys the Deals page builds from enum values exist in every bundle (the literal scan cannot see them). */
final class DealsI18nTest {
    private static Properties load(String name) throws Exception {
        Properties p = new Properties();
        try (InputStream in = DealsI18nTest.class.getResourceAsStream("/i18n/" + name)) {
            assertNotNull(in, name);
            p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return p;
    }

    @Test
    void everyEnumDerivedKeyIsTranslated() throws Exception {
        List<String> keys = new ArrayList<>();
        for (var v : DealsFeed.Kind.values()) keys.add(DealsView.enumKey("deals.kind", v));
        for (var v : DealsService.Problem.values()) if (v != DealsService.Problem.NONE) keys.add(DealsView.enumKey("deals.problem", v));
        for (var v : DealsQuery.Show.values()) keys.add(DealsView.enumKey("deals.show", v));
        for (var v : DealsQuery.PriceRange.values()) keys.add(DealsView.enumKey("deals.range", v));
        for (var v : DealsQuery.Sort.values()) keys.add(DealsView.enumKey("deals.sort", v));
        List<String> missing = new ArrayList<>();
        for (String bundle : List.of("messages.properties", "messages_en_US.properties", "messages_pt_BR.properties")) {
            Properties p = load(bundle);
            for (String k : keys) if (!p.containsKey(k)) missing.add(bundle + ": " + k);
        }
        assertTrue(missing.isEmpty(), String.join("\n", missing));
    }

    @Test
    void portugueseDistinguishesTheThreeKindsOfFreeGames() throws Exception {
        Properties pt = load("messages_pt_BR.properties");
        Set<String> texts = new HashSet<>();
        for (var k : List.of(DealsFeed.Kind.FREE_TO_KEEP, DealsFeed.Kind.TEMPORARY_FREE_TRIAL, DealsFeed.Kind.FREE_TO_PLAY)) {
            texts.add(pt.getProperty(DealsView.enumKey("deals.kind", k)));
        }
        assertEquals(3, texts.size(), "giveaway, trial and free-to-play must read differently");
    }
}
