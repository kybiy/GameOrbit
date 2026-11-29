package br.com.gameshelf.ui;

import br.com.gameshelf.Game;
import br.com.gameshelf.GridDb;
import br.com.gameshelf.ManifestParser;
import br.com.gameshelf.NetworkPolicy;
import br.com.gameshelf.service.update.AppVersion;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.scene.image.Image;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Multi-source asynchronous artwork resolver and bounded disk/RAM cache.
 * All file access, decoding, and network calls run off the JavaFX Application Thread.
 */
public final class Artwork implements AutoCloseable {
    public enum Kind { COVER, BANNER }

    public record LookupRecord(
            Instant timestamp,
            String gameId,
            String gameName,
            Kind kind,
            String identifier,
            String source,
            String result,
            boolean cacheUsed,
            int httpStatus,
            String reason
    ) {}

    public record HttpPayload(int statusCode, String contentType, byte[] body) {}

    @FunctionalInterface
    public interface HttpClient {
        HttpPayload get(String url) throws IOException;
    }

    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int READ_TIMEOUT_MS = 10000;
    private static final int MAX_ATTEMPTS_PER_SOURCE = 2;
    private static final int MAX_REDIRECTS = 3;
    private static final int MAX_IMAGE_BYTES = 12 * 1024 * 1024;
    private static final int MAX_JSON_BYTES = 2 * 1024 * 1024;
    private static final long MAX_PIXELS = 32_000_000L;

    private static final Set<String> ALLOWED_HOSTS = Set.of(
            "cdn.steamgriddb.com",
            "cdn2.steamgriddb.com",
            "www.steamgriddb.com",
            "shared.fastly.steamstatic.com",
            "shared.akamai.steamstatic.com",
            "cdn.akamai.steamstatic.com",
            "cdn.cloudflare.steamstatic.com",
            "steamcdn-a.akamaihd.net",
            "store.steampowered.com"
    );

    private final Path cache;
    private final HttpClient httpClient;
    private final ExecutorService pool = Executors.newFixedThreadPool(
            3, Thread.ofPlatform().daemon().name("gameorbit-art-", 0).factory());
    private static final class Request {
        final List<Consumer<Image>> viewers = new ArrayList<>();
        Future<?> work;
    }
    private final Map<String, Request> pending = new HashMap<>();
    // Serialize resolution of the same disk asset across display sizes and explicit batch lookups.
    private final Object[] assetLocks = Stream.generate(Object::new).limit(32).toArray(Object[]::new);
    private volatile boolean closed;
    private final Map<String, Instant> misses = new ConcurrentHashMap<>();
    private final LinkedHashMap<String, Image> images = new LinkedHashMap<>(32, .75f, true);
    private final Map<String, LookupRecord> diagnostics = new ConcurrentHashMap<>();
    private final Map<String, Long> gridRateLimitedUntilMs = new ConcurrentHashMap<>();

    private volatile Supplier<String> gridDbKeySupplier = () -> "";
    private volatile Supplier<List<Path>> steamRootsSupplier = List::of;
    private long decodedBytes;
    private final ReadOnlyBooleanWrapper background = new ReadOnlyBooleanWrapper();
    private volatile int limitMb = 256;
    private volatile long diskBytes = -1;
    private static final java.util.regex.Pattern CACHE_NAME = java.util.regex.Pattern.compile(
            "(?:[0-9]+-(?:COVER|BANNER)|(?:art-)?[a-f0-9-]{36})\\.jpg");

    public Artwork(Path data) {
        this(data, Artwork::defaultHttpGet);
    }

    public Artwork(Path data, HttpClient httpClient) {
        this.cache = data.resolve("cache");
        this.httpClient = Objects.requireNonNull(httpClient);
    }

    public void setGridDbKeySupplier(Supplier<String> supplier) {
        this.gridDbKeySupplier = supplier == null ? () -> "" : supplier;
    }

    public void setSteamRootsSupplier(Supplier<List<Path>> supplier) {
        this.steamRootsSupplier = supplier == null ? List::of : supplier;
    }

    public void background(boolean hidden) {
        background.set(hidden);
        if (hidden) {
            images.clear();
            decodedBytes = 0;
        }
    }

    ReadOnlyBooleanProperty backgroundProperty() { return background.getReadOnlyProperty(); }

    private static long bytes(Image image) {
        return (long) image.getWidth() * (long) image.getHeight() * 4;
    }

    public void load(Game g, Kind kind, String local, Consumer<Image> show) {
        load(g, kind, local, kind == Kind.COVER ? 384 : 1280, show);
    }

    Runnable load(Game g, Kind kind, String local, int width, Consumer<Image> show) {
        if (closed) return () -> {};
        String custom = local == null ? "" : local.strip();
        String key = g.id() + "/" + kind + "/" + width + "/" + custom;
        Image hit = images.get(key);
        if (hit != null) {
            show.accept(hit);
            return () -> {};
        }
        if (misses.getOrDefault(key, Instant.EPOCH).isAfter(Instant.now())) return () -> {};
        Request request = pending.computeIfAbsent(key, k -> new Request());
        request.viewers.add(show);
        if (request.work == null) {
            request.work = pool.submit(() -> {
                Image result = resolve(g, kind, custom, width);
                if (!closed) Platform.runLater(() -> finish(key, request, result));
            });
        }
        return () -> {
            request.viewers.remove(show);
            if (request.viewers.isEmpty() && pending.remove(key, request)) request.work.cancel(true);
        };
    }

    private void finish(String key, Request request, Image image) {
        if (!pending.remove(key, request) || closed) return;
        if (image == null) {
            misses.put(key, Instant.now().plusSeconds(300));
        } else {
            if (!background.get()) {
                Image previous = images.put(key, image);
                decodedBytes += bytes(image) - (previous == null ? 0 : bytes(previous));
                while (decodedBytes > 16L * 1024 * 1024 && !images.isEmpty())
                    decodedBytes -= bytes(images.pollFirstEntry().getValue());
            }
            for (var viewer : List.copyOf(request.viewers)) viewer.accept(image);
        }
        request.viewers.clear();
    }

    public Image resolveNow(Game g, Kind kind, String custom) {
        return resolve(g, kind, custom == null ? "" : custom.strip(), kind == Kind.COVER ? 384 : 1280);
    }

    private Image resolve(Game g, Kind kind, String custom, int width) {
        Object lock = assetLocks[Math.floorMod(cacheFileFor(g, kind, custom).hashCode(), assetLocks.length)];
        synchronized (lock) {
            if (closed || Thread.currentThread().isInterrupted()) return null;
            return read(g, kind, custom, width);
        }
    }

    public boolean hasCachedOrCustom(Game g, Kind kind, String custom) {
        if (custom != null && !custom.isBlank()) {
            return true;
        }
        Path file = cacheFileFor(g, kind, "");
        if (Files.isRegularFile(file)) {
            try {
                if (Files.size(file) > 0) return true;
            } catch (IOException ignored) {
            }
        }
        LookupRecord rec = diagnostics.get(g.id() + "/" + kind);
        return rec != null && rec.result().startsWith("HIT");
    }

    public void clearMiss(String gameId, Kind kind) {
        if (gameId == null) return;
        String prefix = gameId + "/" + kind + "/";
        misses.keySet().removeIf(k -> k.startsWith(prefix));
        runOnFxIfStarted(() -> {
            images.keySet().removeIf(k -> k.startsWith(prefix));
            recomputeDecodedBytes();
        });
    }

    public void clearMissesFor(Collection<String> gameIds) {
        if (gameIds == null || gameIds.isEmpty()) return;
        Set<String> ids = new HashSet<>(gameIds);
        misses.keySet().removeIf(k -> {
            int slash = k.indexOf('/');
            return slash > 0 && ids.contains(k.substring(0, slash));
        });
        runOnFxIfStarted(() -> {
            images.keySet().removeIf(k -> {
                int slash = k.indexOf('/');
                return slash > 0 && ids.contains(k.substring(0, slash));
            });
            recomputeDecodedBytes();
        });
    }

    private static void runOnFxIfStarted(Runnable action) {
        if (Platform.isFxApplicationThread()) {
            action.run();
            return;
        }
        try {
            Platform.runLater(action);
        } catch (IllegalStateException ignored) {
            // Headless unit test without JavaFX toolkit started
        }
    }

    private void recomputeDecodedBytes() {
        long sum = 0;
        for (Image img : images.values()) sum += bytes(img);
        decodedBytes = sum;
    }

    public List<LookupRecord> diagnosticRecords() {
        List<LookupRecord> list = new ArrayList<>(diagnostics.values());
        list.sort(Comparator.comparing(LookupRecord::gameName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(LookupRecord::kind));
        return List.copyOf(list);
    }

    private Image read(Game g, Kind kind, String custom, int width) {
        String diagKey = g.id() + "/" + kind;
        int lastHttp = 0;
        List<String> notes = new ArrayList<>();

        try {
            // 1. User custom artwork (local file or explicit catalog URL)
            boolean catalog = GridDb.isOfficialCdnUrl(custom);
            if (!custom.isBlank() && !catalog) {
                Path p = safePath(custom);
                if (p != null && Files.isRegularFile(p)) {
                    byte[] bytes = readBoundedImageFile(p);
                    Image img = decode(bytes, kind, width);
                    if (img != null) {
                        record(diagKey, g, kind, custom, "Local custom file", "HIT_CUSTOM", false, 0, "User-configured artwork");
                        return img;
                    }
                    notes.add("Custom local file invalid or corrupted");
                } else {
                    notes.add("Custom local file missing");
                }
            }

            // 2. Valid disk cache
            Path cacheFile = cacheFileFor(g, kind, custom);
            if (Files.isRegularFile(cacheFile)) {
                try (InputStream in = Files.newInputStream(cacheFile)) {
                    Image cached = decode(in.readNBytes(MAX_IMAGE_BYTES + 1), kind, width);
                    if (cached != null) {
                        record(diagKey, g, kind, cacheFile.getFileName().toString(),
                                "Disk cache", catalog ? "HIT_CUSTOM" : "HIT_CACHE", true, 0, "Loaded from persistent cache");
                        return cached;
                    }
                } catch (IOException ignored) {
                }
            }

            // Explicit SteamGridDB selection by user
            if (catalog) {
                DownloadResult dl = fetchAndCacheImage(custom, kind, cacheFile, width);
                if (dl.image != null) {
                    record(diagKey, g, kind, custom, "SteamGridDB (custom selection)", "HIT_CUSTOM", false, dl.httpStatus, "Downloaded selected catalog artwork");
                    return dl.image;
                }
                if (dl.httpStatus != 0) lastHttp = dl.httpStatus;
                record(diagKey, g, kind, custom, "SteamGridDB (custom selection)", "GENERIC_FALLBACK", false, lastHttp, dl.error);
                return null;
            }

            // 3. Local launcher assets (Steam librarycache / Xbox UWP Assets)
            LocalAssetResult localAsset = findLocalLauncherAsset(g, kind);
            if (localAsset != null && localAsset.bytes != null) {
                Image localImg = decode(localAsset.bytes, kind, width);
                if (localImg != null) {
                    safeStore(cacheFile, localAsset.bytes);
                    record(diagKey, g, kind, g.id(), localAsset.source, "HIT_LOCAL", false, 0, localAsset.detail);
                    return localImg;
                }
            }

            // Respect offline policy before touching network sources
            if (NetworkPolicy.offline()) {
                record(diagKey, g, kind, g.id(), "Offline", "GENERIC_FALLBACK", false, 0, "Offline mode enabled");
                return null;
            }

            // 4. Official Steam CDN & Steam Store API
            if (g.id().matches("steam:[0-9]+")) {
                String appId = g.id().substring("steam:".length());
                SteamFetchResult steamRes = fetchSteamByAppId(appId, kind, cacheFile, width);
                if (steamRes.httpStatus != 0) lastHttp = steamRes.httpStatus;
                if (steamRes.image != null) {
                    record(diagKey, g, kind, "steam:" + appId, steamRes.source, "HIT_STEAM", false, steamRes.httpStatus, steamRes.detail);
                    return steamRes.image;
                }
                notes.add(steamRes.detail);
            } else {
                SteamFetchResult crossRes = fetchCrossPlatformViaSteamStore(g, kind, cacheFile, width);
                if (crossRes.httpStatus != 0) lastHttp = crossRes.httpStatus;
                if (crossRes.image != null) {
                    record(diagKey, g, kind, crossRes.identifier, crossRes.source, "HIT_STEAM_STORE", false, crossRes.httpStatus, crossRes.detail);
                    return crossRes.image;
                }
                if (!crossRes.detail.isBlank()) notes.add(crossRes.detail);
            }

            // 5. Optional SteamGridDB fallback (only if user configured an API key)
            String apiKey = GridDb.cleanKey(gridDbKeySupplier.get());
            if (apiKey.isBlank()) {
                notes.add("SteamGridDB key not configured");
            } else {
                long blockedUntil = gridRateLimitedUntilMs.getOrDefault("global", 0L);
                if (System.currentTimeMillis() < blockedUntil) {
                    notes.add("SteamGridDB rate-limited (HTTP 429 cooldown)");
                    lastHttp = 429;
                } else {
                    SteamFetchResult gridRes = fetchFromSteamGridDb(g, kind, apiKey, cacheFile, width);
                    if (gridRes.httpStatus != 0) lastHttp = gridRes.httpStatus;
                    if (gridRes.image != null) {
                        record(diagKey, g, kind, gridRes.identifier, "SteamGridDB", "HIT_STEAMGRIDDB", false, gridRes.httpStatus, gridRes.detail);
                        return gridRes.image;
                    }
                    if (!gridRes.detail.isBlank()) notes.add(gridRes.detail);
                }
            }

            String reason = notes.isEmpty() ? "No artwork source returned a valid image" : String.join("; ", notes);
            record(diagKey, g, kind, g.id(), "Generic fallback", "GENERIC_FALLBACK", false, lastHttp, reason);
            return null;
        } catch (Exception e) {
            notes.add(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            record(diagKey, g, kind, g.id(), "Generic fallback", "GENERIC_FALLBACK", false, lastHttp, String.join("; ", notes));
            return null;
        }
    }

    private void record(String key, Game g, Kind kind, String identifier, String source,
                        String result, boolean cacheUsed, int httpStatus, String reason) {
        diagnostics.put(key, new LookupRecord(
                Instant.now(), g.id(), g.name(), kind,
                identifier, source, result, cacheUsed, httpStatus, reason
        ));
    }

    private Path cacheFileFor(Game g, Kind kind, String custom) {
        if (GridDb.isOfficialCdnUrl(custom)) {
            return cache.resolve(UUID.nameUUIDFromBytes(custom.getBytes(StandardCharsets.UTF_8)) + ".jpg");
        }
        if (g.id().matches("steam:[0-9]+")) {
            return cache.resolve(g.id().substring(6) + "-" + kind + ".jpg");
        }
        return cache.resolve("art-" + UUID.nameUUIDFromBytes((g.id() + "-" + kind).getBytes(StandardCharsets.UTF_8)) + ".jpg");
    }

    private record LocalAssetResult(String source, byte[] bytes, String detail) {}

    private LocalAssetResult findLocalLauncherAsset(Game g, Kind kind) {
        if (g.id().matches("steam:[0-9]+")) {
            String appId = g.id().substring("steam:".length());
            List<String> preferredNames = kind == Kind.COVER
                    ? List.of("library_600x900.jpg", "library_capsule.jpg", "header.jpg", "library_header.jpg")
                    : List.of("library_hero.jpg", "library_header.jpg", "header.jpg");

            for (Path steamRoot : steamRootsSupplier.get()) {
                if (steamRoot == null) continue;
                Path libCache = steamRoot.resolve("appcache").resolve("librarycache");
                if (!Files.isDirectory(libCache)) continue;

                // Direct & hashed subdirs inside appcache/librarycache/<appId> (depth <= 2)
                Path appDir = libCache.resolve(appId);
                if (Files.isDirectory(appDir)) {
                    for (String targetName : preferredNames) {
                        Path match = findFileShallow(appDir, targetName, 2);
                        if (match != null) {
                            byte[] bytes = readBoundedImageFile(match);
                            if (bytes != null) {
                                return new LocalAssetResult("Steam local librarycache", bytes, match.getFileName().toString());
                            }
                        }
                    }
                }
                // Flat legacy librarycache/<appId>_library_600x900.jpg
                for (String targetName : preferredNames) {
                    Path flat = libCache.resolve(appId + "_" + targetName);
                    if (Files.isRegularFile(flat)) {
                        byte[] bytes = readBoundedImageFile(flat);
                        if (bytes != null) {
                            return new LocalAssetResult("Steam local librarycache", bytes, flat.getFileName().toString());
                        }
                    }
                }
            }
        }

        // Xbox / Store local package assets (shallow depth <= 1 inside Assets / Images)
        if (g.id().startsWith("xbox:") && !g.folder().isBlank()) {
            Path folder = safePath(g.folder());
            if (folder != null && Files.isDirectory(folder)) {
                Path best = null;
                long bestSize = 10_000L;
                for (String sub : List.of("Assets", "Images", "")) {
                    Path dir = sub.isEmpty() ? folder : folder.resolve(sub);
                    if (!Files.isDirectory(dir)) continue;
                    try (DirectoryStream<Path> files = Files.newDirectoryStream(dir)) {
                        for (Path f : files) {
                            if (!Files.isRegularFile(f)) continue;
                            String fn = f.getFileName().toString().toLowerCase(Locale.ROOT);
                            if (!(fn.endsWith(".png") || fn.endsWith(".jpg") || fn.endsWith(".jpeg"))) continue;
                            if (fn.contains("badge") || fn.contains("small") || fn.contains("tiny")) continue;
                            long size = Files.size(f);
                            if (size > bestSize && size <= MAX_IMAGE_BYTES) {
                                byte[] bytes = readBoundedImageFile(f);
                                if (bytes != null && hasMinimumDimensions(bytes, 150, 150)) {
                                    best = f;
                                    bestSize = size;
                                }
                            }
                        }
                    } catch (IOException ignored) {
                    }
                }
                if (best != null) {
                    byte[] bytes = readBoundedImageFile(best);
                    if (bytes != null) {
                        return new LocalAssetResult("Microsoft Store local assets", bytes, best.getFileName().toString());
                    }
                }
            }
        }
        return null;
    }

    private static Path findFileShallow(Path dir, String exactFileName, int maxDepth) {
        Path direct = dir.resolve(exactFileName);
        if (Files.isRegularFile(direct)) return direct;
        try (Stream<Path> walk = Files.walk(dir, maxDepth)) {
            return walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().equalsIgnoreCase(exactFileName))
                    .findFirst()
                    .orElse(null);
        } catch (IOException e) {
            return null;
        }
    }

    private static byte[] readBoundedImageFile(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            byte[] bytes = in.readNBytes(MAX_IMAGE_BYTES + 1);
            return bytes.length > MAX_IMAGE_BYTES ? null : bytes;
        } catch (IOException e) {
            return null;
        }
    }

    private record SteamFetchResult(String identifier, String source, Image image, int httpStatus, String detail) {}
    private record DownloadResult(Image image, int httpStatus, String error) {}

    private SteamFetchResult fetchSteamByAppId(String appId, Kind kind, Path cacheFile, int width) {
        List<String> assets = kind == Kind.COVER
                ? List.of("library_600x900.jpg", "library_capsule.jpg")
                : List.of("library_hero.jpg", "header.jpg");

        int lastHttp = 0;
        for (String asset : assets) {
            String url = "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/" + appId + "/" + asset;
            DownloadResult dl = fetchAndCacheImage(url, kind, cacheFile, width);
            if (dl.httpStatus != 0) lastHttp = dl.httpStatus;
            if (dl.image != null) {
                return new SteamFetchResult("steam:" + appId, "Steam CDN", dl.image, dl.httpStatus, asset);
            }
        }

        // Fallback to Steam Store appdetails for games using hashed CDN asset paths
        try {
            HttpPayload jsonPayload = getWithRetry("https://store.steampowered.com/api/appdetails?appids=" + appId);
            lastHttp = jsonPayload.statusCode;
            if (jsonPayload.statusCode == 200 && jsonPayload.body.length > 0 && jsonPayload.body.length <= MAX_JSON_BYTES) {
                Map<String, Object> root = ManifestParser.json(new String(jsonPayload.body, StandardCharsets.UTF_8));
                Map<String, Object> entry = ManifestParser.map(root.get(appId));
                if (Boolean.TRUE.equals(entry.get("success"))) {
                    Map<String, Object> data = ManifestParser.map(entry.get("data"));
                    List<String> urls = new ArrayList<>();
                    if (kind == Kind.COVER) {
                        addIfPresent(urls, ManifestParser.str(data, "header_image"));
                        addIfPresent(urls, ManifestParser.str(data, "capsule_image"));
                    } else {
                        addIfPresent(urls, ManifestParser.str(data, "background_raw"));
                        addIfPresent(urls, ManifestParser.str(data, "header_image"));
                    }
                    for (String candidateUrl : urls) {
                        DownloadResult dl = fetchAndCacheImage(candidateUrl, kind, cacheFile, width);
                        if (dl.httpStatus != 0) lastHttp = dl.httpStatus;
                        if (dl.image != null) {
                            return new SteamFetchResult("steam:" + appId, "Steam Store appdetails", dl.image, dl.httpStatus, "Resolved hashed store image");
                        }
                    }
                }
            }
        } catch (IOException e) {
            return new SteamFetchResult("steam:" + appId, "Steam Store appdetails", null, lastHttp, "Steam CDN/Store HTTP " + lastHttp);
        }
        return new SteamFetchResult("steam:" + appId, "Steam CDN", null, lastHttp, "Steam CDN returned HTTP " + lastHttp);
    }

    private SteamFetchResult fetchCrossPlatformViaSteamStore(Game g, Kind kind, Path cacheFile, int width) {
        int lastHttp = 0;
        String bestAppId = null;
        String bestName = "";
        int bestScore = 0;

        for (String query : TitleNormalizer.searchQueries(g)) {
            try {
                String encoded = URLEncoder.encode(query, StandardCharsets.UTF_8);
                String url = "https://store.steampowered.com/api/storesearch/?term=" + encoded + "&l=english&cc=US";
                HttpPayload res = getWithRetry(url);
                lastHttp = res.statusCode;
                if (res.statusCode != 200 || res.body.length == 0 || res.body.length > MAX_JSON_BYTES) continue;

                Map<String, Object> json = ManifestParser.json(new String(res.body, StandardCharsets.UTF_8));
                if (!(json.get("items") instanceof List<?> items)) continue;

                for (Object itemObj : items) {
                    Map<String, Object> item = ManifestParser.map(itemObj);
                    if (!(item.get("id") instanceof Number idNum)) continue;
                    String candName = ManifestParser.str(item, "name");
                    int score = TitleNormalizer.scoreMatch(g.name(), candName);
                    if (score > bestScore) {
                        bestScore = score;
                        bestAppId = Long.toString(idNum.longValue());
                        bestName = candName;
                    }
                }
                if (bestScore >= 95) break;
            } catch (IOException ignored) {
            }
        }

        if (bestAppId == null || bestScore < 80) {
            return new SteamFetchResult(g.id(), "Steam Store search", null, lastHttp, "No verified match on Steam Store");
        }
        SteamFetchResult fetched = fetchSteamByAppId(bestAppId, kind, cacheFile, width);
        return new SteamFetchResult(
                "steam:" + bestAppId,
                fetched.image != null ? "Steam Store (matched: " + bestName + ")" : "Steam Store search",
                fetched.image,
                fetched.httpStatus,
                fetched.image != null ? "Matched Steam AppID " + bestAppId : fetched.detail
        );
    }

    private SteamFetchResult fetchFromSteamGridDb(Game g, Kind kind, String apiKey, Path cacheFile, int width) {
        GridDb db = new GridDb(apiKey);
        int lastHttp = 0;
        Long verifiedId = GridDb.loadVerifiedCatalog().get(g.id());
        if (verifiedId != null) {
            SteamFetchResult verifiedResult = downloadSteamGridDbArts(db, verifiedId, g.name(), "catalog", kind, cacheFile, width);
            if (verifiedResult.image != null || verifiedResult.httpStatus == 401 || verifiedResult.httpStatus == 403 || verifiedResult.httpStatus == 429) {
                return verifiedResult;
            }
            if (verifiedResult.httpStatus != 0) lastHttp = verifiedResult.httpStatus;
        }

        long bestGridGameId = -1;
        String bestName = "";
        int bestScore = 0;
        String usedEndpoint = "/api/v2/search/autocomplete";

        for (String query : TitleNormalizer.searchQueries(g)) {
            try {
                for (GridDb.Match m : db.search(query)) {
                    int score = TitleNormalizer.scoreMatch(g.name(), m.name());
                    if (score > bestScore) {
                        bestScore = score;
                        bestGridGameId = m.id();
                        bestName = m.name();
                    }
                }
                if (bestScore >= 95) break;
            } catch (GridDb.GridDbException ge) {
                lastHttp = ge.statusCode();
                if (ge.statusCode() == 429) {
                    gridRateLimitedUntilMs.put("global", System.currentTimeMillis() + 60_000L);
                    return new SteamFetchResult(g.id(), "SteamGridDB", null, 429,
                            "keyLoaded=true, endpoint=" + usedEndpoint + ", http=429, error=" + ge.getMessage());
                }
                if (ge.statusCode() == 401 || ge.statusCode() == 403) {
                    return new SteamFetchResult(g.id(), "SteamGridDB", null, ge.statusCode(),
                            "keyLoaded=true, endpoint=" + usedEndpoint + ", http=" + ge.statusCode() + ", error=" + ge.getMessage());
                }
            } catch (IOException ignored) {
            }
        }

        if (bestGridGameId < 0 || bestScore < 80) {
            return new SteamFetchResult(g.id(), "SteamGridDB", null, lastHttp,
                    "keyLoaded=true, endpoint=" + usedEndpoint + ", gameId=none, reason=No verified match");
        }
        return downloadSteamGridDbArts(db, bestGridGameId, bestName, "autocomplete", kind, cacheFile, width);
    }

    private SteamFetchResult downloadSteamGridDbArts(
            GridDb db, long gameId, String matchedName, String matchMethod, Kind kind, Path cacheFile, int width) {
        String gridEndpoint = "/api/v2/" + (kind == Kind.COVER ? "grids" : "heroes") + "/game/" + gameId;
        int lastHttp = 0;
        try {
            List<GridDb.Art> arts = db.images(gameId, kind == Kind.COVER);
            String lastDlErr = "none";
            for (GridDb.Art art : arts) {
                DownloadResult dl = fetchAndCacheImage(art.url(), kind, cacheFile, width);
                if (dl.httpStatus != 0) lastHttp = dl.httpStatus;
                if (dl.image != null) {
                    boolean cached = Files.isRegularFile(cacheFile);
                    return new SteamFetchResult(
                            "sgdb:" + gameId,
                            "SteamGridDB (" + matchMethod + ")",
                            dl.image,
                            dl.httpStatus,
                            "keyLoaded=true, endpoint=" + gridEndpoint + ", gameId=" + gameId
                                    + " (" + matchedName + "), grids=" + arts.size()
                                    + ", cached=" + cached);
                }
                if (!dl.error.isBlank()) lastDlErr = dl.error;
            }
            return new SteamFetchResult(
                    "sgdb:" + gameId,
                    "SteamGridDB (" + matchMethod + ")",
                    null,
                    lastHttp,
                    "keyLoaded=true, endpoint=" + gridEndpoint + ", gameId=" + gameId
                            + ", grids=" + arts.size() + ", error=" + lastDlErr);
        } catch (GridDb.GridDbException ge) {
            if (ge.statusCode() == 429) {
                gridRateLimitedUntilMs.put("global", System.currentTimeMillis() + 60_000L);
            }
            return new SteamFetchResult("sgdb:" + gameId, "SteamGridDB (" + matchMethod + ")", null, ge.statusCode(),
                    "keyLoaded=true, endpoint=" + gridEndpoint + ", gameId=" + gameId
                            + ", http=" + ge.statusCode() + ", error=" + ge.getMessage());
        } catch (IOException e) {
            return new SteamFetchResult("sgdb:" + gameId, "SteamGridDB (" + matchMethod + ")", null, lastHttp,
                    "keyLoaded=true, endpoint=" + gridEndpoint + ", gameId=" + gameId + ", error=lookup failed");
        }
    }

    private DownloadResult fetchAndCacheImage(String url, Kind kind, Path cacheFile, int width) {
        try {
            HttpPayload res = getWithRetry(url);
            if (res.statusCode != 200) {
                return new DownloadResult(null, res.statusCode, "HTTP " + res.statusCode);
            }
            if (res.contentType == null || !res.contentType.toLowerCase(Locale.ROOT).startsWith("image/")) {
                return new DownloadResult(null, res.statusCode, "Invalid content-type");
            }
            if (res.body.length == 0 || res.body.length > MAX_IMAGE_BYTES) {
                return new DownloadResult(null, res.statusCode, "Image size invalid or exceeded limit");
            }
            Image image = decode(res.body, kind, width);
            if (image == null) {
                return new DownloadResult(null, res.statusCode, "Image decoding failed or unsupported format");
            }
            safeStore(cacheFile, res.body);
            return new DownloadResult(image, res.statusCode, "");
        } catch (IOException e) {
            return new DownloadResult(null, 0, e.getMessage() == null ? "Network error" : e.getMessage());
        }
    }

    private HttpPayload getWithRetry(String url) throws IOException {
        IOException lastEx = null;
        HttpPayload lastPayload = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS_PER_SOURCE; attempt++) {
            if (closed || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Artwork request cancelled");
            NetworkPolicy.requireOnline();
            try {
                HttpPayload res = httpClient.get(url);
                if (res.statusCode == 200 || res.statusCode == 404 || res.statusCode == 401 || res.statusCode == 403 || res.statusCode == 429) {
                    return res;
                }
                lastPayload = res;
            } catch (IOException e) {
                lastEx = e;
            }
        }
        if (lastPayload != null) return lastPayload;
        throw lastEx != null ? lastEx : new IOException("Request failed");
    }

    private static HttpPayload defaultHttpGet(String initialUrl) throws IOException {
        String current = initialUrl;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            URI uri = URI.create(current);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || !isAllowedHost(uri.getHost())) {
                throw new IOException("Disallowed artwork URL host");
            }
            HttpURLConnection conn = (HttpURLConnection) uri.toURL().openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", "GameOrbit/" + AppVersion.CURRENT);
            try {
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400) {
                    String location = conn.getHeaderField("Location");
                    if (location == null || location.isBlank()) {
                        return new HttpPayload(code, conn.getContentType(), new byte[0]);
                    }
                    URI resolved = uri.resolve(location);
                    if (!"https".equalsIgnoreCase(resolved.getScheme()) || !isAllowedHost(resolved.getHost())) {
                        throw new IOException("Disallowed redirect host");
                    }
                    current = resolved.toString();
                    continue;
                }
                if (code != 200) {
                    return new HttpPayload(code, conn.getContentType(), new byte[0]);
                }
                try (InputStream in = conn.getInputStream()) {
                    byte[] body = in.readNBytes(MAX_IMAGE_BYTES + 1);
                    if (body.length > MAX_IMAGE_BYTES) {
                        return new HttpPayload(code, conn.getContentType(), new byte[0]);
                    }
                    return new HttpPayload(code, conn.getContentType(), body);
                }
            } finally {
                conn.disconnect();
            }
        }
        throw new IOException("Too many redirects");
    }

    private static boolean isAllowedHost(String host) {
        if (host == null) return false;
        String lower = host.toLowerCase(Locale.ROOT);
        return ALLOWED_HOSTS.contains(lower) || lower.endsWith(".steamstatic.com");
    }

    private static boolean hasMinimumDimensions(byte[] bytes, int minW, int minH) {
        try (var input = new javax.imageio.stream.MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = javax.imageio.ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return false;
            var reader = readers.next();
            try {
                reader.setInput(input);
                return reader.getWidth(0) >= minW && reader.getHeight(0) >= minH;
            } finally {
                reader.dispose();
            }
        } catch (IOException e) {
            return false;
        }
    }

    private Image decode(byte[] bytes, Kind kind, int width) throws IOException {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_IMAGE_BYTES) return null;
        int decodeWidth;
        try (var input = new javax.imageio.stream.MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = javax.imageio.ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return null;
            var reader = readers.next();
            try {
                reader.setInput(input);
                String fmt = reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!Set.of("png", "jpeg").contains(fmt)) return null;
                long pixels = (long) reader.getWidth(0) * reader.getHeight(0);
                if (pixels <= 0 || pixels > MAX_PIXELS) return null;
                int sourceW = reader.getWidth(0), sourceH = reader.getHeight(0);
                double targetH = kind == Kind.COVER ? width * 1.5 : width * 0.375;
                double cropScale = Math.max((double) width / sourceW, targetH / sourceH);
                double maxScale = Math.min((kind == Kind.COVER ? 384.0 : 1280.0) / sourceW,
                        (kind == Kind.COVER ? 576.0 : 480.0) / sourceH);
                decodeWidth = Math.max(1, (int) Math.ceil(sourceW * Math.min(1, Math.min(cropScale, maxScale))));
            } finally {
                reader.dispose();
            }
        }
        var in = new ByteArrayInputStream(bytes);
        Image image = new Image(in, decodeWidth, 0, true, true);
        return image.isError() ? null : image;
    }

    private void safeStore(Path file, byte[] bytes) {
        try {
            store(file, bytes);
        } catch (IOException ignored) {
        }
    }

    private synchronized void store(Path file, byte[] bytes) throws IOException {
        Files.createDirectories(cache);
        long previous = Files.isRegularFile(file) ? Files.size(file) : 0;
        Path tmp = Files.createTempFile(cache, "art-", ".tmp");
        try {
            Files.write(tmp, bytes);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
        if (diskBytes >= 0) diskBytes += bytes.length - previous;
        if (diskBytes < 0 || diskBytes > limitMb * 1024L * 1024L) trim(limitMb);
    }

    public void limit(int mb) {
        limitMb = mb;
        pool.execute(() -> {
            try {
                trim(limitMb);
            } catch (IOException ignored) {
            }
        });
    }

    public synchronized void trim(int mb) throws IOException {
        diskBytes = -1;
        if (!Files.isDirectory(cache)) { diskBytes = 0; return; }
        try (var entries = Files.list(cache)) {
            var files = entries.filter(f -> CACHE_NAME.matcher(f.getFileName().toString()).matches())
                    .map(Path::toFile)
                    .sorted(Comparator.comparingLong(File::lastModified).reversed())
                    .toList();
            long size = 0, kept = 0;
            for (var file : files) {
                long length = file.length();
                size += length;
                if (size > mb * 1024L * 1024L) Files.deleteIfExists(file.toPath());
                else kept += length;
            }
            diskBytes = kept;
        }
    }

    public void retry() {
        misses.clear();
        images.clear();
        decodedBytes = 0;
    }

    public Path cacheDirectory() {
        return cache;
    }

    public int limitMb() {
        return limitMb;
    }

    public long cacheSizeBytes() { return diskBytes; }

    @Override
    public void close() {
        closed = true;
        pool.shutdownNow();
        runOnFxIfStarted(() -> { pending.clear(); images.clear(); decodedBytes = 0; });
    }

    private static void addIfPresent(List<String> list, String value) {
        if (value != null && !value.isBlank()) list.add(value);
    }

    private static Path safePath(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return Path.of(raw.strip()).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            return null;
        }
    }
}
