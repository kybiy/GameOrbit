package br.com.gameorbit.ui;

import br.com.gameorbit.Game;
import br.com.gameorbit.GridDb;
import br.com.gameorbit.ManifestParser;
import br.com.gameorbit.NetworkPolicy;
import br.com.gameorbit.service.update.AppVersion;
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

import static br.com.gameorbit.ui.ArtworkHttp.MAX_IMAGE_BYTES;
import static br.com.gameorbit.ui.ArtworkHttp.hasMinimumDimensions;

/**
 * Artwork orchestrator: memory cache of decoded images, request de-duplication and the order of
 * sources (custom file, disk cache, launcher files, Steam CDN, Steam Store search, SteamGridDB).
 * Downloads and validation live in {@link ArtworkHttp}, the disk cache in {@link ArtworkDiskCache} and
 * launcher-provided files in {@link LocalArtworkFinder}.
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

    private static final int MAX_ATTEMPTS_PER_SOURCE = 2;
    private static final int MAX_JSON_BYTES = 2 * 1024 * 1024;
    private static final long MAX_PIXELS = 32_000_000L;


    private final ArtworkDiskCache disk;
    private final LocalArtworkFinder localFinder;
    private final HttpClient httpClient;
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(
            3, 3, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(),
            Thread.ofPlatform().daemon().name("gameorbit-art-", 0).factory());
    private static final class Request {
        final List<Consumer<Image>> viewers = new ArrayList<>();
        final List<Runnable> missViewers = new ArrayList<>();
        Future<?> work;
        volatile boolean cancelled;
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
    /** Beta 6: the name the user gave the game (edited details), searched before the detected one. */
    private volatile java.util.function.Function<Game, String> titleFunction = Game::name;
    private long decodedBytes;
    private final ReadOnlyBooleanWrapper background = new ReadOnlyBooleanWrapper();

    public Artwork(Path data) {
        this(data, ArtworkHttp::get);
    }

    public Artwork(Path data, HttpClient httpClient) {
        this.disk = new ArtworkDiskCache(data.resolve("cache"));
        this.localFinder = new LocalArtworkFinder(() -> steamRootsSupplier.get());
        this.httpClient = Objects.requireNonNull(httpClient);
    }

    public void setGridDbKeySupplier(Supplier<String> supplier) {
        this.gridDbKeySupplier = supplier == null ? () -> "" : supplier;
    }

    public void setTitleFunction(java.util.function.Function<Game, String> f) {
        titleFunction = f == null ? Game::name : f;
    }

    private int score(Game g, String candidate) {
        String title = titleFunction.apply(g);
        int detected = TitleNormalizer.scoreMatch(g.name(), candidate);
        return title == null || title.equals(g.name()) ? detected : Math.max(detected, TitleNormalizer.scoreMatch(title, candidate));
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
        return load(g, kind, local, width, show, null);
    }

    private static String imageCacheKey(Game g, Kind kind, String custom, int width) {
        if (!custom.isBlank() && !GridDb.isOfficialCdnUrl(custom)) {
            Path p = safePath(custom);
            if (p != null) return "file/" + kind + "/" + width + "/" + p;
        }
        return g.id() + "/" + kind + "/" + width + "/" + custom;
    }

    /** Fast synchronous lookup of an already-decoded image in the memory cache (FX thread). */
    public Image cached(Game g, Kind kind, String local, int width) {
        if (closed || g == null) return null;
        String custom = local == null ? "" : local.strip();
        return images.get(imageCacheKey(g, kind, custom, width));
    }

    /**
     * Like {@link #load(Game, Kind, String, int, Consumer)}, and {@code onMiss} runs (on the FX thread) when no image exists.
     * Public for the Deals page, which shows small official Steam images of catalog games (same cache, limits and offline rule).
     *
     * @return cancels this viewer (the download stops when no viewer is left)
     */
    public Runnable load(Game g, Kind kind, String local, int width, Consumer<Image> show, Runnable onMiss) {
        if (closed) return () -> {};
        String custom = local == null ? "" : local.strip();
        String cacheKey = imageCacheKey(g, kind, custom, width);
        String missKey = g.id() + "/" + kind + "/" + width + "/" + custom;
        Image hit = images.get(cacheKey);
        if (hit != null) {
            show.accept(hit);
            return () -> {};
        }
        if (misses.getOrDefault(missKey, Instant.EPOCH).isAfter(Instant.now())) {
            if (onMiss != null) onMiss.run();
            return () -> {};
        }
        Request request = pending.computeIfAbsent(cacheKey, k -> new Request());
        request.viewers.add(show);
        if (onMiss != null) request.missViewers.add(onMiss);
        if (request.work == null) {
            request.work = pool.submit(() -> {
                if (closed || request.cancelled || Thread.currentThread().isInterrupted()) return;
                Image result = resolve(g, kind, custom, width);
                if (!closed && !request.cancelled) Platform.runLater(() -> finish(cacheKey, missKey, request, result));
            });
        }
        return () -> {
            request.viewers.remove(show);
            if (onMiss != null) request.missViewers.remove(onMiss);
            if (request.viewers.isEmpty() && pending.remove(cacheKey, request)) {
                request.cancelled = true;
                if (request.work != null) {
                    request.work.cancel(true);
                    if (request.work instanceof Runnable r) pool.remove(r);
                }
            }
        };
    }

    private void finish(String cacheKey, String missKey, Request request, Image image) {
        if (!pending.remove(cacheKey, request) || closed) return;
        if (image == null) {
            misses.put(missKey, Instant.now().plusSeconds(300));
            for (var viewer : List.copyOf(request.missViewers)) viewer.run();
        } else {
            if (!background.get()) {
                Image previous = images.put(cacheKey, image);
                decodedBytes += bytes(image) - (previous == null ? 0 : bytes(previous));
                while (decodedBytes > 16L * 1024 * 1024 && !images.isEmpty())
                    decodedBytes -= bytes(images.pollFirstEntry().getValue());
            }
            for (var viewer : List.copyOf(request.viewers)) viewer.accept(image);
        }
        request.viewers.clear();
        request.missViewers.clear();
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
            images.keySet().removeIf(k -> k.startsWith(prefix) || k.startsWith("file/" + kind + "/"));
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
                if (k.startsWith("file/")) return true;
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
                    Image img = decodeFile(p, kind, width);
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
                try {
                    Image cached = decodeFile(cacheFile, kind, width);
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
            LocalArtworkFinder.LocalAssetResult localAsset = localFinder.find(g, kind);
            if (localAsset != null && localAsset.bytes() != null) {
                Image localImg = decode(localAsset.bytes(), kind, width);
                if (localImg != null) {
                    safeStore(cacheFile, localAsset.bytes());
                    record(diagKey, g, kind, g.id(), localAsset.source(), "HIT_LOCAL", false, 0, localAsset.detail());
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
        return disk.fileFor(g, kind, custom);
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

        for (String query : TitleNormalizer.searchQueries(g, titleFunction.apply(g))) {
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
                    int score = score(g, candName);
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

        for (String query : TitleNormalizer.searchQueries(g, titleFunction.apply(g))) {
            try {
                for (GridDb.Match m : db.search(query)) {
                    int score = score(g, m.name());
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

    private Image decodeFile(Path p, Kind kind, int width) throws IOException {
        long size = Files.size(p);
        if (size <= 0 || size > MAX_IMAGE_BYTES) return null;
        if (closed || Thread.currentThread().isInterrupted()) return null;
        int decodeWidth;
        try (var input = javax.imageio.ImageIO.createImageInputStream(p.toFile())) {
            if (input == null) return null;
            decodeWidth = readDecodeWidth(input, kind, width);
        }
        if (decodeWidth <= 0 || closed || Thread.currentThread().isInterrupted()) return null;
        try (InputStream in = new BufferedInputStream(Files.newInputStream(p), 16384)) {
            Image image = new Image(in, decodeWidth, 0, true, true);
            return image.isError() ? null : image;
        }
    }

    private static int readDecodeWidth(javax.imageio.stream.ImageInputStream input, Kind kind, int width) throws IOException {
        var readers = javax.imageio.ImageIO.getImageReaders(input);
        if (!readers.hasNext()) return -1;
        var reader = readers.next();
        try {
            reader.setInput(input);
            String fmt = reader.getFormatName().toLowerCase(Locale.ROOT);
            if (!Set.of("png", "jpeg").contains(fmt)) return -1;
            long pixels = (long) reader.getWidth(0) * reader.getHeight(0);
            if (pixels <= 0 || pixels > MAX_PIXELS) return -1;
            int sourceW = reader.getWidth(0), sourceH = reader.getHeight(0);
            double targetH = kind == Kind.COVER ? width * 1.5 : width * 0.375;
            double cropScale = Math.max((double) width / sourceW, targetH / sourceH);
            double maxScale = Math.min((kind == Kind.COVER ? 384.0 : 1280.0) / sourceW,
                    (kind == Kind.COVER ? 576.0 : 480.0) / sourceH);
            return Math.max(1, (int) Math.ceil(sourceW * Math.min(1, Math.min(cropScale, maxScale))));
        } finally {
            reader.dispose();
        }
    }

    private Image decode(byte[] bytes, Kind kind, int width) throws IOException {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_IMAGE_BYTES) return null;
        int decodeWidth;
        try (var input = new javax.imageio.stream.MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            decodeWidth = readDecodeWidth(input, kind, width);
        }
        if (decodeWidth <= 0) return null;
        var in = new ByteArrayInputStream(bytes);
        Image image = new Image(in, decodeWidth, 0, true, true);
        return image.isError() ? null : image;
    }

    private void safeStore(Path file, byte[] bytes) {
        disk.safeStore(file, bytes);
    }

    public void limit(int mb) {
        disk.limitMb(mb);
        pool.execute(() -> {
            try {
                disk.trim(disk.limitMb());
            } catch (IOException ignored) {
            }
        });
    }

    public void trim(int mb) throws IOException {
        disk.trim(mb);
    }

    public void retry() {
        misses.clear();
        images.clear();
        decodedBytes = 0;
    }

    public Path cacheDirectory() {
        return disk.directory();
    }

    public int limitMb() {
        return disk.limitMb();
    }

    public long cacheSizeBytes() { return disk.sizeBytes(); }

    @Override
    public void close() {
        closed = true;
        pool.shutdownNow();
        runOnFxIfStarted(() -> { pending.clear(); images.clear(); decodedBytes = 0; });
    }

    private static void addIfPresent(List<String> list, String value) {
        if (value != null && !value.isBlank()) list.add(value);
    }

    static Path safePath(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return Path.of(raw.strip()).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            return null;
        }
    }
}
