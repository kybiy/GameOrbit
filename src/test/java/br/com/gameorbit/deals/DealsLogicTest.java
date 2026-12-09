package br.com.gameorbit.deals;

import br.com.gameorbit.NetworkPolicy;
import br.com.gameorbit.deals.DealsFeed.Kind;
import br.com.gameorbit.deals.DealsQuery.*;
import br.com.gameorbit.deals.DealsService.Problem;
import br.com.gameorbit.deals.DealsService.Status;
import br.com.gameorbit.deals.FeedParser.FeedException;
import br.com.gameorbit.deals.FeedParser.Reason;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLSession;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Deals feed parsing, filters, formatting, cache and refresh rules. Every fixture is synthetic. */
final class DealsLogicTest {
    static final Instant NOW = Instant.parse("2026-12-07T12:00:00Z");

    @TempDir Path dir;

    @AfterEach
    void online() {
        NetworkPolicy.offline(false);
    }

    static byte[] fixture(String name) throws IOException {
        try (InputStream in = DealsLogicTest.class.getResourceAsStream("/deals/" + name)) {
            return Objects.requireNonNull(in, name).readAllBytes();
        }
    }

    static DealsFeed valid() throws Exception {
        return FeedParser.parse(fixture("feed-valid.json"));
    }

    // ---- parser ---------------------------------------------------------------------------------

    @Test
    void validFeedKeepsOnlyUsableOfficialBrlPricesAndDeduplicates() throws Exception {
        DealsFeed f = valid();
        assertEquals("1.0.0", f.schemaVersion());
        assertEquals(Instant.parse("2026-12-07T10:00:00Z"), f.generatedAt());
        assertFalse(f.publicRedistributionApproved());
        assertEquals(List.of("orbit-racer", "nebula-tactics", "starlit-farm", "comet-drift"),
                f.prices().stream().map(DealsFeed.PriceDeal::gameId).toList(), "duplicates, USD, NO_PRICE and bad amounts dropped");
        var orbit = f.prices().getFirst();
        assertEquals("Orbit Racer", orbit.title(), "first entry wins over the duplicate");
        assertEquals(new BigDecimal("79.90"), orbit.current(), "official price, never the keyshop 1.00");
        assertEquals(new BigDecimal("39.95"), orbit.historicalLow());
        assertEquals(900001L, orbit.steamAppId());
        assertEquals(URI.create("https://gg.deals/game/orbit-racer/"), orbit.link());
        assertNull(f.prices().get(3).link(), "http:// link refused");
        assertNull(f.prices().get(3).historicalLow(), "missing historical low stays unknown");
        assertEquals(URI.create("https://gg.deals/pack/starlit-farm/"), f.prices().get(2).link(), "/pack/ pages are valid GG.deals links");
        assertTrue(f.prices().get(2).stale());
        assertEquals(2, f.sources().size());
    }

    @Test
    void giveawaysAreValidatedDeduplicatedAndClassified() throws Exception {
        DealsFeed f = valid();
        assertEquals(List.of("gamerpower-1", "gamerpower-2", "gamerpower-3", "gamerpower-4", "gamerpower-5", "gamerpower-6"),
                f.giveaways().stream().map(DealsFeed.Giveaway::id).toList(),
                "same id, same title+store, EXPIRED status and an offer without any safe link are dropped");
        var moon = f.giveaways().getFirst();
        assertEquals("Moonlit Keep", moon.title(), "gameTitle preferred");
        assertEquals(Kind.FREE_TO_KEEP, moon.kind());
        assertEquals(URI.create("https://www.gamerpower.com/offers/1/test-1.jpg"), moon.thumbnail());
        assertEquals(LocalDateTime.parse("2026-12-10T23:59:00"), moon.endsAt());
        assertNull(f.giveaways().get(2).thumbnail(), "image from a host outside the allow-list refused");
        assertNull(f.giveaways().get(2).endsAt(), "missing end date stays unknown");
        assertEquals("Weekend Brawler", f.giveaways().get(3).title(), "falls back to title");
        assertEquals(Kind.TEMPORARY_FREE_TRIAL, f.giveaways().get(3).kind());
        assertEquals(Kind.FREE_TO_PLAY, f.giveaways().get(4).kind());
        assertEquals(Kind.UNKNOWN, f.giveaways().get(5).kind(), "unknown kind values are not guessed");
        assertNull(f.giveaways().get(5).link());
        assertNotNull(f.giveaways().get(5).sourcePage());
    }

    @Test
    void malformedUnsupportedAndForeignFeedsAreRefused() throws Exception {
        assertEquals(Reason.INVALID_JSON, assertThrows(FeedException.class, () -> FeedParser.parse(fixture("feed-malformed.json"))).reason());
        assertEquals(Reason.UNSUPPORTED_SCHEMA, assertThrows(FeedException.class, () -> FeedParser.parse(fixture("feed-v2.json"))).reason());
        assertEquals(Reason.WRONG_REGION, assertThrows(FeedException.class, () -> FeedParser.parse(fixture("feed-us.json"))).reason());
        assertEquals(Reason.INVALID_JSON, assertThrows(FeedException.class, () -> FeedParser.parse(new byte[0])).reason());
        assertEquals(Reason.INVALID_JSON, assertThrows(FeedException.class, () -> FeedParser.parse(new byte[]{(byte) 0xC3, 0x28})).reason(), "not UTF-8");
        assertEquals(Reason.INVALID_STRUCTURE, assertThrows(FeedException.class, () -> FeedParser.parse("[1,2]".getBytes())).reason());
        assertEquals(Reason.UNSUPPORTED_SCHEMA, assertThrows(FeedException.class, () -> FeedParser.parse("{\"schemaVersion\":\"one\"}".getBytes())).reason());
        assertEquals(Reason.INVALID_STRUCTURE, assertThrows(FeedException.class, () -> FeedParser.parse(
                "{\"schemaVersion\":\"1.0.0\",\"generatedAt\":\"2026-12-07T10:00:00Z\",\"region\":{\"code\":\"br\",\"currency\":\"BRL\"},\"prices\":{}}".getBytes())).reason());
        assertEquals(Reason.TOO_LARGE, assertThrows(FeedException.class, () -> FeedParser.parse(new byte[FeedParser.MAX_BYTES + 1])).reason());
        // Newer minor versions of schema 1 are accepted (fields are only added within a major version).
        assertEquals("1.4.0", FeedParser.parse(("{\"schemaVersion\":\"1.4.0\",\"generatedAt\":\"2026-12-07T10:00:00Z\","
                + "\"region\":{\"code\":\"br\",\"currency\":\"BRL\"},\"prices\":[],\"giveaways\":[],\"newThing\":[1]}").getBytes()).schemaVersion());
    }

    @Test
    void unsafeUrlsAreRejected() {
        assertTrue(SafeLinks.page("https://gg.deals/game/x/").isPresent());
        assertTrue(SafeLinks.page("https://www.gamerpower.com/open/x").isPresent());
        for (String bad : List.of("http://gg.deals/game/x/", "javascript:alert(1)", "https://gg.deals.evil.com/x", "https://evil.com/?u=gg.deals",
                "https://user@gg.deals/x", "https://gg.deals:8443/x", "file:///C:/x", "https://gg.deals/a b", "https://gg.deals\\@evil.com/",
                "//gg.deals/x", "", "https://" + "a".repeat(SafeLinks.MAX_LENGTH))) {
            assertTrue(SafeLinks.page(bad).isEmpty(), bad);
        }
        assertTrue(SafeLinks.image("https://gg.deals/x.jpg").isEmpty(), "images only from GamerPower");
        assertTrue(SafeLinks.feed("https://feeds.example.org/feed-v1.json").isPresent());
        assertTrue(SafeLinks.feed("http://feeds.example.org/feed-v1.json").isEmpty());
    }

    // ---- prices, historical lows and formatting ---------------------------------------------------

    @Test
    void historicalLowDetectionAndZeroHistoricalPrices() throws Exception {
        var prices = valid().prices();
        assertFalse(prices.get(0).atHistoricalLow(), "79.90 vs low 39.95");
        assertTrue(prices.get(1).atHistoricalLow(), "current equals the low");
        var starlit = prices.get(2);
        assertTrue(starlit.historicalLowWasFree());
        assertFalse(starlit.atHistoricalLow(), "a zero historical low does not make the game free now");
        assertEquals(new BigDecimal("1234.50"), starlit.current());
        assertFalse(prices.get(3).atHistoricalLow(), "unknown low: no indicator");
        assertFalse(prices.get(3).historicalLowWasFree());
        assertTrue(new DealsFeed.PriceDeal("x", "x", null, new BigDecimal("10.00"), new BigDecimal("10.0"), null, false, "ggdeals").atHistoricalLow(),
                "scale-insensitive comparison");
    }

    @Test
    void brazilianCurrencyFormatting() {
        assertEquals("R$\u00a079,90", DealsQuery.brl(new BigDecimal("79.90")));
        assertEquals("R$\u00a01.234,50", DealsQuery.brl(new BigDecimal("1234.5")));
        assertEquals("R$\u00a00,00", DealsQuery.brl(BigDecimal.ZERO));
        assertEquals("R$\u00a00,01", DealsQuery.brl(new BigDecimal("0.005")), "half-up");
        assertEquals("R$\u00a0999.999.999,99", DealsQuery.brl(new BigDecimal("999999999.99")));
    }

    // ---- search, filters, sorting, expiry ---------------------------------------------------------

    private static List<String> titles(List<Item> items) {
        return items.stream().map(Item::title).toList();
    }

    @Test
    void expiredGiveawaysAreHiddenAndMissingEndDatesKept() throws Exception {
        DealsFeed f = valid();
        var active = DealsQuery.activeGiveaways(f, NOW);
        assertEquals(5, active.size());
        assertTrue(active.stream().noneMatch(g -> g.title().equals("Ancient Ended")));
        assertTrue(active.stream().anyMatch(g -> g.endsAt() == null), "unknown end = still listed");
        // The end time is read as UTC: 23:59 on the 10th ends at 23:59Z.
        var moon = f.giveaways().getFirst();
        assertFalse(moon.expiredAt(Instant.parse("2026-12-10T23:58:59Z")));
        assertTrue(moon.expiredAt(Instant.parse("2026-12-10T23:59:00Z")));
        assertEquals(3, DealsQuery.activeGiveaways(f, Instant.parse("2026-12-11T00:00:00Z")).size(),
                "Moonlit Keep (10th) and Weekend Brawler (9th) gone; open-ended and undated offers remain");
    }

    @Test
    void defaultOrderPutsFreeGamesFirstThenPricesAscending() throws Exception {
        var items = DealsQuery.apply(valid(), Criteria.DEFAULT, NOW);
        assertEquals(List.of("Arena Forever", "Moonlit Keep", "Mystery Box", "Open Skies", "Weekend Brawler",
                "Nebula Tactics", "Comet Drift", "Orbit Racer", "Starlit Farm"), titles(items));
    }

    @Test
    void sortingByPriceDescendingAndTitle() throws Exception {
        DealsFeed f = valid();
        var desc = DealsQuery.apply(f, new Criteria("", Show.PRICES, PriceRange.ANY, Sort.PRICE_DESC), NOW);
        assertEquals(List.of("Starlit Farm", "Orbit Racer", "Comet Drift", "Nebula Tactics"), titles(desc));
        var byTitle = DealsQuery.apply(f, new Criteria("", Show.ALL, PriceRange.ANY, Sort.TITLE), NOW);
        assertEquals("Arena Forever", byTitle.getFirst().title());
        assertEquals("Weekend Brawler", byTitle.getLast().title());
    }

    @Test
    void searchIsCaseAndAccentInsensitive() throws Exception {
        DealsFeed f = valid();
        assertEquals(List.of("Orbit Racer"), titles(DealsQuery.apply(f, new Criteria("ÓRBIT", Show.ALL, PriceRange.ANY, Sort.TITLE), NOW)));
        assertEquals(List.of("Moonlit Keep"), titles(DealsQuery.apply(f, new Criteria("  moonlit  ", Show.ALL, PriceRange.ANY, Sort.TITLE), NOW)));
        assertTrue(DealsQuery.apply(f, new Criteria("zzz", Show.ALL, PriceRange.ANY, Sort.TITLE), NOW).isEmpty());
    }

    @Test
    void showFiltersForGiveawaysAndHistoricalLows() throws Exception {
        DealsFeed f = valid();
        var free = DealsQuery.apply(f, new Criteria("", Show.FREE_NOW, PriceRange.ANY, Sort.TITLE), NOW);
        assertTrue(free.stream().allMatch(i -> i instanceof GiveawayItem));
        assertEquals(5, free.size());
        var lows = DealsQuery.apply(f, new Criteria("", Show.HISTORICAL_LOWS, PriceRange.ANY, Sort.TITLE), NOW);
        assertEquals(List.of("Nebula Tactics"), titles(lows), "zero historical low is not a current historical low");
        assertTrue(DealsQuery.apply(f, new Criteria("", Show.PRICES, PriceRange.ANY, Sort.TITLE), NOW).stream().allMatch(i -> i instanceof PriceItem));
    }

    @Test
    void priceRangesUseInclusiveUpperLimits() throws Exception {
        DealsFeed f = valid();
        assertEquals(5, DealsQuery.apply(f, new Criteria("", Show.ALL, PriceRange.FREE, Sort.TITLE), NOW).size());
        assertEquals(List.of("Nebula Tactics"), titles(DealsQuery.apply(f, new Criteria("", Show.PRICES, PriceRange.UP_TO_25, Sort.TITLE), NOW)));
        assertEquals(List.of("Comet Drift"), titles(DealsQuery.apply(f, new Criteria("", Show.ALL, PriceRange.FROM_25_TO_50, Sort.TITLE), NOW)), "50.00 belongs to 25-50");
        assertEquals(List.of("Orbit Racer"), titles(DealsQuery.apply(f, new Criteria("", Show.ALL, PriceRange.FROM_50_TO_100, Sort.TITLE), NOW)));
        assertTrue(DealsQuery.apply(f, new Criteria("", Show.ALL, PriceRange.FROM_100_TO_200, Sort.TITLE), NOW).isEmpty());
        assertEquals(List.of("Starlit Farm"), titles(DealsQuery.apply(f, new Criteria("", Show.ALL, PriceRange.OVER_200, Sort.TITLE), NOW)));
        assertTrue(PriceRange.UP_TO_25.contains(new BigDecimal("25.00")));
        assertFalse(PriceRange.FROM_25_TO_50.contains(new BigDecimal("25.00")));
        assertTrue(DealsQuery.apply(null, Criteria.DEFAULT, NOW).isEmpty());
    }

    // ---- service: cache, offline, stale, refresh rules ---------------------------------------------

    /** Runs submitted jobs immediately (deterministic tests, no thread). */
    static final class DirectExecutor extends AbstractExecutorService {
        final AtomicInteger runs = new AtomicInteger();
        boolean shut;
        @Override public void shutdown() { shut = true; }
        @Override public List<Runnable> shutdownNow() { shut = true; return List.of(); }
        @Override public boolean isShutdown() { return shut; }
        @Override public boolean isTerminated() { return shut; }
        @Override public boolean awaitTermination(long t, TimeUnit u) { return true; }
        @Override public void execute(Runnable r) { runs.incrementAndGet(); r.run(); }
    }

    static final class MutableClock extends Clock {
        Instant now = NOW;
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId z) { return this; }
        @Override public Instant instant() { return now; }
    }

    private record Fixture(DealsService service, DirectExecutor executor, MutableClock clock, String[] source, AtomicInteger created) {}

    private Fixture service(String initialSource) {
        DirectExecutor ex = new DirectExecutor();
        MutableClock clock = new MutableClock();
        String[] source = {initialSource};
        AtomicInteger created = new AtomicInteger();
        DealsService s = new DealsService(() -> source[0], FeedCache.inDataDir(dir), clock, Runnable::run, () -> {
            created.incrementAndGet();
            return ex;
        });
        return new Fixture(s, ex, clock, source, created);
    }

    private Path copyFixture(String name) throws IOException {
        Path f = dir.resolve("feeds").resolve(name);
        Files.createDirectories(f.getParent());
        Files.write(f, fixture(name));
        return f;
    }

    @Test
    void nothingRunsBeforeTheFirstLoadAndNotConfiguredIsReported() {
        var fx = service("");
        assertFalse(fx.service().started(), "no thread before the page opens");
        assertEquals(0, fx.created().get());
        assertTrue(fx.service().load(false));
        assertEquals(0, fx.created().get(), "no feed configured: no worker thread, even with the page open");
        assertFalse(fx.service().started());
        assertEquals(Status.NOT_CONFIGURED, fx.service().state().status());
        assertEquals(Problem.NONE, fx.service().state().problem());
        assertFalse(fx.service().state().loading());
        assertFalse(Files.exists(dir.resolve("deals")), "nothing written without a feed");
        fx.source()[0] = "ftp://example.org/feed.json";
        fx.service().load(true);
        assertEquals(Status.NOT_CONFIGURED, fx.service().state().status());
        assertEquals(Problem.INVALID_SOURCE, fx.service().state().problem());
    }

    @Test
    void loadsLocalFileCachesItAndAvoidsRepeatedLoads() throws Exception {
        Path feed = copyFixture("feed-valid.json");
        var fx = service(feed.toString());
        List<String> notified = new ArrayList<>();
        fx.service().addListener(() -> notified.add(fx.service().state().status().name()));
        assertTrue(fx.service().load(false));
        var s = fx.service().state();
        assertEquals(Status.OK, s.status());
        assertEquals(NOW, s.lastSuccess());
        assertFalse(s.stale(NOW));
        assertFalse(s.remote());
        assertEquals(List.of("LOADING", "OK"), notified, "loading state, then the result");
        assertTrue(Files.isRegularFile(dir.resolve("deals/feed-v1.json")), "last good copy cached");

        assertFalse(fx.service().load(false), "page reopened within 15 min: no new read");
        fx.clock().now = NOW.plus(Duration.ofMinutes(16));
        assertTrue(fx.service().load(false));
        assertTrue(fx.service().load(true), "manual refresh always allowed");
        assertEquals(3, fx.executor().runs.get());
        assertEquals(1, fx.created().get(), "one worker thread for the whole session");
    }

    @Test
    void offlineOperationAndFailuresFallBackToTheCacheFlaggedStale() throws Exception {
        Path feed = copyFixture("feed-valid.json");
        var fx = service(feed.toString());
        fx.service().load(true);
        Instant firstSuccess = fx.service().state().lastSuccess();

        Files.write(feed, fixture("feed-malformed.json"));
        fx.clock().now = NOW.plusSeconds(60);
        fx.service().load(true);
        var s = fx.service().state();
        assertEquals(Status.CACHED, s.status(), "invalid JSON keeps the last good data");
        assertEquals(Problem.INVALID_JSON, s.problem());
        assertEquals(firstSuccess, s.lastSuccess(), "last successful refresh time is kept");
        assertTrue(s.stale(fx.clock().now));
        assertEquals(4, s.feed().prices().size());

        Files.delete(feed);
        fx.service().load(true);
        assertEquals(Status.CACHED, fx.service().state().status());
        assertEquals(Problem.NOT_FOUND, fx.service().state().problem());

        Files.write(feed, fixture("feed-v2.json"));
        fx.service().load(true);
        assertEquals(Problem.UNSUPPORTED_SCHEMA, fx.service().state().problem());
        assertEquals(Status.CACHED, fx.service().state().status());
    }

    @Test
    void errorWithoutCacheAndCacheIsPerSource() throws Exception {
        Path a = copyFixture("feed-valid.json");
        var fx = service(dir.resolve("missing.json").toString());
        fx.service().load(true);
        assertEquals(Status.ERROR, fx.service().state().status());
        assertEquals(Problem.NOT_FOUND, fx.service().state().problem());
        assertNull(fx.service().state().feed());

        fx.source()[0] = a.toString();
        fx.service().load(false);
        assertEquals(Status.OK, fx.service().state().status(), "a changed source loads at once");
        fx.source()[0] = dir.resolve("other-missing.json").toString();
        fx.service().load(true);
        assertEquals(Status.ERROR, fx.service().state().status(), "another source never shows the cache of the first one");
    }

    @Test
    void dataPastTheFeedValidityIsStale() throws Exception {
        var fx = service(copyFixture("feed-valid.json").toString());
        fx.service().load(true);
        var s = fx.service().state();
        assertFalse(s.stale(Instant.parse("2026-12-07T12:59:59Z")));
        assertTrue(s.stale(Instant.parse("2026-12-07T13:00:01Z")), "staleAfter of the feed passed");
    }

    @Test
    void neverTwoLoadsAtOnceAndClosedServiceIgnoresLoads() throws Exception {
        List<Runnable> queued = new ArrayList<>();
        ExecutorService queue = new AbstractExecutorService() {
            @Override public void shutdown() {}
            @Override public List<Runnable> shutdownNow() { return List.of(); }
            @Override public boolean isShutdown() { return false; }
            @Override public boolean isTerminated() { return false; }
            @Override public boolean awaitTermination(long t, TimeUnit u) { return true; }
            @Override public void execute(Runnable r) { queued.add(r); }
        };
        Path feed = copyFixture("feed-valid.json");
        DealsService s = new DealsService(feed::toString, FeedCache.inDataDir(dir), new MutableClock(), Runnable::run, () -> queue);
        assertTrue(s.load(true));
        assertTrue(s.state().loading());
        assertFalse(s.load(true), "a refresh is already running");
        queued.removeFirst().run();
        assertFalse(s.state().loading());
        s.close();
        assertFalse(s.load(true));
    }

    // ---- hosted https feed (fake transport) ----------------------------------------------------------

    private static HttpResponse<InputStream> response(int status, byte[] body, Map<String, List<String>> headers) {
        return new HttpResponse<>() {
            @Override public int statusCode() { return status; }
            @Override public HttpRequest request() { return null; }
            @Override public Optional<HttpResponse<InputStream>> previousResponse() { return Optional.empty(); }
            @Override public HttpHeaders headers() { return HttpHeaders.of(headers, (a, b) -> true); }
            @Override public InputStream body() { return new ByteArrayInputStream(body); }
            @Override public Optional<SSLSession> sslSession() { return Optional.empty(); }
            @Override public URI uri() { return URI.create("https://feeds.example.org/feed-v1.json"); }
            @Override public HttpClient.Version version() { return HttpClient.Version.HTTP_2; }
        };
    }

    @Test
    void httpsSourceUsesEtagsAndRefusesRedirectsErrorsAndHugeBodies() throws Exception {
        URI uri = URI.create("https://feeds.example.org/feed-v1.json");
        List<HttpRequest> seen = new ArrayList<>();
        Deque<HttpResponse<InputStream>> answers = new ArrayDeque<>();
        var src = new FeedSource.HttpsSource(uri, r -> {
            seen.add(r);
            return answers.removeFirst();
        });
        answers.add(response(200, fixture("feed-valid.json"), Map.of("ETag", List.of("\"v1\""))));
        var first = src.fetch(null);
        assertEquals("\"v1\"", first.etag());
        assertEquals(4, FeedParser.parse(first.body()).prices().size());
        assertTrue(seen.getFirst().headers().firstValue("If-None-Match").isEmpty());
        assertEquals(Optional.of(Duration.ofSeconds(15)), seen.getFirst().timeout());

        answers.add(response(304, new byte[0], Map.of()));
        var notModified = src.fetch("\"v1\"");
        assertNull(notModified.body());
        assertEquals(Optional.of("\"v1\""), seen.get(1).headers().firstValue("If-None-Match"));

        answers.add(response(302, new byte[0], Map.of("Location", List.of("https://evil.example.com/feed.json"))));
        assertThrows(IOException.class, () -> src.fetch(null), "redirects are not followed");
        answers.add(response(500, new byte[0], Map.of()));
        assertThrows(IOException.class, () -> src.fetch(null));
        answers.add(response(200, new byte[FeedParser.MAX_BYTES + 10], Map.of()));
        assertEquals(FeedParser.MAX_BYTES + 1, src.fetch(null).body().length, "reading stops one byte past the limit");

        NetworkPolicy.offline(true);
        int before = seen.size();
        assertThrows(IOException.class, () -> src.fetch(null));
        assertEquals(before, seen.size(), "offline: no request");
    }

    @Test
    void sourceConfigurationAcceptsFilesAndHttpsOnly() {
        assertInstanceOf(FeedSource.FileSource.class, FeedSource.of("C:\\feeds\\feed-v1.json").orElseThrow());
        assertInstanceOf(FeedSource.HttpsSource.class, FeedSource.of("https://feeds.example.org/feed-v1.json").orElseThrow());
        assertTrue(FeedSource.of("http://feeds.example.org/feed-v1.json").isEmpty());
        assertTrue(FeedSource.of("file:///C:/feed.json").isEmpty());
        assertTrue(FeedSource.of("https://user:pw@feeds.example.org/f.json").isEmpty(), "no credentials in the address");
        assertTrue(FeedSource.of("   ").isEmpty());
        assertTrue(FeedSource.of(null).isEmpty());
    }

    @Test
    void offlineModeWithRemoteSourceShowsTheCacheWithoutRequests() throws Exception {
        // Seed the cache for the remote source id, then go offline: the service must not call the network.
        String url = "https://feeds.example.org/feed-v1.json";
        FeedCache.inDataDir(dir).write(fixture("feed-valid.json"), url, NOW.minusSeconds(3600), "\"v1\"");
        var fx = service(url);
        NetworkPolicy.offline(true);
        fx.service().load(true);
        var s = fx.service().state();
        assertEquals(Status.CACHED, s.status());
        assertEquals(Problem.OFFLINE, s.problem());
        assertEquals(NOW.minusSeconds(3600), s.lastSuccess());
        assertTrue(s.remote());
        assertTrue(s.stale(NOW));
    }

    @Test
    void cacheFilesAreReadableAndIgnoreForeignOrBrokenMetadata() throws Exception {
        FeedCache cache = FeedCache.inDataDir(dir);
        assertTrue(cache.read("x").isEmpty());
        cache.write("{}".getBytes(StandardCharsets.UTF_8), "src-a", NOW, null);
        assertEquals("{}", new String(cache.read("src-a").orElseThrow().body(), StandardCharsets.UTF_8));
        assertTrue(cache.read("src-b").isEmpty());
        Files.writeString(dir.resolve("deals/feed-v1.properties"), "source=src-a\nlastSuccess=notanumber\n");
        assertTrue(cache.read("src-a").isEmpty(), "broken metadata = no cache, never an exception");
        try (var files = Files.list(dir.resolve("deals"))) {
            assertTrue(files.noneMatch(p -> p.toString().endsWith(".tmp")), "atomic writes leave no temp files");
        }
    }
}
