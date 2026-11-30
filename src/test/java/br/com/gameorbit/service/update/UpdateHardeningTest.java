package br.com.gameorbit.service.update;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;

import static org.junit.jupiter.api.Assertions.*;

/** Stage 4: update checker limits (body size, pagination, timeouts, malformed responses). */
class UpdateHardeningTest {
    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-11-30T12:00:00Z"), ZoneOffset.UTC);
    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    // ---- body size -------------------------------------------------------------------------

    @Test
    void subscriberCancelsOnceTheLimitIsPassed() {
        var sub = new UpdateService.LimitedBodySubscriber(10);
        boolean[] cancelled = {false};
        sub.onSubscribe(subscription(cancelled));
        sub.onNext(List.of(ByteBuffer.wrap(new byte[6])));
        sub.onNext(List.of(ByteBuffer.wrap(new byte[6])));
        assertTrue(cancelled[0], "the download is cancelled while reading");
        var ex = assertThrows(ExecutionException.class, () -> sub.getBody().toCompletableFuture().get());
        assertInstanceOf(UpdateService.ResponseTooLargeException.class, ex.getCause());

        var ok = new UpdateService.LimitedBodySubscriber(10);
        ok.onSubscribe(subscription(new boolean[1]));
        ok.onNext(List.of(ByteBuffer.wrap("[]".getBytes(StandardCharsets.UTF_8))));
        ok.onComplete();
        assertEquals("[]", ok.getBody().toCompletableFuture().join());
    }

    @Test
    void oversizedHttpResponsesAreRejectedChunkedOrDeclared() throws Exception {
        byte[] big = new byte[64 * 1024];
        java.util.Arrays.fill(big, (byte) ' ');
        start(ex -> {
            boolean declared = ex.getRequestURI().getPath().endsWith("declared");
            ex.sendResponseHeaders(200, declared ? big.length * 8L : 0); // 0 = chunked, no length
            try (OutputStream os = ex.getResponseBody()) {
                for (int i = 0; i < 8; i++) os.write(big);
            } catch (IOException expectedWhenClientCancels) {
                // client stopped reading
            }
        });
        HttpClient client = HttpClient.newHttpClient();
        long limit = 100 * 1024;
        assertThrows(UpdateService.ResponseTooLargeException.class,
                () -> UpdateService.httpFetch(client, url("/chunked"), "", limit, Duration.ofSeconds(10)));
        assertThrows(UpdateService.ResponseTooLargeException.class,
                () -> UpdateService.httpFetch(client, url("/declared"), "", limit, Duration.ofSeconds(10)));
    }

    @Test
    void smallResponsePassesWithEtagAndIfNoneMatchIsSent() throws Exception {
        List<String> seenEtags = new ArrayList<>();
        start(ex -> {
            seenEtags.add(String.valueOf(ex.getRequestHeaders().getFirst("If-None-Match")));
            byte[] body = "[]".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("ETag", "\"v1\"");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream os = ex.getResponseBody()) { os.write(body); }
        });
        var resp = UpdateService.httpFetch(HttpClient.newHttpClient(), url("/r"), "\"v0\"",
                UpdateService.MAX_BODY_BYTES, Duration.ofSeconds(10));
        assertEquals(200, resp.statusCode());
        assertEquals("[]", resp.body());
        assertEquals("\"v1\"", resp.etag());
        assertEquals(List.of("\"v0\""), seenEtags);
    }

    // ---- timeouts and connection failures --------------------------------------------------

    @Test
    void slowServerHitsTheTotalTimeout() throws Exception {
        start(ex -> {
            try { Thread.sleep(3000); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            ex.sendResponseHeaders(200, -1);
            ex.close();
        });
        long t0 = System.nanoTime();
        assertThrows(HttpTimeoutException.class, () -> UpdateService.httpFetch(HttpClient.newHttpClient(),
                url("/slow"), "", UpdateService.MAX_BODY_BYTES, Duration.ofMillis(400)));
        assertTrue(Duration.ofNanos(System.nanoTime() - t0).toMillis() < 2500, "gives up at the total timeout");
    }

    @Test
    void connectionRefusedBecomesOfflineStatusNotAnException() throws Exception {
        int closedPort;
        try (ServerSocket s = new ServerSocket(0)) { closedPort = s.getLocalPort(); }
        String dead = "http://127.0.0.1:" + closedPort + "/releases";
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        assertThrows(IOException.class, () -> UpdateService.httpFetch(client, dead, "", 1024, Duration.ofSeconds(5)));

        UpdateService svc = new UpdateService("0.1.0-alpha.3",
                (u, e) -> UpdateService.httpFetch(client, dead, e, 1024, Duration.ofSeconds(5)), FIXED);
        UpdateService.CheckResult r = svc.check(UpdateChannel.EXPERIMENTAL, "", true);
        assertEquals(UpdateService.Status.OFFLINE_OR_ERROR, r.status());
        assertFalse(r.errorMessage().isBlank(), "the failure has a readable reason");
    }

    // ---- pagination ------------------------------------------------------------------------

    @Test
    void requestsTenPerPageAndStopsWhenAStableReleaseIsFound() {
        List<String> urls = new ArrayList<>();
        UpdateService svc = new UpdateService("0.1.0", (u, e) -> {
            urls.add(u);
            return new UpdateService.TransportResponse(200, json(release("v0.3.0", false)), "");
        }, FIXED);
        assertEquals(UpdateService.Status.UPDATE_AVAILABLE, svc.check(UpdateChannel.STABLE, "", true).status());
        assertEquals(1, urls.size());
        assertTrue(urls.getFirst().endsWith("?per_page=10"), urls.getFirst());
    }

    @Test
    void stableDiscoveryFollowsAFewPagesOfPrereleasesButIsBounded() {
        List<String> urls = new ArrayList<>();
        UpdateService svc = new UpdateService("0.1.0", (u, e) -> {
            urls.add(u);
            if (u.contains("page=2")) {
                List<String> rows = new ArrayList<>();
                for (int i = 0; i < 9; i++) rows.add(release("v0.2.0-alpha." + i, true));
                rows.add(release("v0.2.0", false));
                return new UpdateService.TransportResponse(200, json(rows.toArray(String[]::new)), "");
            }
            return new UpdateService.TransportResponse(200, json(tenPrereleases("v0.5.0")), "");
        }, FIXED);
        UpdateService.CheckResult stable = svc.check(UpdateChannel.STABLE, "", true);
        assertEquals("0.2.0", stable.update().orElseThrow().version());
        assertEquals(2, urls.size());

        List<String> urls2 = new ArrayList<>();
        UpdateService onlyPre = new UpdateService("0.1.0", (u, e) -> {
            urls2.add(u);
            return new UpdateService.TransportResponse(200, json(tenPrereleases("v0.9.0")), "");
        }, FIXED);
        assertEquals(UpdateService.Status.UP_TO_DATE, onlyPre.check(UpdateChannel.STABLE, "", true).status());
        assertEquals(UpdateService.MAX_PAGES, urls2.size(), "pagination is bounded");
        assertEquals(UpdateService.Status.UPDATE_AVAILABLE, onlyPre.check(UpdateChannel.EXPERIMENTAL, "", true).status());
    }

    // ---- malformed responses and ETag --------------------------------------------------------

    @Test
    void malformedBodiesAreReportedAsErrors() {
        for (String body : List.of("", "   ", "null", "{}", "[1,2,3]", "<html>rate limited</html>", "[{\"tag_name\":")) {
            UpdateService svc = new UpdateService("0.1.0",
                    (u, e) -> new UpdateService.TransportResponse(200, body, ""), FIXED);
            UpdateService.CheckResult r = assertDoesNotThrow(() -> svc.check(UpdateChannel.EXPERIMENTAL, "", true));
            assertEquals(UpdateService.Status.OFFLINE_OR_ERROR, r.status(), "body: " + body);
        }
        UpdateService nullResp = new UpdateService("0.1.0", (u, e) -> null, FIXED);
        assertEquals(UpdateService.Status.OFFLINE_OR_ERROR, nullResp.check(UpdateChannel.STABLE, "", true).status());
    }

    @Test
    void notModifiedReusesTheCacheEvenWhenItWasEmpty() {
        int[] calls = {0};
        UpdateService svc = new UpdateService("0.1.0", (u, e) -> {
            calls[0]++;
            return calls[0] == 1
                    ? new UpdateService.TransportResponse(200, "[]", "\"e1\"")
                    : new UpdateService.TransportResponse(304, "", "\"e1\"");
        }, FIXED);
        assertEquals(UpdateService.Status.UP_TO_DATE, svc.check(UpdateChannel.STABLE, "", true).status());
        assertEquals(UpdateService.Status.UP_TO_DATE, svc.check(UpdateChannel.STABLE, "", true).status());
    }

    @Test
    void unofficialHostsStayRejectedAfterPagination() {
        String spoof = "[{\"tag_name\":\"v9.0.0\",\"html_url\":\"https://evil.example/kybiy/GameOrbit/releases/tag/v9.0.0\",\"draft\":false,\"prerelease\":false,\"assets\":[]}]";
        UpdateService svc = new UpdateService("0.1.0", (u, e) -> new UpdateService.TransportResponse(200, spoof, ""), FIXED);
        assertEquals(UpdateService.Status.UP_TO_DATE, svc.check(UpdateChannel.STABLE, "", true).status());
    }

    // ---- version comparison ------------------------------------------------------------------

    @Test
    void versionComparisonEdgeCases() {
        assertTrue(VersionComparator.compare("0.1.0-alpha.10", "0.1.0-alpha.9") > 0, "numeric, not lexical");
        assertTrue(VersionComparator.compare("0.1.0-beta.1", "0.1.0-alpha.9") > 0);
        assertTrue(VersionComparator.compare("0.1.0-rc.1", "0.1.0-beta.5") > 0);
        assertTrue(VersionComparator.compare("0.1.0", "0.1.0-rc.3") > 0);
        assertTrue(VersionComparator.compare("0.2.0-alpha.1", "0.1.9") > 0);
        assertEquals(0, VersionComparator.compare(VersionComparator.normalize("v0.1.0-alpha.4"), "0.1.0-alpha.4"));
        assertFalse(VersionComparator.isValid(VersionComparator.normalize("latest")));
        assertFalse(VersionComparator.isValid(""));
    }

    // ---- helpers -----------------------------------------------------------------------------

    private void start(com.sun.net.httpserver.HttpHandler h) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", h);
        server.start();
    }

    private String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    private static Flow.Subscription subscription(boolean[] cancelled) {
        return new Flow.Subscription() {
            @Override public void request(long n) {}
            @Override public void cancel() { cancelled[0] = true; }
        };
    }

    private static String[] tenPrereleases(String base) {
        String[] rows = new String[UpdateService.PER_PAGE];
        for (int i = 0; i < rows.length; i++) rows[i] = release(base + "-alpha." + (i + 1), true);
        return rows;
    }

    private static String release(String tag, boolean pre) {
        return "{\"tag_name\":\"" + tag + "\",\"name\":\"" + tag + "\",\"draft\":false,\"prerelease\":" + pre
                + ",\"html_url\":\"https://github.com/kybiy/GameOrbit/releases/tag/" + tag + "\",\"assets\":[]}";
    }

    private static String json(String... rows) {
        return "[" + String.join(",", rows) + "]";
    }
}
