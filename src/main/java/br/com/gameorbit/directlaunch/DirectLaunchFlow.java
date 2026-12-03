package br.com.gameorbit.directlaunch;

import br.com.gameorbit.directlaunch.DirectLaunchService.DirectLaunchResult;
import br.com.gameorbit.directlaunch.DirectLaunchService.Outcome;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * One direct launch from the user's click to its end, without JavaFX: prepares the launcher
 * setting, opens the launcher the usual way, then runs {@link DirectLaunchService}. GameActions
 * only supplies the UI callbacks, so this part is testable on its own.
 *
 * <p>Guarantees: {@link Ui#finished} is called exactly once for every attempt that reached the
 * launcher (also on cancellation before the service started and on any unexpected error); when the
 * launcher could not be opened at all, {@link Opener#open()} already reported it and nothing else is
 * called. The cancel handle works before and after the service started.
 */
public final class DirectLaunchFlow {

    /** Callbacks; called from the worker thread (the UI marshals to its own thread). */
    public interface Ui {
        default void pressed() {}
        void finished(DirectLaunchResult result);
    }

    /** Opens the launcher; false when it failed (the failure was already shown to the user). */
    public interface Opener { boolean open(); }

    /** Makes sure the launcher option is present; a failure is only logged (the launcher still opens). */
    public interface Preparation { void run() throws Exception; }

    /** Cancel link of the status bar: valid from the click on. */
    public static final class Handle {
        private final AtomicReference<DirectLaunchService.Attempt> attempt = new AtomicReference<>();
        private final AtomicBoolean cancelled = new AtomicBoolean();
        public void cancel() {
            cancelled.set(true);
            var a = attempt.get();
            if (a != null) a.cancel();
        }
        boolean cancelled() { return cancelled.get(); }
    }

    private final DirectLaunchService service;
    private final Consumer<String> warn;

    public DirectLaunchFlow(DirectLaunchService service, Consumer<String> warn) {
        this.service = service;
        this.warn = warn == null ? m -> {} : warn;
    }

    /** Runs on a worker thread (blocks only while opening the launcher). */
    public void run(LauncherAutomation automation, Handle handle, Preparation preparation, Opener opener, Ui ui) {
        AtomicBoolean done = new AtomicBoolean();
        Consumer<DirectLaunchResult> finish = r -> {
            if (done.compareAndSet(false, true)) ui.finished(r);
        };
        try {
            try {
                preparation.run();
            } catch (Exception e) {
                warn.accept("Launcher settings not updated: " + e.getClass().getSimpleName());
            }
            if (!opener.open()) return;
            if (handle.cancelled()) { finish.accept(new DirectLaunchResult(Outcome.CANCELLED, "cancelled")); return; }
            var attempt = service.start(automation, new DirectLaunchService.Listener() {
                @Override public void pressed() { ui.pressed(); }
                @Override public void finished(DirectLaunchResult result) { finish.accept(result); }
            });
            handle.attempt.set(attempt);
            if (attempt != null && handle.cancelled()) attempt.cancel();
        } catch (RuntimeException | LinkageError e) {
            warn.accept("Direct launch failed: " + e.getClass().getSimpleName());
            finish.accept(new DirectLaunchResult(Outcome.MANUAL, e instanceof LinkageError ? "native_unavailable" : "internal_error"));
        }
    }
}
