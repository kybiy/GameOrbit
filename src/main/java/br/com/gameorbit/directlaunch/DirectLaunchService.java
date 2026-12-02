package br.com.gameorbit.directlaunch;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Coordinates an experimental direct launch: after GameOrbit opened the launcher the usual way, it
 * looks for the launcher's Play button through accessibility and presses it <b>once</b>, then waits
 * for the real game process reported by the playtime monitor.
 *
 * <ul>
 *   <li>Runs on its own thread (never the JavaFX thread); one attempt at a time for all games.</li>
 *   <li>The launcher search gives up after {@link #automationTimeout} (about 30 s); waiting for the
 *       game to appear is separate ({@link #confirmTimeout}).</li>
 *   <li>Anything unexpected (dialog, other page, ambiguity, accessibility error, timeout) ends in
 *       {@link Outcome#MANUAL}: the launcher stays open for the user to click Play.</li>
 *   <li>Success is only reported when the monitor sees the game running, never on the press alone.</li>
 *   <li>Nothing is retried: a pressed button is never pressed again; no process is closed.</li>
 * </ul>
 */
public final class DirectLaunchService {
    public enum Outcome { STARTED, MANUAL, CANCELLED, ALREADY_RUNNING, BUSY }

    /** Result of one attempt; {@code reason} is a short code (safe to log), never launcher text. */
    public record DirectLaunchResult(Outcome outcome, String reason) {}

    /** Called from the attempt's thread. */
    public interface Listener {
        default void pressed() {}
        void finished(DirectLaunchResult result);
    }

    public interface Sleeper { void sleep(long millis) throws InterruptedException; }

    /** Handle of a running attempt. */
    public static final class Attempt {
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private final String gameId;
        Attempt(String gameId) { this.gameId = gameId; }
        public void cancel() { cancelled.set(true); }
        public boolean cancelled() { return cancelled.get(); }
        public String gameId() { return gameId; }
    }

    public static final Duration AUTOMATION_TIMEOUT = Duration.ofSeconds(30);
    public static final Duration CONFIRM_TIMEOUT = Duration.ofSeconds(120);
    private static final Duration POLL = Duration.ofMillis(750);

    private final List<LauncherAutomation> automations;
    private final Supplier<AccessibilityBridge> bridges;
    private final Supplier<Set<String>> runningGames;
    private final Executor executor;
    private final LongSupplier nanos;
    private final Sleeper sleeper;
    private final Duration automationTimeout, confirmTimeout, poll;
    private final AtomicReference<Attempt> current = new AtomicReference<>();
    private volatile Consumer<String> log = m -> {};

    /**
     * Receives one line per automation step: elapsed time, step and reason codes, node counts and
     * error codes only. Never launcher text (names may hold profile or account names).
     */
    public DirectLaunchService log(Consumer<String> sink) {
        this.log = sink == null ? m -> {} : sink;
        return this;
    }

    /** Production: Windows MSAA bridge, one daemon thread per attempt. */
    public DirectLaunchService(Supplier<Set<String>> runningGames) {
        this(List.of(new MinecraftLauncherAutomation()), WindowsMsaa::new, runningGames,
                task -> { Thread t = new Thread(task, "direct-launch"); t.setDaemon(true); t.start(); },
                System::nanoTime, Thread::sleep, AUTOMATION_TIMEOUT, CONFIRM_TIMEOUT, POLL);
    }

    DirectLaunchService(List<LauncherAutomation> automations, Supplier<AccessibilityBridge> bridges,
                        Supplier<Set<String>> runningGames, Executor executor, LongSupplier nanos, Sleeper sleeper,
                        Duration automationTimeout, Duration confirmTimeout, Duration poll) {
        this.automations = List.copyOf(automations);
        this.bridges = Objects.requireNonNull(bridges);
        this.runningGames = Objects.requireNonNull(runningGames);
        this.executor = Objects.requireNonNull(executor);
        this.nanos = nanos;
        this.sleeper = sleeper;
        this.automationTimeout = automationTimeout;
        this.confirmTimeout = confirmTimeout;
        this.poll = poll;
    }

    public Optional<LauncherAutomation> automationFor(String gameId) {
        return automations.stream().filter(a -> a.gameId().equals(gameId)).findFirst();
    }

    public boolean running(String gameId) { return runningGames.get().contains(gameId); }

    public boolean busy() { return current.get() != null; }

    /**
     * Starts the automation for a launcher that has just been opened. Returns the attempt, or null
     * when it did not start ({@code listener} then already got ALREADY_RUNNING or BUSY).
     */
    public Attempt start(LauncherAutomation automation, Listener listener) {
        if (running(automation.gameId())) {
            listener.finished(new DirectLaunchResult(Outcome.ALREADY_RUNNING, "already_running"));
            return null;
        }
        Attempt attempt = new Attempt(automation.gameId());
        if (!current.compareAndSet(null, attempt)) {
            listener.finished(new DirectLaunchResult(Outcome.BUSY, "attempt_in_progress"));
            return null;
        }
        try {
            executor.execute(() -> {
                DirectLaunchResult result;
                long t0 = nanos.getAsLong();
                try {
                    result = run(automation, attempt, listener, t0);
                } catch (RuntimeException e) {
                    step(t0, "internal error " + e.getClass().getSimpleName());
                    result = new DirectLaunchResult(Outcome.MANUAL, "internal_error");
                } finally {
                    current.compareAndSet(attempt, null);
                }
                step(t0, "result " + result.outcome() + " (" + result.reason() + ")");
                listener.finished(result);
            });
        } catch (RuntimeException rejected) {
            current.compareAndSet(attempt, null);
            listener.finished(new DirectLaunchResult(Outcome.MANUAL, "not_started"));
            return null;
        }
        return attempt;
    }

    private DirectLaunchResult run(LauncherAutomation automation, Attempt attempt, Listener listener, long t0) {
        String gameId = automation.gameId();
        long deadline = t0 + automationTimeout.toNanos();
        String lastWait = "no_window";
        String lastStep = "";
        int reads = 0;
        step(t0, "start " + gameId + " (timeout " + automationTimeout.toSeconds() + "s, window " + automation.window().executableName() + ")");
        try (AccessibilityBridge bridge = bridges.get()) {
            while (true) {
                if (attempt.cancelled()) return new DirectLaunchResult(Outcome.CANCELLED, "cancelled");
                if (running(gameId)) return new DirectLaunchResult(Outcome.STARTED, "started_by_user");
                if (nanos.getAsLong() - deadline >= 0) {
                    step(t0, "timeout after " + reads + " reads, last state " + lastWait);
                    return new DirectLaunchResult(Outcome.MANUAL, "timeout_" + lastWait);
                }
                LauncherAutomation.Decision decision;
                long readStart = nanos.getAsLong();
                AccessibleNode root;
                try {
                    root = bridge.read(automation.window());
                    reads++;
                    decision = automation.inspect(root);
                } catch (AccessibilityBridge.AccessibilityException e) {
                    step(t0, "accessibility error on read " + (reads + 1) + ": " + e.getMessage());
                    return new DirectLaunchResult(Outcome.MANUAL, "accessibility_error");
                }
                String state = decision.getClass().getSimpleName().toLowerCase() + ":" + reasonOf(decision);
                if (!state.equals(lastStep)) { // one line per change, not per poll
                    step(t0, state + " (read " + reads + ", " + (root == null ? "no window/content" : root.size() + " nodes")
                            + ", " + (nanos.getAsLong() - readStart) / 1_000_000 + " ms)");
                    lastStep = state;
                }
                if (decision instanceof LauncherAutomation.Decision.Stop stop)
                    return new DirectLaunchResult(Outcome.MANUAL, stop.reason());
                if (decision instanceof LauncherAutomation.Decision.Press press) {
                    if (attempt.cancelled()) return new DirectLaunchResult(Outcome.CANCELLED, "cancelled");
                    try {
                        bridge.press(press.button()); // once: never retried
                    } catch (AccessibilityBridge.AccessibilityException e) {
                        step(t0, "press failed: " + e.getMessage());
                        return new DirectLaunchResult(Outcome.MANUAL, "press_failed");
                    }
                    step(t0, "pressed (default action invoked once)");
                    break;
                }
                lastWait = reasonOf(decision);
                if (!pause()) return new DirectLaunchResult(Outcome.CANCELLED, "interrupted");
            }
        }
        listener.pressed();
        long confirmDeadline = nanos.getAsLong() + confirmTimeout.toNanos();
        while (nanos.getAsLong() - confirmDeadline < 0) {
            if (running(gameId)) {
                step(t0, "game process confirmed by the monitor");
                return new DirectLaunchResult(Outcome.STARTED, "confirmed");
            }
            if (attempt.cancelled()) return new DirectLaunchResult(Outcome.CANCELLED, "cancelled_after_press");
            if (!pause()) return new DirectLaunchResult(Outcome.CANCELLED, "interrupted");
        }
        if (running(gameId)) return new DirectLaunchResult(Outcome.STARTED, "confirmed");
        step(t0, "game process not seen within " + confirmTimeout.toSeconds() + "s");
        return new DirectLaunchResult(Outcome.MANUAL, "not_confirmed");
    }

    private static String reasonOf(LauncherAutomation.Decision d) {
        return switch (d) {
            case LauncherAutomation.Decision.Wait w -> w.reason();
            case LauncherAutomation.Decision.Stop s -> s.reason();
            case LauncherAutomation.Decision.Press p -> "play_button";
        };
    }

    private void step(long t0, String message) {
        try {
            log.accept("+" + (nanos.getAsLong() - t0) / 1_000_000 + "ms " + message);
        } catch (RuntimeException ignored) { /* logging never breaks an attempt */ }
    }

    private boolean pause() {
        try {
            sleeper.sleep(poll.toMillis());
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
