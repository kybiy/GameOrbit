package br.com.gameorbit.deals;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;

/**
 * A validated GameOrbit Deals feed (schema 1.x), reduced to what the Deals page shows.
 *
 * <p>Only official-store prices are kept: keyshop prices in the feed are ignored entirely, so they can
 * never be shown or mixed in. There is no "original price" or "discount" field because the feed has none
 * (GG.deals provides no reference price); nothing here derives one.
 */
public record DealsFeed(String schemaVersion, Instant generatedAt, Instant staleAfter, String region,
                        String currency, boolean publicRedistributionApproved, List<Source> sources,
                        List<PriceDeal> prices, List<Giveaway> giveaways) {

    public DealsFeed {
        Objects.requireNonNull(schemaVersion);
        Objects.requireNonNull(generatedAt);
        sources = List.copyOf(sources);
        prices = List.copyOf(prices);
        giveaways = List.copyOf(giveaways);
    }

    /** True when the producer marked the data as outdated at {@code now} ({@code staleAfter} passed). */
    public boolean expiredAt(Instant now) {
        return staleAfter != null && now.isAfter(staleAfter);
    }

    /** Attribution of a provider (GG.deals, GamerPower); {@code url} is null when it was not a safe https link. */
    public record Source(String id, String name, URI url, String attributionText, String status) {
        public boolean failed() {
            return "ERROR".equals(status) || "SKIPPED".equals(status);
        }
    }

    /**
     * Official retail prices of one catalog game in the feed's currency.
     *
     * @param current       lowest current official price; never null (entries without it are dropped)
     * @param historicalLow lowest official price ever recorded, or null when unknown. Zero is a real value:
     *                      the game was free at an official store at some point, not that it is free now.
     * @param link          the game's GG.deals page, or null when the feed link was missing or unsafe
     */
    public record PriceDeal(String gameId, String title, Long steamAppId, BigDecimal current,
                            BigDecimal historicalLow, URI link, boolean stale, String attribution) {
        public PriceDeal {
            Objects.requireNonNull(gameId);
            Objects.requireNonNull(title);
            Objects.requireNonNull(current);
        }

        /** The current official price is at or below the lowest official price ever recorded. */
        public boolean atHistoricalLow() {
            return historicalLow != null && current.compareTo(historicalLow) <= 0;
        }

        /** The historical low is zero: the game was once free. Says nothing about the current price. */
        public boolean historicalLowWasFree() {
            return historicalLow != null && historicalLow.signum() == 0;
        }
    }

    /** How a temporarily free game can be used. */
    public enum Kind {
        /** Claim it while the offer lasts and keep it. */
        FREE_TO_KEEP,
        /** Playable for free only for a limited time (free weekend, trial). */
        TEMPORARY_FREE_TRIAL,
        /** Permanently free to play. */
        FREE_TO_PLAY,
        /** The source did not make the type clear. */
        UNKNOWN;

        static Kind of(String raw) {
            if (raw == null) return UNKNOWN;
            for (Kind k : values()) if (k.name().equals(raw)) return k;
            return UNKNOWN;
        }
    }

    /**
     * A free-game offer. Dates are local date-times exactly as the source published them; the source does
     * not document a time zone ({@code endsAt == null} = unknown end, never "no end").
     */
    public record Giveaway(String id, String title, Kind kind, String store, List<String> platforms,
                           URI thumbnail, URI link, URI sourcePage, LocalDateTime startsAt,
                           LocalDateTime endsAt, boolean stale, String attribution) {
        public Giveaway {
            Objects.requireNonNull(id);
            Objects.requireNonNull(title);
            Objects.requireNonNull(kind);
            platforms = platforms == null ? List.of() : List.copyOf(platforms);
        }

        /**
         * Ended at {@code now}. The end time has no documented zone; like the Deals service, it is read
         * as UTC (in Brazil this hides an offer up to 3 h before its local-time reading would).
         */
        public boolean expiredAt(Instant now) {
            return endsAt != null && !endsAt.toInstant(ZoneOffset.UTC).isAfter(now);
        }
    }
}
