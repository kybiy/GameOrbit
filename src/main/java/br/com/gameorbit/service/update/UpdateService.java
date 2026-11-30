package br.com.gameorbit.service.update;

import br.com.gameorbit.ManifestParser;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Checks GitHub Releases for newer GameOrbit versions without requiring authentication
 * or blocking the JavaFX Application Thread.
 */
public final class UpdateService {
    public enum Status { UP_TO_DATE, UPDATE_AVAILABLE, RATE_LIMITED, OFFLINE_OR_ERROR }

    public record TransportResponse(int statusCode, String body, String etag) {}

    @FunctionalInterface
    public interface ReleaseTransport {
        TransportResponse fetch(String url, String etag) throws IOException, InterruptedException;
    }

    public record CheckResult(Status status, Optional<ReleaseInfo> update, String errorMessage, Instant checkedAt) {}

    private static final Duration COOLDOWN = Duration.ofSeconds(60);

    /** GitHub releases per page; small on purpose (bodies can be long). */
    static final int PER_PAGE = 10;
    /** Extra pages fetched only while no stable release has been seen (keeps stable discovery). */
    static final int MAX_PAGES = 3;
    /** Hard cap on a response body, enforced while reading (not after buffering everything). */
    static final long MAX_BODY_BYTES = 2L * 1024 * 1024;
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(8);
    /** Upper bound for headers + body, so a slow trickle cannot hold the checker forever. */
    static final Duration TOTAL_TIMEOUT = Duration.ofSeconds(15);

    private final String currentVersion;
    private final ReleaseTransport transport;
    private final Clock clock;

    private List<ReleaseInfo> cachedReleases = List.of();
    private String lastEtag = "";
    private Instant lastFetchAt;

    public UpdateService() {
        this(AppVersion.CURRENT, defaultTransport(), Clock.systemUTC());
    }

    public UpdateService(String currentVersion, ReleaseTransport transport, Clock clock) {
        this.currentVersion = currentVersion;
        this.transport = transport;
        this.clock = clock;
    }

    /** Thrown when a response exceeds {@link #MAX_BODY_BYTES}; the download is cancelled at that point. */
    public static final class ResponseTooLargeException extends IOException {
        ResponseTooLargeException(long limit) { super("Response larger than " + limit + " bytes"); }
    }

    private static final class ClientHolder {
        static final HttpClient client = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public static ReleaseTransport defaultTransport() {
        return (url, etag) -> {
            br.com.gameorbit.NetworkPolicy.requireOnline();
            return httpFetch(ClientHolder.client, url, etag, MAX_BODY_BYTES, TOTAL_TIMEOUT);
        };
    }

    static TransportResponse httpFetch(HttpClient client, String url, String etag, long maxBytes, Duration total)
            throws IOException, InterruptedException {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(url))
                .timeout(REQUEST_TIMEOUT)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "GameOrbit/" + AppVersion.CURRENT)
                .GET();
        if (etag != null && !etag.isBlank()) {
            req.header("If-None-Match", etag);
        }
        java.util.concurrent.CompletableFuture<HttpResponse<String>> future =
                client.sendAsync(req.build(), limitedBody(maxBytes));
        HttpResponse<String> resp;
        try {
            resp = future.get(total.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            future.cancel(true);
            throw new java.net.http.HttpTimeoutException("Update check exceeded " + total.toSeconds() + " s");
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable cause = e.getCause();
            while (cause instanceof java.util.concurrent.CompletionException && cause.getCause() != null) cause = cause.getCause();
            if (cause instanceof IOException io) throw io;
            throw new IOException(cause == null ? "Update check failed" : cause.toString(), cause);
        }
        String respEtag = resp.headers().firstValue("ETag").orElse("");
        return new TransportResponse(resp.statusCode(), resp.body() == null ? "" : resp.body(), respEtag);
    }

    /** Body handler that rejects a declared oversize length up front and cancels the stream once the limit is passed. */
    static HttpResponse.BodyHandler<String> limitedBody(long maxBytes) {
        return info -> {
            long declared = info.headers().firstValueAsLong("Content-Length").orElse(-1L);
            return new LimitedBodySubscriber(maxBytes, declared > maxBytes);
        };
    }

    static final class LimitedBodySubscriber implements HttpResponse.BodySubscriber<String> {
        private final long maxBytes;
        private final java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        private final java.util.concurrent.CompletableFuture<String> result = new java.util.concurrent.CompletableFuture<>();
        private java.util.concurrent.Flow.Subscription subscription;
        private long received;

        private final boolean rejectNow;

        LimitedBodySubscriber(long maxBytes) { this(maxBytes, false); }

        LimitedBodySubscriber(long maxBytes, boolean rejectNow) {
            this.maxBytes = maxBytes;
            this.rejectNow = rejectNow;
        }

        @Override public java.util.concurrent.CompletionStage<String> getBody() { return result; }

        @Override public void onSubscribe(java.util.concurrent.Flow.Subscription s) {
            subscription = s;
            if (rejectNow) {
                // Content-Length already above the limit: don't download anything.
                result.completeExceptionally(new ResponseTooLargeException(maxBytes));
                s.cancel();
                return;
            }
            s.request(Long.MAX_VALUE);
        }

        @Override public void onNext(List<java.nio.ByteBuffer> items) {
            if (result.isDone()) return;
            for (java.nio.ByteBuffer b : items) {
                received += b.remaining();
                if (received > maxBytes) {
                    buffer.reset();
                    result.completeExceptionally(new ResponseTooLargeException(maxBytes));
                    if (subscription != null) subscription.cancel();
                    return;
                }
                byte[] chunk = new byte[b.remaining()];
                b.get(chunk);
                buffer.write(chunk, 0, chunk.length);
            }
        }

        @Override public void onError(Throwable t) { result.completeExceptionally(t); }

        @Override public void onComplete() {
            result.complete(buffer.toString(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    static String pageUrl(int page) {
        return AppVersion.REPO_RELEASES_API + "?per_page=" + PER_PAGE + (page > 1 ? "&page=" + page : "");
    }

    public synchronized CheckResult check(UpdateChannel channel, String ignoredVersion, boolean manual) {
        Instant now = clock.instant();
        if (!manual && lastFetchAt != null && Duration.between(lastFetchAt, now).compareTo(COOLDOWN) < 0) {
            return evaluate(cachedReleases, channel, ignoredVersion, manual, lastFetchAt);
        }

        try {
            TransportResponse resp = transport.fetch(pageUrl(1), lastEtag);
            if (resp == null) {
                return new CheckResult(Status.OFFLINE_OR_ERROR, Optional.empty(), "Empty response", now);
            }
            int code = resp.statusCode();
            if (code == 304 && lastFetchAt != null) {
                lastFetchAt = now;
                return evaluate(cachedReleases, channel, ignoredVersion, manual, now);
            }
            if (code == 403 || code == 429) {
                return new CheckResult(Status.RATE_LIMITED, Optional.empty(), "HTTP " + code, now);
            }
            if (code < 200 || code >= 300) {
                return new CheckResult(Status.OFFLINE_OR_ERROR, Optional.empty(), "HTTP " + code, now);
            }
            Page first = parsePage(resp.body());
            List<ReleaseInfo> all = new ArrayList<>(first.releases());
            Page last = first;
            // Bounded pagination: only while a full page brought no stable release.
            for (int page = 2; page <= MAX_PAGES && last.rawCount() >= PER_PAGE && !hasStable(all); page++) {
                TransportResponse more = transport.fetch(pageUrl(page), "");
                if (more == null || more.statusCode() < 200 || more.statusCode() >= 300) break;
                last = parsePage(more.body());
                all.addAll(last.releases());
            }
            List<ReleaseInfo> parsed = List.copyOf(all);
            cachedReleases = parsed;
            if (resp.etag() != null && !resp.etag().isBlank()) lastEtag = resp.etag();
            lastFetchAt = now;
            return evaluate(parsed, channel, ignoredVersion, manual, now);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new CheckResult(Status.OFFLINE_OR_ERROR, Optional.empty(), describe(e), now);
        } catch (Exception e) {
            return new CheckResult(Status.OFFLINE_OR_ERROR, Optional.empty(), describe(e), now);
        }
    }

    private static String describe(Exception e) {
        String m = e.getMessage();
        return e.getClass().getSimpleName() + (m == null || m.isBlank() ? "" : ": " + m);
    }

    private static boolean hasStable(List<ReleaseInfo> releases) {
        for (ReleaseInfo r : releases) {
            if (!r.draft() && !r.prerelease() && r.stage() == VersionComparator.Stage.STABLE) return true;
        }
        return false;
    }
    private CheckResult evaluate(List<ReleaseInfo> releases, UpdateChannel channel,
                                 String ignoredVersion, boolean manual, Instant checkedAt) {
        Optional<ReleaseInfo> best = releases.stream()
                .filter(r -> !r.draft())
                .filter(r -> channel == UpdateChannel.EXPERIMENTAL || (!r.prerelease() && r.stage() == VersionComparator.Stage.STABLE))
                .filter(r -> VersionComparator.isValid(r.version()))
                .filter(r -> VersionComparator.compare(r.version(), currentVersion) > 0)
                .max((a, b) -> VersionComparator.compare(a.version(), b.version()));

        if (best.isEmpty()) {
            return new CheckResult(Status.UP_TO_DATE, Optional.empty(), "", checkedAt);
        }
        ReleaseInfo candidate = best.get();
        if (!manual && ignoredVersion != null && !ignoredVersion.isBlank()
                && VersionComparator.compare(candidate.version(), ignoredVersion) == 0) {
            return new CheckResult(Status.UP_TO_DATE, Optional.empty(), "", checkedAt);
        }
        return new CheckResult(Status.UPDATE_AVAILABLE, Optional.of(candidate), "", checkedAt);
    }

    record Page(List<ReleaseInfo> releases, int rawCount) {}

    static Page parsePage(String json) {
        if (json == null || json.isBlank()) throw new IllegalArgumentException("Empty release list");
        List<Map<String, Object>> rows = ManifestParser.jsonArray(json);
        if (!rows.isEmpty() && rows.stream().noneMatch(r -> r != null && r.containsKey("tag_name"))) {
            // An array, but not of releases (e.g. an error object list or numbers).
            throw new IllegalArgumentException("Unexpected release list format");
        }
        return new Page(parseRows(rows), rows.size());
    }

    static List<ReleaseInfo> parseReleases(String json) {
        return parsePage(json).releases();
    }

    private static List<ReleaseInfo> parseRows(List<Map<String, Object>> rows) {
        List<ReleaseInfo> out = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            String tag = ManifestParser.str(row, "tag_name");
            String version = VersionComparator.normalize(tag);
            if (tag.isBlank() || !VersionComparator.isValid(version)) continue;

            boolean draft = Boolean.TRUE.equals(row.get("draft"));
            boolean prerelease = Boolean.TRUE.equals(row.get("prerelease"));
            String name = ManifestParser.str(row, "name");
            if (name.isBlank()) name = tag;
            String body = ManifestParser.str(row, "body");
            String htmlUrl = ManifestParser.str(row, "html_url");
            Instant publishedAt = parseInstant(ManifestParser.str(row, "published_at"));

            List<ReleaseInfo.Asset> assets = new ArrayList<>();
            if (row.get("assets") instanceof List<?> rawAssets) {
                for (Object rawAsset : rawAssets) {
                    Map<String, Object> a = ManifestParser.map(rawAsset);
                    String assetName = ManifestParser.str(a, "name");
                    String url = ManifestParser.str(a, "browser_download_url");
                    long size = a.get("size") instanceof Number n ? n.longValue() : -1L;
                    if (!assetName.isBlank() && !url.isBlank()) {
                        ReleaseInfo.Asset parsedAsset = new ReleaseInfo.Asset(assetName, size, url);
                        if (parsedAsset.hasOfficialUrl()) {
                            assets.add(parsedAsset);
                        }
                    }
                }
            }
            ReleaseInfo info = new ReleaseInfo(tag, version, name, body, publishedAt, prerelease, draft, htmlUrl, List.copyOf(assets));
            if (info.hasOfficialHtmlUrl()) {
                out.add(info);
            }
        }
        return List.copyOf(out);
    }

    private static Instant parseInstant(String iso) {
        if (iso == null || iso.isBlank()) return null;
        try {
            return Instant.parse(iso);
        } catch (Exception e) {
            return null;
        }
    }
}
