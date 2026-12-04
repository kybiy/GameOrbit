package br.com.gameorbit.storage;

import br.com.gameorbit.Game;
import br.com.gameorbit.Session;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Collection;

/**
 * Informational hints for the Storage page. Nothing here deletes, uninstalls or moves anything.
 *
 * <p>"Last played" comes only from recorded sessions. A game without sessions is
 * {@link LastPlay#NEVER} when it has no recorded time either, and {@link LastPlay#UNKNOWN} when it has
 * hours without dates (imported or recorded before session history existed): such a game is never
 * called "not played for N days". There is deliberately no "large and little played" hint: GameOrbit
 * does not know the play history from before it was installed, so missing hours are never evidence
 * that a game is rarely played.
 */
public final class StorageInsights {
    private StorageInsights() {}

    public enum LastPlay { NEVER, UNKNOWN, KNOWN }

    public record Insight(LastPlay lastPlay, Instant lastPlayed, long daysSince, boolean unplayed30,
                          boolean unplayed90) {
        public boolean any() {
            return unplayed30 || unplayed90;
        }
    }

    public static Insight of(Game game, Collection<Session> history, Instant now) {
        return of(game, history, now, ZoneId.systemDefault());
    }

    /**
     * @param zone days are calendar days in this zone: 0 = today, 1 = yesterday (even if less than
     *             24 hours ago), and so on
     */
    public static Insight of(Game game, Collection<Session> history, Instant now, ZoneId zone) {
        long last = Long.MIN_VALUE;
        if (history != null) for (Session s : history) last = Math.max(last, s.end());
        LastPlay kind;
        Instant lastPlayed = null;
        long days = -1;
        if (last != Long.MIN_VALUE && last > 0) {
            kind = LastPlay.KNOWN;
            lastPlayed = Instant.ofEpochSecond(last);
            days = Math.max(0, ChronoUnit.DAYS.between(LocalDate.ofInstant(lastPlayed, zone), LocalDate.ofInstant(now, zone)));
        } else {
            kind = game.seconds() > 0 ? LastPlay.UNKNOWN : LastPlay.NEVER;
        }
        boolean hints = !holdsUserData(game);
        boolean u90 = hints && kind == LastPlay.KNOWN && days >= 90;
        boolean u30 = hints && kind == LastPlay.KNOWN && days >= 30 && !u90;
        return new Insight(kind, lastPlayed, days, u30, u90);
    }

    /**
     * Folders that mix the game with the player's own data: Minecraft Java's folder ({@code .minecraft} or
     * a CurseForge instance root) holds worlds, mods, resource packs and settings. Such games never get
     * "not played" hints, and the page labels the folder as including user data.
     */
    public static boolean holdsUserData(Game game) {
        return game != null && game.id().equals("xbox:minecraft_java");
    }
}
