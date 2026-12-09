package br.com.gameorbit.deals;

import br.com.gameorbit.ManifestParser;
import br.com.gameorbit.deals.DealsFeed.Giveaway;
import br.com.gameorbit.deals.DealsFeed.Kind;
import br.com.gameorbit.deals.DealsFeed.PriceDeal;
import br.com.gameorbit.deals.DealsFeed.Source;

import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Reads {@code feed-v1.json} produced by GameOrbit Deals (see that project's {@code docs/FEED-SCHEMA.md}).
 *
 * <p>Rules: only schema major version 1 is accepted (unknown fields are ignored, as the schema requires);
 * the feed must be for region {@code br} in {@code BRL}; amounts must be plain decimal strings; links are
 * re-validated by {@link SafeLinks}. A broken entry is skipped, a broken file is refused as a whole. Prices
 * are deduplicated by game id and Steam App ID, giveaways by id and then by title + store.
 */
public final class FeedParser {
    private FeedParser() {}

    public static final int SUPPORTED_MAJOR = 1;
    public static final String CURRENCY = "BRL";
    public static final String REGION = "br";
    /** The real feed is ~40 KB for 33 games; 2 MB leaves room for a large catalog. */
    public static final int MAX_BYTES = 2 * 1024 * 1024;

    private static final Pattern AMOUNT = Pattern.compile("\\d{1,9}(\\.\\d{1,4})?");
    private static final Pattern SEMVER = Pattern.compile("(\\d+)\\.(\\d+)\\.(\\d+)");
    private static final Set<String> USABLE_PRICE_STATUS = Set.of("OK");
    private static final Set<String> USABLE_GIVEAWAY_STATUS = Set.of("ACTIVE", "UNKNOWN");

    /** Why a feed was refused; each reason has a translated message ({@code deals.error.<reason>}). */
    public enum Reason { INVALID_JSON, UNSUPPORTED_SCHEMA, INVALID_STRUCTURE, WRONG_REGION, TOO_LARGE }

    public static final class FeedException extends Exception {
        private final Reason reason;

        public FeedException(Reason reason, String detail) {
            super(detail);
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    public static DealsFeed parse(byte[] body) throws FeedException {
        if (body == null || body.length == 0) throw new FeedException(Reason.INVALID_JSON, "empty feed");
        if (body.length > MAX_BYTES) throw new FeedException(Reason.TOO_LARGE, "feed above " + MAX_BYTES + " bytes");
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(body)).toString();
        } catch (CharacterCodingException e) {
            throw new FeedException(Reason.INVALID_JSON, "feed is not UTF-8");
        }
        Object rootValue;
        try {
            rootValue = ManifestParser.jsonAny(text);
        } catch (RuntimeException e) {
            throw new FeedException(Reason.INVALID_JSON, "invalid JSON: " + e.getMessage());
        }
        if (!(rootValue instanceof Map<?, ?>)) throw new FeedException(Reason.INVALID_STRUCTURE, "root is not an object");
        Map<String, Object> root = ManifestParser.map(rootValue);

        String version = string(root, "schemaVersion");
        var semver = SEMVER.matcher(version == null ? "" : version);
        if (!semver.matches()) throw new FeedException(Reason.UNSUPPORTED_SCHEMA, "schemaVersion missing or not semver");
        if (Integer.parseInt(semver.group(1)) != SUPPORTED_MAJOR)
            throw new FeedException(Reason.UNSUPPORTED_SCHEMA, "unsupported schemaVersion " + version);

        Instant generatedAt = instant(root, "generatedAt");
        if (generatedAt == null) throw new FeedException(Reason.INVALID_STRUCTURE, "generatedAt missing");
        Map<String, Object> region = ManifestParser.map(root.get("region"));
        if (!REGION.equals(string(region, "code")) || !CURRENCY.equals(string(region, "currency")))
            throw new FeedException(Reason.WRONG_REGION, "feed is not br/BRL");
        if (!(root.get("prices") instanceof List<?> rawPrices) || !(root.get("giveaways") instanceof List<?> rawGiveaways))
            throw new FeedException(Reason.INVALID_STRUCTURE, "prices/giveaways are not arrays");

        boolean approved = Boolean.TRUE.equals(ManifestParser.map(root.get("publication")).get("publicRedistributionApproved"));
        return new DealsFeed(version, generatedAt, instant(root, "staleAfter"), REGION, CURRENCY, approved,
                sources(root.get("sources")), prices(rawPrices), giveaways(rawGiveaways));
    }

    private static List<Source> sources(Object raw) {
        List<Source> out = new ArrayList<>();
        if (!(raw instanceof List<?> list)) return out;
        for (Object o : list) {
            Map<String, Object> m = ManifestParser.map(o);
            String id = string(m, "id");
            String name = string(m, "name");
            if (id == null || name == null) continue;
            out.add(new Source(id, name, SafeLinks.page(string(m, "url")).orElse(null),
                    Objects.requireNonNullElse(string(m, "attributionText"), name), Objects.requireNonNullElse(string(m, "status"), "")));
        }
        return out;
    }

    private static List<PriceDeal> prices(List<?> raw) {
        List<PriceDeal> out = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        Set<Long> appIds = new HashSet<>();
        for (Object o : raw) {
            Map<String, Object> m = ManifestParser.map(o);
            String gameId = string(m, "gameId");
            String title = string(m, "title");
            if (gameId == null || title == null || title.isBlank()) continue;
            if (!USABLE_PRICE_STATUS.contains(string(m, "status"))) continue;
            Map<String, Object> official = ManifestParser.map(m.get("officialStores"));
            BigDecimal current = amount(official.get("currentLowest"));
            if (current == null) continue; // nothing to show without a current official price
            BigDecimal low = amount(official.get("historicalLowest"));
            Long appId = steamAppId(m.get("steamAppId"));
            if (!ids.add(gameId) || (appId != null && !appIds.add(appId))) continue; // first entry wins
            out.add(new PriceDeal(gameId, title.strip(), appId, current, low,
                    SafeLinks.page(string(m, "ggDealsUrl")).orElse(null),
                    Boolean.TRUE.equals(m.get("stale")), Objects.requireNonNullElse(string(m, "attribution"), "ggdeals")));
        }
        return out;
    }

    private static List<Giveaway> giveaways(List<?> raw) {
        List<Giveaway> out = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        Set<String> sameGame = new HashSet<>();
        for (Object o : raw) {
            Map<String, Object> m = ManifestParser.map(o);
            String id = string(m, "id");
            String title = Objects.requireNonNullElse(string(m, "gameTitle"), string(m, "title"));
            if (id == null || title == null || title.isBlank()) continue;
            if (!USABLE_GIVEAWAY_STATUS.contains(string(m, "status"))) continue;
            URI link = SafeLinks.page(string(m, "giveawayUrl")).orElse(null);
            URI sourcePage = SafeLinks.page(string(m, "sourcePageUrl")).orElse(null);
            if (link == null && sourcePage == null) continue; // an offer nobody can open is useless
            String store = string(m, "store");
            if (!ids.add(id) || !sameGame.add(dedupKey(title) + "|" + dedupKey(store == null ? "" : store))) continue;
            List<String> platforms = new ArrayList<>();
            if (m.get("platforms") instanceof List<?> ps) for (Object p : ps) if (p instanceof String s && !s.isBlank()) platforms.add(s);
            URI thumb = SafeLinks.image(string(m, "thumbnailUrl")).or(() -> SafeLinks.image(string(m, "imageUrl"))).orElse(null);
            out.add(new Giveaway(id, title.strip(), Kind.of(string(m, "kind")), store, platforms, thumb, link, sourcePage,
                    localDateTime(m, "startsAt"), localDateTime(m, "endsAt"), Boolean.TRUE.equals(m.get("stale")),
                    Objects.requireNonNullElse(string(m, "attribution"), "gamerpower")));
        }
        return out;
    }

    /** Case- and accent-insensitive key, also used by the search box. */
    public static String dedupKey(String s) {
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return n.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").strip();
    }

    /** {"amount": "59.97", "currency": "BRL"} → 59.97; any other currency or format → null. */
    static BigDecimal amount(Object raw) {
        Map<String, Object> m = ManifestParser.map(raw);
        if (!CURRENCY.equals(string(m, "currency"))) return null;
        String a = string(m, "amount");
        if (a == null || !AMOUNT.matcher(a).matches()) return null;
        return new BigDecimal(a);
    }

    private static Long steamAppId(Object raw) {
        if (raw instanceof Number n) {
            double d = n.doubleValue();
            if (d >= 1 && d <= 9_999_999_999L && d == Math.rint(d)) return (long) d;
        }
        return null;
    }

    private static String string(Map<String, Object> m, String key) {
        return m.get(key) instanceof String s ? s : null;
    }

    private static Instant instant(Map<String, Object> m, String key) {
        String s = string(m, key);
        if (s == null) return null;
        try {
            return Instant.parse(s);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static LocalDateTime localDateTime(Map<String, Object> m, String key) {
        String s = string(m, key);
        if (s == null) return null;
        try {
            return LocalDateTime.parse(s);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
