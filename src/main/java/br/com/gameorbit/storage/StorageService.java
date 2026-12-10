package br.com.gameorbit.storage;

import br.com.gameorbit.Game;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Facade of the Storage page: resolves install folders, reads platform sizes, reuses cached walks and
 * schedules the remaining folders on {@link MeasurementScheduler}. All methods are safe to call from the
 * JavaFX thread: {@link #refresh} only reads manifests and file system totals (no folder walk), walks run
 * on the scheduler's threads and listeners are told on those threads.
 *
 * <p>Size policy: Steam and Epic games use the size their manifest records (fast, no walk) unless the
 * user asks to measure the folder; other games are walked once and then served from the cache until it
 * expires or the user refreshes.
 */
public final class StorageService implements AutoCloseable {
    private final VolumeService volumes;
    private final InstallPathResolver resolver;
    private final ManifestSizes manifests;
    private final Supplier<DirectorySizer> sizers;
    private final MeasurementCache cache;
    private final Clock clock;
    private final MeasurementScheduler scheduler;
    private final Map<String, StorageMeasurement> measurements = new ConcurrentHashMap<>();
    private final Set<String> walkRequested = ConcurrentHashMap.newKeySet();
    private final Map<String, StorageMeasurement> cacheMeasurements = new ConcurrentHashMap<>();
    private volatile Supplier<List<GraphicsCache>> cacheSource = List::of;
    private volatile List<GraphicsCache> lastCaches = List.of();
    private volatile Supplier<List<BreakdownLocator.Entry>> breakdownSource = List::of;
    private final Map<String, StorageMeasurement> folderMeasurements = new ConcurrentHashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private final AtomicLong walks = new AtomicLong(), walkMillis = new AtomicLong(), walkedFiles = new AtomicLong();
    private volatile List<StorageVolume> lastVolumes = List.of();
    private volatile Instant lastRefresh;
    private volatile Logger logger = (level, text) -> {};

    /** Minimal logging hook (the app passes its sanitized logger). */
    public interface Logger {
        void log(String level, String text);
    }

    public StorageService(VolumeService volumes, InstallPathResolver resolver, ManifestSizes manifests,
                          Supplier<DirectorySizer> sizers, MeasurementCache cache, Clock clock, int threads, int perVolume) {
        this.volumes = volumes;
        this.resolver = resolver;
        this.manifests = manifests;
        this.sizers = sizers;
        this.cache = cache;
        this.clock = clock;
        this.scheduler = new MeasurementScheduler(threads, perVolume, this::finished);
        this.scheduler.onIdle(this::idle);
    }

    /** Real system services; two measuring threads, one per volume. */
    public static StorageService system(Path dataDir) {
        VolumeService v = VolumeService.system();
        return new StorageService(v, InstallPathResolver.system(v), ManifestSizes.system(), DirectorySizer::system,
                MeasurementCache.inDataDir(dataDir), Clock.systemUTC(), 2, 1);
    }

    /** Same, with the graphics cache folders of this computer (environment variables and Steam libraries). */
    public static StorageService systemWithCaches(Path dataDir) {
        StorageService s = system(dataDir);
        s.cacheSource(() -> GraphicsCacheLocator.discover(System::getenv, SteamLibraries.find(br.com.gameorbit.SteamDetector.steamRoots())));
        s.breakdownSource(() -> BreakdownLocator.discover(System::getenv, br.com.gameorbit.SteamDetector.steamRoots()));
        return s;
    }

    /** Where graphics cache folders come from (tests pass fixtures; the app uses {@link GraphicsCacheLocator}). */
    /** Folders of the detailed analysis (tests pass fixtures; the app uses {@link BreakdownLocator}). */
    public void breakdownSource(Supplier<List<BreakdownLocator.Entry>> source) {
        breakdownSource = source == null ? List::of : source;
    }

    /** Known folders of the detailed analysis; touches the file system (existence checks), so call off the UI thread. */
    public List<BreakdownLocator.Entry> discoverBreakdown() {
        try {
            return List.copyOf(breakdownSource.get());
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    public void cacheSource(Supplier<List<GraphicsCache>> source) {
        cacheSource = source == null ? List::of : source;
    }

    public void logger(Logger value) {
        logger = value == null ? (level, text) -> {} : value;
    }

    public void addListener(Runnable listener) {
        listeners.add(listener);
    }

    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    /**
     * Re-reads volumes and manifests and schedules folders without a fresh size.
     *
     * @param force true to walk every folder again, ignoring the cache (manifest sizes are re-read)
     */
    public synchronized void refresh(Collection<Game> games, boolean force) {
        Instant now = clock.instant();
        manifests.reset();
        List<StorageVolume> vols = new ArrayList<>(volumes.volumes());
        Set<String> known = new HashSet<>();
        for (StorageVolume v : vols) known.add(v.id().toLowerCase(Locale.ROOT));
        Set<String> present = new HashSet<>();
        for (Game g : games) {
            if (g == null || !g.installed()) continue;
            present.add(g.id());
            InstallPathResolver.Resolution r = resolver.resolve(g);
            if (!r.ok()) {
                String dir = r.directory() == null ? "" : r.directory().toString();
                String vol = r.directory() == null || r.status() == InstallPathResolver.Status.NETWORK ? ""
                        : volumes.volumeFor(r.directory()).map(StorageVolume::id).orElse("");
                measurements.put(g.id(), StorageMeasurement.without(g.id(), dir, vol, map(r.status()), now));
                continue;
            }
            Path dir = r.directory();
            Optional<StorageVolume> vol = volumes.volumeFor(dir);
            if (vol.isPresent() && known.add(vol.get().id().toLowerCase(Locale.ROOT))) vols.add(vol.get()); // folder mount
            String volumeId = vol.map(StorageVolume::id).orElse("");
            Optional<ManifestSizes.Size> manifest = manifests.size(g, dir);
            String stamp = manifest.map(ManifestSizes.Size::stamp).orElse("");
            Optional<StorageMeasurement> cached = force ? Optional.empty() : cache.get(g.id(), dir.toString(), stamp, now);
            if (cached.isPresent() && cached.get().volumeId().equalsIgnoreCase(volumeId)) {
                measurements.put(g.id(), cached.get());
                continue;
            }
            if (manifest.isPresent() && !walkRequested.contains(g.id())) {
                ManifestSizes.Size s = manifest.get();
                measurements.put(g.id(), new StorageMeasurement(g.id(), dir.toString(), volumeId, s.bytes(), -1, false, 0,
                        s.platform().equals("steam") ? StorageMeasurement.Source.STEAM_MANIFEST : StorageMeasurement.Source.EPIC_MANIFEST,
                        now, s.settled() ? StorageMeasurement.Accuracy.EXACT : StorageMeasurement.Accuracy.ESTIMATE,
                        StorageMeasurement.Status.MEASURED, s.stamp()));
                continue;
            }
            StorageMeasurement previous = measurements.get(g.id());
            if (previous == null || !previous.hasSize() || !previous.installDir().equalsIgnoreCase(dir.toString())) {
                measurements.put(g.id(), StorageMeasurement.without(g.id(), dir.toString(), volumeId, StorageMeasurement.Status.PENDING, now));
            }
            schedule(g.id(), dir, vol.orElse(null), stamp);
        }
        measurements.keySet().removeIf(id -> !present.contains(id));
        vols.sort(Comparator.comparing(StorageVolume::id, String.CASE_INSENSITIVE_ORDER));
        lastVolumes = List.copyOf(vols);
        lastRefresh = now;
        notifyListeners();
    }

    /** Walks this game's folder now (also for Steam/Epic, whose manifest size it then replaces). */
    public void remeasure(Game game) {
        if (game == null || !game.installed()) return;
        walkRequested.add(game.id());
        cache.remove(game.id());
        InstallPathResolver.Resolution r = resolver.resolve(game);
        if (!r.ok()) {
            refresh(List.of(game), false);
            return;
        }
        Optional<StorageVolume> vol = volumes.volumeFor(r.directory());
        String stamp = manifests.size(game, r.directory()).map(ManifestSizes.Size::stamp).orElse("");
        measurements.compute(game.id(), (id, old) -> old != null && old.hasSize() ? old
                : StorageMeasurement.without(id, r.directory().toString(), vol.map(StorageVolume::id).orElse(""),
                StorageMeasurement.Status.PENDING, clock.instant()));
        schedule(game.id(), r.directory(), vol.orElse(null), stamp);
        notifyListeners();
    }

    // ---- arbitrary folders (detailed breakdown and largest folders) -----------------------------

    /** Key prefix of folder measurements; never a game id. */
    public static final String FOLDER_PREFIX = "folder:";

    public static boolean isFolderId(String id) {
        return id != null && id.startsWith(FOLDER_PREFIX);
    }

    /** Stable key of a folder in {@link #folderMeasurements()} (lower-case backslash path). */
    public static String folderId(Path dir) {
        return FOLDER_PREFIX + dir.toString().replace('/', '\\').toLowerCase(Locale.ROOT);
    }

    /**
     * Measures these folders on the shared background scheduler (explicit user action only). A folder with
     * a fresh cached size is not walked again unless {@code force}; one that is already queued or running
     * is not queued twice. Never follows links ({@link DirectorySizer}); read only.
     */
    public synchronized void measureFolders(Collection<Path> dirs, boolean force) {
        Instant now = clock.instant();
        for (Path dir : dirs) {
            String id = folderId(dir);
            Optional<StorageVolume> vol = volumes.volumeFor(dir);
            String volumeId = vol.map(StorageVolume::id).orElse("");
            Optional<StorageMeasurement> cached = force ? Optional.empty() : cache.get(id, dir.toString(), "", now);
            if (cached.isPresent() && cached.get().volumeId().equalsIgnoreCase(volumeId)) {
                folderMeasurements.put(id, cached.get());
                continue;
            }
            StorageMeasurement previous = folderMeasurements.get(id);
            if (previous == null || !previous.hasSize()) {
                folderMeasurements.put(id, StorageMeasurement.without(id, dir.toString(), volumeId, StorageMeasurement.Status.PENDING, now));
            }
            schedule(id, dir, vol.orElse(null), "");
        }
        notifyListeners();
    }

    /** Stops the folder scan; sizes already known are kept, the rest is marked cancelled. */
    public void cancelFolderScan() {
        scheduler.cancelMatching(StorageService::isFolderId);
        folderMeasurements.replaceAll((id, m) -> m.status() == StorageMeasurement.Status.PENDING
                || m.status() == StorageMeasurement.Status.MEASURING ? m.withStatus(StorageMeasurement.Status.CANCELLED) : m);
        notifyListeners();
    }

    public Map<String, StorageMeasurement> folderMeasurements() {
        return Map.copyOf(folderMeasurements);
    }

    /** Folder measurements queued or running. */
    public int folderJobs() {
        int n = 0;
        for (String key : scheduler.activeKeys()) if (isFolderId(key)) n++;
        return n;
    }

    /**
     * Looks for graphics cache folders and schedules the ones without a fresh size. Touches the file
     * system (existence checks and one directory listing per Steam library): call it off the JavaFX
     * thread. Folders are walked on the same background scheduler as games and served from the same
     * cache, so nothing is measured twice within the cache's lifetime unless {@code force} is set.
     */
    public synchronized void refreshCaches(boolean force) {
        Instant now = clock.instant();
        List<GraphicsCache> found;
        try {
            found = List.copyOf(cacheSource.get());
        } catch (RuntimeException e) {
            found = List.of();
        }
        Set<String> ids = new HashSet<>();
        for (GraphicsCache c : found) {
            ids.add(c.id());
            Optional<StorageVolume> vol = volumes.volumeFor(c.directory());
            String volumeId = vol.map(StorageVolume::id).orElse("");
            Optional<StorageMeasurement> cached = force ? Optional.empty() : cache.get(c.id(), c.directory().toString(), "", now);
            if (cached.isPresent() && cached.get().volumeId().equalsIgnoreCase(volumeId)) {
                cacheMeasurements.put(c.id(), cached.get());
                continue;
            }
            StorageMeasurement previous = cacheMeasurements.get(c.id());
            if (previous == null || !previous.hasSize()) {
                cacheMeasurements.put(c.id(), StorageMeasurement.without(c.id(), c.directory().toString(), volumeId,
                        StorageMeasurement.Status.PENDING, now));
            }
            schedule(c.id(), c.directory(), vol.orElse(null), "");
        }
        cacheMeasurements.keySet().removeIf(id -> !ids.contains(id));
        lastCaches = found;
        notifyListeners();
    }

    /** Stops the cache scan: queued folders are dropped and running walks are cancelled; known sizes stay. */
    public void cancelCacheScan() {
        scheduler.cancelMatching(GraphicsCache::isCacheId);
        cacheMeasurements.replaceAll((id, m) -> m.status() == StorageMeasurement.Status.PENDING
                || m.status() == StorageMeasurement.Status.MEASURING ? m.withStatus(StorageMeasurement.Status.CANCELLED) : m);
        notifyListeners();
    }

    public List<GraphicsCache> graphicsCaches() {
        return lastCaches;
    }

    public Map<String, StorageMeasurement> cacheMeasurements() {
        return Map.copyOf(cacheMeasurements);
    }

    /** True while a graphics cache folder is queued or being measured. */
    /** Graphics cache folders queued or being measured. */
    public int cacheJobs() {
        int n = 0;
        for (String key : scheduler.activeKeys()) if (GraphicsCache.isCacheId(key)) n++;
        return n;
    }

    public boolean cacheScanBusy() {
        for (String key : scheduler.activeKeys()) if (GraphicsCache.isCacheId(key)) return true;
        return false;
    }

    private void schedule(String gameId, Path dir, StorageVolume vol, String stamp) {
        String volumeId = vol == null ? "" : vol.id();
        long cluster = vol == null ? 0 : vol.blockSize();
        boolean dedupe = vol != null && vol.ntfs();
        scheduler.submit(gameId, volumeId, cancelled -> {
            long start = System.nanoTime();
            DirectorySizer.Result res = sizers.get().measure(dir, cluster, dedupe, cancelled);
            long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            if (res.outcome() != DirectorySizer.Outcome.CANCELLED) {
                walks.incrementAndGet();
                walkMillis.addAndGet(ms);
                walkedFiles.addAndGet(res.files());
            }
            return toMeasurement(gameId, dir.toString(), volumeId, res, stamp, clock.instant());
        });
    }

    static StorageMeasurement toMeasurement(String gameId, String dir, String volumeId, DirectorySizer.Result res,
                                            String stamp, Instant now) {
        return switch (res.outcome()) {
            case COMPLETE, PARTIAL -> new StorageMeasurement(gameId, dir, volumeId, res.logicalBytes(), res.allocatedBytes(),
                    res.allocatedExact(), res.files(), StorageMeasurement.Source.DISK_WALK, now,
                    res.outcome() == DirectorySizer.Outcome.PARTIAL ? StorageMeasurement.Accuracy.PARTIAL : StorageMeasurement.Accuracy.EXACT,
                    res.outcome() == DirectorySizer.Outcome.PARTIAL ? StorageMeasurement.Status.PARTIAL : StorageMeasurement.Status.MEASURED,
                    stamp);
            case ACCESS_DENIED -> StorageMeasurement.without(gameId, dir, volumeId, StorageMeasurement.Status.INACCESSIBLE, now);
            case NOT_FOUND -> StorageMeasurement.without(gameId, dir, volumeId, StorageMeasurement.Status.NOT_FOUND, now);
            case CANCELLED -> StorageMeasurement.without(gameId, dir, volumeId, StorageMeasurement.Status.CANCELLED, now);
            case FAILED -> StorageMeasurement.without(gameId, dir, volumeId, StorageMeasurement.Status.FAILED, now);
        };
    }

    private void finished(StorageMeasurement m) {
        if (m.status() == StorageMeasurement.Status.CANCELLED) return;
        if (GraphicsCache.isCacheId(m.gameId())) cacheMeasurements.computeIfPresent(m.gameId(), (id, old) -> m);
        else if (isFolderId(m.gameId())) folderMeasurements.computeIfPresent(m.gameId(), (id, old) -> m);
        else measurements.computeIfPresent(m.gameId(), (id, old) -> m);
        if (m.hasSize()) cache.put(m);
        else cache.remove(m.gameId());
        if (!m.hasSize()) logger.log("warn", "Storage: " + m.status() + " for " + m.gameId());
        notifyListeners();
    }

    private void idle() {
        try {
            cache.flush();
        } catch (IOException | RuntimeException e) {
            logger.log("warn", "Storage cache not saved: " + e.getClass().getSimpleName());
        }
        notifyListeners();
    }

    private void notifyListeners() {
        for (Runnable r : listeners) {
            try {
                r.run();
            } catch (RuntimeException ignored) {
                // a page listener must not stop measurements
            }
        }
    }

    static StorageMeasurement.Status map(InstallPathResolver.Status s) {
        return switch (s) {
            case NOT_INSTALLED -> StorageMeasurement.Status.NOT_INSTALLED;
            case NO_PATH -> StorageMeasurement.Status.NO_PATH;
            case NETWORK -> StorageMeasurement.Status.NETWORK;
            case TOO_BROAD -> StorageMeasurement.Status.TOO_BROAD;
            case NOT_FOUND -> StorageMeasurement.Status.NOT_FOUND;
            case OK -> StorageMeasurement.Status.PENDING;
        };
    }

    public List<StorageVolume> volumes() {
        return lastVolumes;
    }

    public Map<String, StorageMeasurement> measurements() {
        return Map.copyOf(measurements);
    }

    public Set<String> busyGames() {
        Set<String> out = new LinkedHashSet<>();
        for (String key : scheduler.activeKeys()) if (!GraphicsCache.isCacheId(key) && !isFolderId(key)) out.add(key);
        return out;
    }

    public boolean busy() {
        return scheduler.busy();
    }

    /** Folder walks running right now (queued ones excluded): zero once a pause has stopped them. */
    public int walksRunning() {
        return scheduler.runningCount();
    }

    public void setPaused(boolean paused) {
        scheduler.setPaused(paused);
    }

    public boolean paused() {
        return scheduler.paused();
    }

    public Instant lastRefresh() {
        return lastRefresh;
    }

    /** Walk statistics of this session: walks finished, total time, files read. */
    public long[] walkStats() {
        return new long[]{walks.get(), walkMillis.get(), walkedFiles.get()};
    }

    public boolean awaitIdle(long timeout, TimeUnit unit) throws InterruptedException {
        return scheduler.awaitIdle(timeout, unit);
    }

    @Override public void close() {
        scheduler.close();
        try {
            cache.flush();
        } catch (IOException | RuntimeException ignored) {
        }
    }
}
