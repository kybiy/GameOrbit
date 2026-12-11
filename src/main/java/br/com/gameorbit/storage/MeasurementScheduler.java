package br.com.gameorbit.storage;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Runs folder measurements in the background with fixed limits:
 * <ul>
 *   <li>at most {@code threads} measurements at once (low-priority daemon threads);</li>
 *   <li>at most {@code perVolume} at once on the same volume, so a hard disk is never asked to seek
 *       between several folders;</li>
 *   <li>one job per key: submitting a game that is already queued or running does nothing, so
 *       refreshes never overlap;</li>
 *   <li>a bounded queue ({@value #MAX_QUEUE} jobs);</li>
 *   <li>{@link #setPaused(boolean) paused} while the window is minimized or in the tray: running walks
 *       are cancelled and put back at the front of the queue, nothing starts until it resumes.</li>
 * </ul>
 * Jobs check their cancellation flag between directories ({@link DirectorySizer}).
 */
public final class MeasurementScheduler implements AutoCloseable {
    static final int MAX_QUEUE = 4000;

    /** One measurement; must return promptly with a CANCELLED status once {@code cancelled} is true. */
    public interface Job {
        StorageMeasurement run(BooleanSupplier cancelled);
    }

    private record Pending(String key, String volume, Job job) {}

    private static final class Running {
        final Pending pending;
        final AtomicBoolean cancel = new AtomicBoolean();
        volatile boolean requeue;

        Running(Pending pending) {
            this.pending = pending;
        }
    }

    private final int threads, perVolume;
    private final ExecutorService pool;
    private final Consumer<StorageMeasurement> onDone;
    private final Deque<Pending> queue = new ArrayDeque<>();
    private final Map<String, Running> running = new LinkedHashMap<>();
    private final Map<String, Integer> perVolumeRunning = new HashMap<>();
    private final List<Runnable> idleListeners = new CopyOnWriteArrayList<>();
    private boolean paused, closed;

    public MeasurementScheduler(int threads, int perVolume, Consumer<StorageMeasurement> onDone) {
        if (threads < 1 || perVolume < 1) throw new IllegalArgumentException("limits must be positive");
        this.threads = threads;
        this.perVolume = perVolume;
        this.onDone = onDone;
        this.pool = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "gameorbit-storage");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
    }

    /** @return false when the key is already queued or running, the queue is full, or the scheduler closed */
    public synchronized boolean submit(String key, String volume, Job job) {
        if (closed || running.containsKey(key) || queued(key) || queue.size() >= MAX_QUEUE) return false;
        queue.addLast(new Pending(key, volume == null ? "" : volume.toLowerCase(Locale.ROOT), job));
        dispatch();
        return true;
    }

    private boolean queued(String key) {
        for (Pending p : queue) if (p.key.equals(key)) return true;
        return false;
    }

    /** Pausing cancels running walks and keeps them queued; resuming starts the queue again. */
    public synchronized void setPaused(boolean value) {
        if (paused == value) return;
        paused = value;
        if (paused) {
            for (Running r : running.values()) {
                r.requeue = true;
                r.cancel.set(true);
            }
        } else {
            dispatch();
        }
    }

    public synchronized boolean paused() {
        return paused;
    }

    /** Drops the queue and cancels running walks (their results are discarded). */
    public synchronized void cancelAll() {
        queue.clear();
        for (Running r : running.values()) {
            r.requeue = false;
            r.cancel.set(true);
        }
    }

    /** Drops the queued jobs whose key matches and cancels the running ones (their results are discarded). */
    public synchronized int cancelMatching(java.util.function.Predicate<String> keys) {
        int n = 0;
        for (Iterator<Pending> it = queue.iterator(); it.hasNext(); ) {
            if (keys.test(it.next().key)) {
                it.remove();
                n++;
            }
        }
        for (Map.Entry<String, Running> e : running.entrySet()) {
            if (keys.test(e.getKey())) {
                e.getValue().requeue = false;
                e.getValue().cancel.set(true);
                n++;
            }
        }
        return n;
    }

    public synchronized boolean busy() {
        return !running.isEmpty() || !queue.isEmpty();
    }

    public synchronized Set<String> activeKeys() {
        Set<String> out = new LinkedHashSet<>(running.keySet());
        for (Pending p : queue) out.add(p.key);
        return out;
    }

    public synchronized int runningCount() {
        return running.size();
    }

    public synchronized int queuedCount() {
        return queue.size();
    }

    /** Called (on a worker thread) every time the scheduler becomes idle. */
    public void onIdle(Runnable listener) {
        idleListeners.add(listener);
    }

    private void dispatch() {
        if (paused || closed) return;
        Iterator<Pending> it = queue.iterator();
        while (running.size() < threads && it.hasNext()) {
            Pending p = it.next();
            if (perVolumeRunning.getOrDefault(p.volume, 0) >= perVolume) continue;
            it.remove();
            Running r = new Running(p);
            running.put(p.key, r);
            perVolumeRunning.merge(p.volume, 1, Integer::sum);
            try {
                pool.execute(() -> execute(r));
            } catch (RejectedExecutionException e) {
                running.remove(p.key);
                perVolumeRunning.merge(p.volume, -1, Integer::sum);
                return;
            }
        }
    }

    private void execute(Running r) {
        StorageMeasurement result = null;
        try {
            result = r.pending.job.run(r.cancel::get);
        } catch (RuntimeException e) {
            result = null;
        } finally {
            boolean idle;
            boolean deliver;
            synchronized (this) {
                running.remove(r.pending.key);
                perVolumeRunning.merge(r.pending.volume, -1, Integer::sum);
                boolean cancelled = r.cancel.get();
                if (cancelled && r.requeue && !closed) queue.addFirst(r.pending);
                deliver = !cancelled && result != null;
                dispatch();
                idle = running.isEmpty() && queue.isEmpty();
            }
            if (deliver && onDone != null) {
                try {
                    onDone.accept(result);
                } catch (RuntimeException ignored) {
                    // a listener failure must not stop the scheduler
                }
            }
            if (idle) idleListeners.forEach(Runnable::run);
        }
    }

    @Override public void close() {
        synchronized (this) {
            closed = true;
            cancelAll();
        }
        pool.shutdownNow();
    }

    /** Waits until nothing is queued or running (tests and the measurement script). */
    public boolean awaitIdle(long timeout, TimeUnit unit) throws InterruptedException {
        long end = System.nanoTime() + unit.toNanos(timeout);
        while (System.nanoTime() < end) {
            synchronized (this) {
                if (running.isEmpty() && (queue.isEmpty() || paused)) return true;
            }
            Thread.sleep(10);
        }
        return false;
    }
}
