package br.com.gameorbit;

import javafx.application.Platform;

/** Starts the JavaFX toolkit once per test JVM (several UI test classes share it; it cannot restart after exit). */
public final class FxToolkit {
    private static boolean started;

    private FxToolkit() {}

    public static synchronized void start() {
        if (started) return;
        try {
            Platform.startup(() -> {});
        } catch (IllegalStateException alreadyRunning) {
            // started by another class in this JVM
        }
        Platform.setImplicitExit(false);
        started = true;
    }
}
