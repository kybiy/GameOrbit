package br.com.gameorbit.deals;

import br.com.gameorbit.NetworkPolicy;
import br.com.gameorbit.service.update.AppVersion;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;

/**
 * Where the feed comes from. The address is configuration, never code: a local file (development
 * validation, e.g. the GameOrbit Deals project's {@code output/feed-v1.json}) or, later, a hosted
 * https JSON feed. The app never talks to GG.deals or GamerPower APIs and holds no provider key.
 */
public sealed interface FeedSource permits FeedSource.FileSource, FeedSource.HttpsSource {

    /**
     * @param body null when the server answered "not modified" to {@code etag}
     */
    record Fetch(byte[] body, String etag) {}

    /** Reads the feed. {@code etag} is the validator of the cached copy (https only), or null. */
    Fetch fetch(String etag) throws IOException;

    /** Text identifying the configured source (stored with the cache so another source never reuses it). */
    String id();

    boolean remote();

    /**
     * Interprets the configured value: an {@code https://} URL, or a path to a local file.
     * Empty, {@code http://} and other schemes are refused (empty result).
     */
    static Optional<FeedSource> of(String configured) {
        if (configured == null || configured.isBlank()) return Optional.empty();
        String value = configured.strip();
        if (value.regionMatches(true, 0, "https://", 0, 8)) return SafeLinks.feed(value).map(HttpsSource::new);
        if (value.matches("(?i)^[a-z][a-z0-9+.-]*://.*")) return Optional.empty(); // http, ftp, file:// ...
        try {
            return Optional.of(new FileSource(Path.of(value).toAbsolutePath().normalize()));
        } catch (InvalidPathException e) {
            return Optional.empty();
        }
    }

    record FileSource(Path file) implements FeedSource {
        @Override public Fetch fetch(String etag) throws IOException {
            if (!Files.isRegularFile(file)) throw new java.io.FileNotFoundException("feed file not found");
            if (Files.size(file) > FeedParser.MAX_BYTES) return new Fetch(new byte[FeedParser.MAX_BYTES + 1], null);
            return new Fetch(Files.readAllBytes(file), null);
        }

        @Override public String id() {
            return "file:" + file;
        }

        @Override public boolean remote() {
            return false;
        }
    }

    /**
     * Hosted feed: GET with a conditional ETag, no redirects (a redirect is an error, so the configured host
     * is the only one ever contacted), timeouts of 5 s to connect and 15 s overall, body read up to
     * {@link FeedParser#MAX_BYTES}. Respects the app's offline mode.
     */
    final class HttpsSource implements FeedSource {
        interface Transport {
            HttpResponse<InputStream> send(HttpRequest request) throws IOException, InterruptedException;
        }

        private final URI uri;
        private final Transport transport;

        HttpsSource(URI uri) {
            this(uri, defaultTransport());
        }

        HttpsSource(URI uri, Transport transport) {
            this.uri = uri;
            this.transport = transport;
        }

        private static Transport defaultTransport() {
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();
            return r -> client.send(r, HttpResponse.BodyHandlers.ofInputStream());
        }

        @Override public Fetch fetch(String etag) throws IOException {
            NetworkPolicy.requireOnline();
            HttpRequest.Builder b = HttpRequest.newBuilder(uri).GET().timeout(Duration.ofSeconds(15))
                    .header("Accept", "application/json")
                    .header("User-Agent", "GameOrbit/" + AppVersion.CURRENT);
            if (etag != null && !etag.isBlank()) b.header("If-None-Match", etag);
            HttpResponse<InputStream> response;
            try {
                response = transport.send(b.build());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("feed request interrupted", e);
            }
            try (InputStream in = response.body()) {
                int status = response.statusCode();
                if (status == 304) return new Fetch(null, etag);
                if (status != 200) throw new IOException("feed server answered HTTP " + status);
                byte[] body = in.readNBytes(FeedParser.MAX_BYTES + 1); // one extra byte flags "too large"
                return new Fetch(body, response.headers().firstValue("ETag").orElse(null));
            }
        }

        @Override public String id() {
            return uri.toString();
        }

        @Override public boolean remote() {
            return true;
        }

        URI uri() {
            return uri;
        }
    }
}
