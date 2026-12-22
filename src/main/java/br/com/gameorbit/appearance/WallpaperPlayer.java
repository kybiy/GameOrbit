package br.com.gameorbit.appearance;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntConsumer;
import java.util.function.LongSupplier;

/**
 * Plays decoded GIF frames by their own delays (Beta 6). One task is scheduled per frame change on one shared
 * daemon thread, so the JavaFX pulse is only woken when the picture really changes (no per-frame timer, no
 * AnimationTimer running at 60 Hz). Pausing cancels the scheduled task: nothing runs, decodes or renders while
 * paused, and the position inside the current frame is kept for the resume.
 *
 * <p>Pause reasons overlap: the animation resumes only when every reason has ended (for example, a game that
 * ends while the window is still minimized does not restart it).
 */
public final class WallpaperPlayer implements AutoCloseable {
    public enum Reason { USER, MINIMIZED, TRAY, GAME, LOCKED, PREVIEW_HIDDEN }

    /** Schedules work; replaced in tests by a manual clock. */
    public interface Scheduler { Future<?> schedule(Runnable task, long delayMs); }

    private static final ScheduledThreadPoolExecutor SHARED = new ScheduledThreadPoolExecutor(1,
            Thread.ofPlatform().daemon().name("gameorbit-wallpaper").priority(Thread.MIN_PRIORITY).factory());
    static {
        SHARED.setRemoveOnCancelPolicy(true);
        // The thread ends after 20 s without an animation: a static wallpaper (or none) keeps no thread alive.
        SHARED.setKeepAliveTime(20, TimeUnit.SECONDS);
        SHARED.allowCoreThreadTimeOut(true);
    }
    public static final Scheduler DEFAULT_SCHEDULER = (task, delay) -> SHARED.schedule(task, delay, TimeUnit.MILLISECONDS);

    private final int[] delays;
    private final int loops;
    private int plays; // 0 = forever
    private final IntConsumer show;
    private final Scheduler scheduler;
    private final LongSupplier clock;
    private final EnumSet<Reason> reasons = EnumSet.noneOf(Reason.class);
    private int index, completed;
    private long frameEnd, remaining;
    private boolean started, finished, closed;
    private Future<?> pending;
    private long changes;

    /**
     * @param loops GIF loop count: 0 = forever, n > 0 = n repetitions after the first play, -1 = play once
     * @param forceLoop the user's "loop continuously" option
     * @param show receives each frame index to display (called on the scheduler thread; post to the UI)
     */
    public WallpaperPlayer(int[] delays, int loops, boolean forceLoop, IntConsumer show, Scheduler scheduler, LongSupplier clockMs) {
        this.delays = delays.clone();
        this.loops = loops;
        this.plays = plays(loops, forceLoop);
        this.show = show;
        this.scheduler = scheduler;
        this.clock = clockMs;
        this.remaining = delays.length == 0 ? 0 : Math.max(WallpaperDecoder.MIN_DELAY_MS, delays[0]);
    }

    public static WallpaperPlayer of(WallpaperDecoder.Decoded d, boolean forceLoop, IntConsumer show) {
        return of(d.frames().stream().mapToInt(WallpaperDecoder.RasterFrame::delayMs).toArray(), d.loops(), forceLoop, show);
    }

    public static WallpaperPlayer of(int[] delays, int loops, boolean forceLoop, IntConsumer show) {
        return new WallpaperPlayer(delays.clone(), loops, forceLoop, show, DEFAULT_SCHEDULER, () -> System.nanoTime() / 1_000_000);
    }

    private static int plays(int loops, boolean forceLoop) { return forceLoop || loops == 0 ? 0 : loops < 0 ? 1 : loops + 1; }

    /**
     * Changes the "loop continuously" option while playing: on, an animation that had ended starts again; off, one
     * that already played as often as the file asks ends when the current pass does.
     */
    public synchronized void forceLoop(boolean on) {
        plays = plays(loops, on);
        if (plays == 0 && finished) {
            finished = false;
            if (pending == null) schedule();
        }
    }

    /** Shows the first frame and starts unless a pause reason is already active. */
    public synchronized void start() {
        if (started || closed) return;
        started = true;
        show.accept(index);
        changes++;
        schedule();
    }

    public synchronized void pause(Reason r) {
        boolean wasRunning = running();
        reasons.add(r);
        if (wasRunning && pending != null) {
            pending.cancel(false);
            pending = null;
            remaining = Math.max(0, frameEnd - clock.getAsLong());
        }
    }

    public synchronized void resume(Reason r) {
        reasons.remove(r);
        if (running() && pending == null) schedule();
    }

    public synchronized void set(Reason r, boolean paused) {
        if (paused) pause(r); else resume(r);
    }

    public synchronized boolean paused() { return !reasons.isEmpty(); }
    public synchronized Set<Reason> reasons() { return EnumSet.copyOf(reasons.isEmpty() ? EnumSet.noneOf(Reason.class) : reasons); }
    public synchronized boolean running() { return started && !closed && !finished && reasons.isEmpty() && delays.length > 1; }
    public synchronized boolean scheduled() { return pending != null; }
    public synchronized int frame() { return index; }
    public synchronized boolean finished() { return finished; }
    /** Frames shown since start (tests and diagnostics). */
    public synchronized long changes() { return changes; }

    private void schedule() {
        if (!running()) return;
        long wait = Math.max(0, remaining);
        frameEnd = clock.getAsLong() + wait;
        pending = scheduler.schedule(this::advance, wait);
    }

    private synchronized void advance() {
        pending = null;
        if (!running()) return;
        int next = index + 1;
        if (next >= delays.length) {
            completed++;
            if (plays != 0 && completed >= plays) {
                finished = true; // stays on the last frame, like a browser
                return;
            }
            next = 0;
        }
        index = next;
        remaining = Math.max(WallpaperDecoder.MIN_DELAY_MS, delays[index]);
        show.accept(index);
        changes++;
        schedule();
    }

    /** Stops for good: the pending task is cancelled and nothing is scheduled again. */
    @Override public synchronized void close() {
        closed = true;
        if (pending != null) pending.cancel(false);
        pending = null;
    }

    public synchronized boolean closed() { return closed; }
}
