package br.com.gameorbit;

import br.com.gameorbit.service.update.AppVersion;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

/** Optional SteamGridDB v2 client. Requires explicit user key; respects rate limits and timeouts. */
public final class GridDb {
    public enum ConnectionStatus {
        SUCCESS,
        NOT_CONFIGURED,
        INVALID_KEY,
        RATE_LIMITED,
        OFFLINE,
        CONNECTION_ERROR
    }

    public record ConnectionResult(ConnectionStatus status, int httpStatus, String detail) {}

    public record Match(long id, String name, int year) {
        @Override
        public String toString() {
            return name + (year == 0 ? "" : " (" + year + ")") + "  ·  #" + id;
        }
    }

    public record Art(String url, int width, int height) {
        @Override
        public String toString() {
            return width + " × " + height;
        }
    }

    public static final class GridDbException extends UserMessageException {
        private final int statusCode;

        /** @param key ResourceBundle key shown to the user; @param message English text for logs */
        public GridDbException(int statusCode, String key, String message, Object... args) {
            super(key, message, args);
            this.statusCode = statusCode;
        }

        public int statusCode() {
            return statusCode;
        }
    }

    private static volatile Map<String, Long> cachedCatalog;
    private final String key;

    public GridDb(String key) {
        this.key = cleanKey(key);
    }

    public static String cleanKey(String raw) {
        if (raw == null) return "";
        String k = raw.strip();
        while (k.length() >= 2 && ((k.startsWith("\"") && k.endsWith("\"")) || (k.startsWith("'") && k.endsWith("'")))) {
            k = k.substring(1, k.length() - 1).strip();
        }
        if (k.regionMatches(true, 0, "Bearer ", 0, 7)) {
            k = k.substring(7).strip();
        }
        return k;
    }

    public ConnectionResult testConnection() {
        if (key.isBlank()) {
            return new ConnectionResult(ConnectionStatus.NOT_CONFIGURED, 0, "SteamGridDB API key not configured");
        }
        if (NetworkPolicy.offline()) {
            return new ConnectionResult(ConnectionStatus.OFFLINE, 0, "Offline mode enabled");
        }
        HttpURLConnection request = null;
        try {
            request = (HttpURLConnection) URI.create("https://www.steamgriddb.com/api/v2/games/id/1865")
                    .toURL()
                    .openConnection();
            request.setInstanceFollowRedirects(false);
            request.setConnectTimeout(5000);
            request.setReadTimeout(10000);
            request.setRequestProperty("Authorization", "Bearer " + key);
            request.setRequestProperty("Accept", "application/json");
            request.setRequestProperty("User-Agent", "GameOrbit/" + AppVersion.CURRENT);
            int status = request.getResponseCode();
            String errSummary = status >= 400 ? readShortError(request) : "";
            if (status == 200) {
                return new ConnectionResult(ConnectionStatus.SUCCESS, status, "OK");
            }
            if (status == 401 || status == 403) {
                return new ConnectionResult(ConnectionStatus.INVALID_KEY, status,
                        errSummary.isBlank() ? "HTTP " + status : errSummary);
            }
            if (status == 429) {
                return new ConnectionResult(ConnectionStatus.RATE_LIMITED, status,
                        errSummary.isBlank() ? "HTTP 429" : errSummary);
            }
            return new ConnectionResult(ConnectionStatus.CONNECTION_ERROR, status, "HTTP " + status);
        } catch (IOException e) {
            return new ConnectionResult(ConnectionStatus.CONNECTION_ERROR, 0,
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        } finally {
            if (request != null) request.disconnect();
        }
    }

    private List<Map<String, Object>> get(String path) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Artwork lookup cancelled");
        if (key.isBlank()) {
            throw new GridDbException(0, "griddb.err.noKey", "SteamGridDB API key not configured");
        }
        NetworkPolicy.requireOnline();
        HttpURLConnection request = (HttpURLConnection) URI.create("https://www.steamgriddb.com/api/v2/" + path)
                .toURL()
                .openConnection();
        request.setInstanceFollowRedirects(false);
        request.setConnectTimeout(5000);
        request.setReadTimeout(10000);
        request.setRequestProperty("Authorization", "Bearer " + key);
        request.setRequestProperty("Accept", "application/json");
        request.setRequestProperty("User-Agent", "GameOrbit/" + AppVersion.CURRENT);
        try {
            int status = request.getResponseCode();
            if (status == 401 || status == 403) {
                String apiDetail = readShortError(request);
                String detail = apiDetail.isBlank() ? "HTTP " + status : "HTTP " + status + ": " + apiDetail;
                throw new GridDbException(status, "griddb.err.auth", "SteamGridDB rejected the key (" + detail + ")", detail);
            }
            if (status == 429) {
                throw new GridDbException(status, "griddb.err.rateLimited", "SteamGridDB rate limit (HTTP 429)");
            }
            if (status != 200) {
                throw new GridDbException(status, "griddb.err.unavailable", "SteamGridDB unavailable (HTTP " + status + ")", status);
            }
            try (InputStream in = request.getInputStream()) {
                int max = 1024 * 1024;
                byte[] bytes = in.readNBytes(max + 1);
                if (bytes.length > max) {
                    throw new GridDbException(status, "griddb.err.tooLarge", "SteamGridDB response too large");
                }
                var result = ManifestParser.json(new String(bytes, StandardCharsets.UTF_8));
                if (!(result.get("data") instanceof List<?> rows)) {
                    throw new GridDbException(status, "griddb.err.unexpected", "Unexpected SteamGridDB response");
                }
                return rows.stream().map(ManifestParser::map).toList();
            }
        } finally {
            request.disconnect();
        }
    }

    private static String readShortError(HttpURLConnection request) {
        try (InputStream es = request.getErrorStream()) {
            if (es == null) return "";
            String body = new String(es.readNBytes(512), StandardCharsets.UTF_8);
            var json = ManifestParser.json(body);
            if (json.get("errors") instanceof List<?> list && !list.isEmpty()) {
                return String.valueOf(list.getFirst()).replaceAll("\\s+", " ").strip();
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    public List<Match> search(String title) throws IOException {
        if (title == null || title.isBlank()) return List.of();
        List<Match> matches = new ArrayList<>();
        for (var row : get("search/autocomplete/" + URLEncoder.encode(title, StandardCharsets.UTF_8).replace("+", "%20"))) {
            if (!(row.get("id") instanceof Number id)) continue;
            int year = row.get("release_date") instanceof Number t
                    ? Instant.ofEpochSecond(t.longValue()).atZone(ZoneOffset.UTC).getYear()
                    : 0;
            matches.add(new Match(id.longValue(), ManifestParser.str(row, "name"), year));
        }
        return matches;
    }

    public static boolean isOfficialCdnUrl(String url) {
        return url != null
                && (url.startsWith("https://cdn2.steamgriddb.com/")
                || url.startsWith("https://cdn.steamgriddb.com/"));
    }

    public List<Art> images(long id, boolean cover) throws IOException {
        if (cover) {
            List<Art> exact = queryImages(
                    "grids/game/" + id + "?types=static&mimes=image/png,image/jpeg&nsfw=false&epilepsy=false&dimensions=600x900",
                    true);
            if (!exact.isEmpty()) return exact;
            return queryImages(
                    "grids/game/" + id + "?types=static&mimes=image/png,image/jpeg&nsfw=false&epilepsy=false",
                    true);
        }
        return queryImages(
                "heroes/game/" + id + "?types=static&mimes=image/png,image/jpeg&nsfw=false&epilepsy=false",
                false);
    }

    private List<Art> queryImages(String path, boolean sortVertical) throws IOException {
        List<Art> images = new ArrayList<>();
        for (var row : get(path)) {
            String url = ManifestParser.str(row, "url");
            if (isOfficialCdnUrl(url)
                    && row.get("width") instanceof Number w
                    && row.get("height") instanceof Number h
                    && w.intValue() > 0
                    && h.intValue() > 0) {
                images.add(new Art(url, w.intValue(), h.intValue()));
            }
            if (images.size() == 24) break;
        }
        if (sortVertical && images.size() > 1) {
            images.sort(Comparator
                    .comparing((Art a) -> a.width() == 600 && a.height() == 900 ? 0 : (a.height() > a.width() ? 1 : 2))
                    .thenComparingDouble(a -> Math.abs(((double) a.width() / a.height()) - (2.0 / 3.0))));
        }
        return images.size() > 12 ? List.copyOf(images.subList(0, 12)) : List.copyOf(images);
    }

    public static Map<String, Long> loadVerifiedCatalog() {
        Map<String, Long> existing = cachedCatalog;
        if (existing != null) return existing;
        Map<String, Long> out = new LinkedHashMap<>();
        try (InputStream in = GridDb.class.getResourceAsStream("/catalog/steamgriddb-verified.json")) {
            if (in != null) {
                String json = new String(in.readNBytes(64 * 1024), StandardCharsets.UTF_8);
                for (var entry : ManifestParser.json(json).entrySet()) {
                    if (entry.getValue() instanceof Number n && n.longValue() > 0) {
                        out.put(entry.getKey(), n.longValue());
                    }
                }
            }
        } catch (IOException ignored) {
        }
        Map<String, Long> frozen = Map.copyOf(out);
        cachedCatalog = frozen;
        return frozen;
    }
}
