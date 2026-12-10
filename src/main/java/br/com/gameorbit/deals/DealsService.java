package br.com.gameorbit.deals;

import br.com.gameorbit.NetworkPolicy;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Loads the Deals feed on demand and remembers the last good copy.
 *
 * <p>Nothing runs before the Deals page asks: the service has no timer and its single worker thread is
 * created on the first {@link #load(boolean)}. An automatic load (page opened) is skipped while the data is
 * younger than {@link #MIN_AUTOMATIC_INTERVAL}; only "Refresh" forces one, and never two at a time. A failed
 * or offline refresh falls back to the cached copy of the same source, which is then flagged stale.
 */
public final class DealsService implements AutoCloseable {
    public static final Duration MIN_AUTOMATIC_INTERVAL = Duration.ofMinutes(15);

    public enum Status {
        /** No feed source is configured. */
        NOT_CONFIGURED,
        /** First load in progress, nothing to show yet. */
        LOADING,
        /** Fresh data from the configured source. */
        OK,
        /** The source failed or the app is offline: showing the last good copy. */
        CACHED,
        /** The source failed and there is no cached copy. */
        ERROR
    }

    /** Why the last refresh failed; each value has a translated text ({@code deals.problem.<name>}). */
    public enum Problem { NONE, INVALID_SOURCE, OFFLINE, NOT_FOUND, NETWORK, INVALID_JSON, UNSUPPORTED_SCHEMA, INVALID_STRUCTURE, WRONG_REGION, TOO_LARGE }

    /**
     * Snapshot shown by the page.
     *
     * @param lastSuccess when the shown data was last fetched successfully (null if never)
     * @param loading     a refresh is running (the current data stays visible meanwhile)
     */
    public record State(Status status, DealsFeed feed, Instant lastSuccess, Problem problem, boolean loading,
                        boolean remote) {
        /** Data should carry an "outdated" hint: cached after a failure, or past the feed's own validity. */
        public boolean stale(Instant now) {
            if (feed == null) return false;
            return status == Status.CACHED || feed.expiredAt(now);
        }
    }

    private final Supplier<String> configuredSource;
    private final FeedCache cache;
    private final Clock clock;
    private final Consumer<Runnable> ui;
    private final Supplier<ExecutorService> executorFactory;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private volatile State state = new State(Status.LOADING, null, null, Problem.NONE, false, false);
    /** Modified time and size of the local feed file as last read (empty for remote sources or before the first read). */
    private volatile String readSignature = "";
    private volatile Instant lastAttempt;
    private volatile String loadedSource;
    private ExecutorService executor;
    private BiConsumer<String, String> log = (level, text) -> {};
    private boolean closed;

    /**
     * @param configuredSource current feed setting (read on every load, so a change applies at the next refresh)
     * @param ui               runs listener notifications (JavaFX: {@code Platform::runLater})
     */
    public DealsService(Supplier<String> configuredSource, FeedCache cache, Clock clock, Consumer<Runnable> ui) {
        this(configuredSource, cache, clock, ui, () -> Executors.newSingleThreadExecutor(
                Thread.ofPlatform().daemon().name("gameorbit-deals").priority(Thread.MIN_PRIORITY).factory()));
    }

    DealsService(Supplier<String> configuredSource, FeedCache cache, Clock clock, Consumer<Runnable> ui,
                 Supplier<ExecutorService> executorFactory) {
        this.configuredSource = configuredSource;
        this.cache = cache;
        this.clock = clock;
        this.ui = ui;
        this.executorFactory = executorFactory;
    }

    public static DealsService inDataDir(Path data, Supplier<String> configuredSource, Consumer<Runnable> ui) {
        return new DealsService(configuredSource, FeedCache.inDataDir(data), Clock.systemUTC(), ui);
    }

    public void logger(BiConsumer<String, String> log) {
        this.log = log == null ? (l, t) -> {} : log;
    }

    public State state() {
        return state;
    }

    public void addListener(Runnable r) {
        listeners.add(r);
    }

    public void removeListener(Runnable r) {
        listeners.remove(r);
    }

    /**
     * Runs small background work (giveaway thumbnails) on the same single worker thread, so the Deals page
     * never adds more than one thread. Ignored after {@link #close()}.
     */
    public void background(Runnable job) {
        ExecutorService ex;
        synchronized (this) {
            if (closed) return;
            if (executor == null) executor = executorFactory.get();
            ex = executor;
        }
        try {
            ex.execute(job);
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // closing
        }
    }

    /** True once the worker thread exists (it is created by the first load only). */
    public synchronized boolean started() {
        return executor != null;
    }

    /**
     * Starts a refresh in the background.
     *
     * @param manual "Refresh" button: ignores the minimum interval (still never two loads at once)
     * @return false when nothing was started
     */
    public boolean load(boolean manual) {
        String configured = configuredSource.get();
        State s = state;
        if (s.loading()) return false;
        Instant now = clock.instant();
        boolean sameSource = configured.equals(loadedSource);
        if (!manual && sameSource && lastAttempt != null && s.status() != Status.ERROR
                && Duration.between(lastAttempt, now).compareTo(MIN_AUTOMATIC_INTERVAL) < 0) return false;
        if (configured.isBlank()) {
            // Nothing configured: answered here, without starting the worker thread or touching the disk.
            synchronized (this) {
                if (closed) return false;
            }
            lastAttempt = now;
            publish(refresh(configured));
            return true;
        }
        ExecutorService ex;
        synchronized (this) {
            if (closed) return false;
            if (executor == null) executor = executorFactory.get();
            ex = executor;
        }
        lastAttempt = now;
        publish(new State(sameSource ? s.status() : Status.LOADING, sameSource ? s.feed() : null,
                sameSource ? s.lastSuccess() : null, Problem.NONE, true, s.remote()));
        ex.execute(() -> publish(refresh(configured)));
        return true;
    }

    /** One refresh, on the worker thread. Never throws. */
    State refresh(String configured) {
        loadedSource = configured;
        Optional<FeedSource> source = FeedSource.of(configured);
        readSignature = source.filter(s -> s instanceof FeedSource.FileSource).map(s -> signature(((FeedSource.FileSource) s).file())).orElse("");
        if (source.isEmpty()) {
            return new State(Status.NOT_CONFIGURED, null, null, configured.isBlank() ? Problem.NONE : Problem.INVALID_SOURCE, false, false);
        }
        FeedSource src = source.get();
        Optional<FeedCache.Entry> cached = cache.read(src.id());
        Problem problem;
        if (src.remote() && NetworkPolicy.offline()) {
            problem = Problem.OFFLINE;
        } else {
            try {
                FeedSource.Fetch fetch = src.fetch(cached.map(FeedCache.Entry::etag).orElse(null));
                Instant now = clock.instant();
                if (fetch.body() == null && cached.isPresent()) { // 304 Not Modified
                    DealsFeed feed = FeedParser.parse(cached.get().body());
                    tryCache(() -> cache.touch(src.id(), now, fetch.etag()));
                    return new State(Status.OK, feed, now, Problem.NONE, false, src.remote());
                }
                DealsFeed feed = FeedParser.parse(fetch.body());
                tryCache(() -> cache.write(fetch.body(), src.id(), now, fetch.etag()));
                log.accept("info", "Feed loaded: " + feed.prices().size() + " prices, " + feed.giveaways().size()
                        + " giveaways (schema " + feed.schemaVersion() + ")");
                return new State(Status.OK, feed, now, Problem.NONE, false, src.remote());
            } catch (FeedParser.FeedException e) {
                problem = Problem.valueOf(e.reason().name());
                log.accept("warn", "Feed refused: " + e.reason() + " - " + e.getMessage());
            } catch (java.io.FileNotFoundException | java.nio.file.NoSuchFileException e) {
                problem = Problem.NOT_FOUND;
                log.accept("warn", "Feed source not found");
            } catch (IOException | RuntimeException e) {
                problem = Problem.NETWORK;
                log.accept("warn", "Feed refresh failed: " + e.getClass().getSimpleName());
            }
        }
        if (cached.isPresent()) {
            try {
                DealsFeed feed = FeedParser.parse(cached.get().body());
                return new State(Status.CACHED, feed, cached.get().lastSuccess(), problem, false, src.remote());
            } catch (FeedParser.FeedException e) {
                log.accept("warn", "Cached feed unreadable: " + e.reason());
            }
        }
        return new State(Status.ERROR, null, null, problem, false, src.remote());
    }

    /** True when the configured source is a local file (the only kind the Deals page watches). No disk access. */
    public boolean watchesLocalFile() {
        return FeedSource.of(configuredSource.get()).filter(s -> s instanceof FeedSource.FileSource).isPresent();
    }

    /**
     * Reloads when the local feed file changed since it was last read: one cheap file attribute check (modified
     * time and size), no watcher thread. A file that is missing for a moment (replaced by the generator) counts
     * as unchanged, and a new file that turns out invalid keeps the last good copy on screen (see {@link #refresh}).
     * Safe to call from any thread; a refresh already running is never interrupted.
     *
     * @return true when a reload was started
     */
    public boolean reloadIfLocalChanged() {
        if (state.loading()) return false;
        Optional<FeedSource> source = FeedSource.of(configuredSource.get());
        if (source.isEmpty() || !(source.get() instanceof FeedSource.FileSource file)) return false;
        String now = signature(file.file());
        if (now.isEmpty() || now.equals(readSignature)) return false;
        return load(true);
    }

    static String signature(Path file) {
        try {
            java.nio.file.attribute.BasicFileAttributes a = java.nio.file.Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class);
            return a.lastModifiedTime().toMillis() + ":" + a.size();
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    private interface IoAction {
        void run() throws IOException;
    }

    private void tryCache(IoAction action) {
        try {
            action.run();
        } catch (IOException e) {
            log.accept("warn", "Feed cache not written: " + e.getClass().getSimpleName());
        }
    }

    private void publish(State s) {
        state = s;
        ui.accept(() -> listeners.forEach(Runnable::run));
    }

    @Override public synchronized void close() {
        closed = true;
        if (executor != null) executor.shutdownNow();
    }
}
