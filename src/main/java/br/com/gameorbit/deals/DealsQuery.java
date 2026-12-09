package br.com.gameorbit.deals;

import br.com.gameorbit.deals.DealsFeed.Giveaway;
import br.com.gameorbit.deals.DealsFeed.PriceDeal;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/**
 * Search, filters and sorting of the Deals page, without JavaFX (tested directly).
 *
 * <p>A temporarily free game has an effective price of zero (it costs nothing to get now), so it sorts
 * first by price and appears in every price range that starts at zero. Expired giveaways are never listed.
 */
public final class DealsQuery {
    private DealsQuery() {}

    /** One row of the page. */
    public sealed interface Item permits PriceItem, GiveawayItem {
        String title();

        /** Price to pay now in BRL: the official price, or zero for a free game. */
        BigDecimal effectivePrice();
    }

    public record PriceItem(PriceDeal deal) implements Item {
        @Override public String title() { return deal.title(); }
        @Override public BigDecimal effectivePrice() { return deal.current(); }
    }

    public record GiveawayItem(Giveaway giveaway) implements Item {
        @Override public String title() { return giveaway.title(); }
        @Override public BigDecimal effectivePrice() { return BigDecimal.ZERO; }
    }

    public enum Show { ALL, PRICES, FREE_NOW, HISTORICAL_LOWS }

    public enum Sort { PRICE_ASC, PRICE_DESC, TITLE }

    /** Price ranges in BRL: (above, upTo]; "free" is exactly zero. A price on a limit belongs to the lower range. */
    public enum PriceRange {
        ANY(null, null), FREE(null, "0"), UP_TO_25(null, "25"), FROM_25_TO_50("25", "50"),
        FROM_50_TO_100("50", "100"), FROM_100_TO_200("100", "200"), OVER_200("200", null);

        private final BigDecimal above, upTo;

        PriceRange(String above, String upTo) {
            this.above = above == null ? null : new BigDecimal(above);
            this.upTo = upTo == null ? null : new BigDecimal(upTo);
        }

        public boolean contains(BigDecimal price) {
            return (above == null || price.compareTo(above) > 0) && (upTo == null || price.compareTo(upTo) <= 0);
        }

        /** The range's limits in Brazilian currency, in the order its label shows them ("De %s a %s"). */
        public Object[] labelArguments() {
            List<Object> args = new ArrayList<>(2);
            if (above != null) args.add(brl(above));
            if (upTo != null && upTo.signum() > 0) args.add(brl(upTo));
            return args.toArray();
        }
    }

    public record Criteria(String text, Show show, PriceRange range, Sort sort) {
        public static final Criteria DEFAULT = new Criteria("", Show.ALL, PriceRange.ANY, Sort.PRICE_ASC);

        public Criteria {
            text = text == null ? "" : text;
            show = show == null ? Show.ALL : show;
            range = range == null ? PriceRange.ANY : range;
            sort = sort == null ? Sort.PRICE_ASC : sort;
        }
    }

    /** Giveaways still running at {@code now} (expired ones are removed, unknown end dates are kept). */
    public static List<Giveaway> activeGiveaways(DealsFeed feed, Instant now) {
        return feed.giveaways().stream().filter(g -> !g.expiredAt(now)).toList();
    }

    public static List<Item> apply(DealsFeed feed, Criteria c, Instant now) {
        if (feed == null) return List.of();
        String needle = FeedParser.dedupKey(c.text());
        List<Item> out = new ArrayList<>();
        if (c.show() != Show.FREE_NOW) {
            for (PriceDeal p : feed.prices()) {
                if (c.show() == Show.HISTORICAL_LOWS && !p.atHistoricalLow()) continue;
                out.add(new PriceItem(p));
            }
        }
        if (c.show() == Show.ALL || c.show() == Show.FREE_NOW) {
            for (Giveaway g : activeGiveaways(feed, now)) out.add(new GiveawayItem(g));
        }
        out.removeIf(i -> !c.range().contains(i.effectivePrice())
                || (!needle.isEmpty() && !FeedParser.dedupKey(i.title()).contains(needle)));
        Comparator<Item> byTitle = Comparator.comparing((Item i) -> FeedParser.dedupKey(i.title()))
                .thenComparing(Item::title);
        Comparator<Item> order = switch (c.sort()) {
            case TITLE -> byTitle;
            case PRICE_ASC -> Comparator.comparing(Item::effectivePrice).thenComparing(byTitle);
            case PRICE_DESC -> Comparator.comparing(Item::effectivePrice, Comparator.reverseOrder()).thenComparing(byTitle);
        };
        out.sort(order);
        return out;
    }

    /**
     * Brazilian currency format ("R$ 1.234,56" with a non-breaking space), whatever the interface language:
     * the prices are Brazilian. Two decimals, half-up.
     */
    public static String brl(BigDecimal amount) {
        // Explicit separators: the runtime's pt-BR locale data is not needed (nor trusted to be present).
        return br.com.gameorbit.service.i18n.LocalizationService.formatBrl(amount);
    }
}
