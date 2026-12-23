package br.com.gameorbit;

import br.com.gameorbit.ui.TitleNormalizer;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Beta 6 title matching for artwork: spelling variants and store editions match, other games still do not. */
final class TitleMatchingTest {
    @Test void spellingVariantsOfTheSameTitleMatch() {
        assertEquals(TitleNormalizer.canonical("FINAL FANTASY VII"), TitleNormalizer.canonical("Final Fantasy 7"));
        assertTrue(TitleNormalizer.isAcceptableMatch("Ratchet & Clank", "Ratchet and Clank"));
        assertTrue(TitleNormalizer.isAcceptableMatch("The Witcher 3: Wild Hunt", "Witcher 3 Wild Hunt"));
        assertTrue(TitleNormalizer.isAcceptableMatch("Grand Theft Auto V", "Grand Theft Auto 5"));
        assertTrue(TitleNormalizer.isAcceptableMatch("Pokémon Legends", "Pokemon Legends"));
    }

    @Test void storeEditionsMatchTheBaseGameForArtwork() {
        assertTrue(TitleNormalizer.isAcceptableMatch("The Witcher 3: Wild Hunt - Game of the Year Edition", "The Witcher 3: Wild Hunt"));
        assertTrue(TitleNormalizer.isAcceptableMatch("The Elder Scrolls V: Skyrim Special Edition", "The Elder Scrolls V: Skyrim"));
        assertTrue(TitleNormalizer.isAcceptableMatch("Cyberpunk 2077", "Cyberpunk 2077 Ultimate Edition"));
        assertTrue(TitleNormalizer.isAcceptableMatch("Forza Horizon 4 - PC", "Forza Horizon 4"));
        // An exact title still ranks above an edition match.
        assertTrue(TitleNormalizer.scoreMatch("Cyberpunk 2077", "Cyberpunk 2077") > TitleNormalizer.scoreMatch("Cyberpunk 2077", "Cyberpunk 2077 Ultimate Edition"));
    }

    @Test void differentGamesAndAddOnsAreStillRejected() {
        assertFalse(TitleNormalizer.isAcceptableMatch("Mega Man X", "Mega Man 10"), "X is not read as a numeral");
        assertFalse(TitleNormalizer.isAcceptableMatch("Hades", "Hades II"));
        assertFalse(TitleNormalizer.isAcceptableMatch("Hades", "Hades Original Soundtrack"));
        assertFalse(TitleNormalizer.isAcceptableMatch("Cyberpunk 2077", "Cyberpunk 2077 Deluxe Edition Upgrade"));
        assertFalse(TitleNormalizer.isAcceptableMatch("Minecraft: Java Edition", "Minecraft Dungeons Ultimate Edition"));
        assertFalse(TitleNormalizer.isAcceptableMatch("Elden Ring", "Elden Ring Nightreign"));
    }

    @Test void queriesUseTheEditedNameFirstAndFallBackToTheBaseTitle() {
        Game g = new Game("local:x", "HK_GOTY", "Local", "", "", "", true, "", 0, false);
        List<String> q = TitleNormalizer.searchQueries(g, "Hollow Knight");
        assertEquals("Hollow Knight", q.getFirst());
        assertTrue(q.contains("HK_GOTY"), "the detected name is still searched");
        List<String> edition = TitleNormalizer.searchQueries("steam:1", "Sleeping Dogs: Definitive Edition");
        assertEquals(List.of("Sleeping Dogs: Definitive Edition", "Sleeping Dogs"), edition);
        assertEquals(List.of("Celeste"), TitleNormalizer.searchQueries("steam:2", "Celeste"));
    }
}
