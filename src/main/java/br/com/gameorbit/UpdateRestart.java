package br.com.gameorbit;

import com.sun.jna.Native;
import com.sun.jna.WString;
import com.sun.jna.win32.StdCallLibrary;

/**
 * Lets Windows Restart Manager reopen GameOrbit after an installer closed it to replace its files
 * (the installer sets MSIRMSHUTDOWN=1, see scripts/new-installer-resources.ps1). Without this, an update
 * installed while GameOrbit was open left the playtime tracker closed until the next sign-in.
 *
 * <p>Registered only for the installed or portable program (jpackage.app-path), never for an isolated test
 * copy: a restart would not carry GAMEORBIT_DATA_DIR and would open the normal data folder. The flags limit
 * restarts to that case: never after a crash, a hang or a Windows Update reboot, so "Start with Windows"
 * stays the only way GameOrbit starts at sign-in.
 */
final class UpdateRestart {
    static final int RESTART_NO_CRASH = 1;
    static final int RESTART_NO_HANG = 2;
    static final int RESTART_NO_PATCH = 4;
    static final int RESTART_NO_REBOOT = 8;
    /** Restart only when an installer closed GameOrbit (RESTART_NO_PATCH is deliberately absent). */
    static final int FLAGS = RESTART_NO_CRASH | RESTART_NO_HANG | RESTART_NO_REBOOT;

    private UpdateRestart() {}

    interface Kernel32 extends StdCallLibrary {
        int RegisterApplicationRestart(WString commandLine, int flags);
    }

    static boolean shouldRegister(boolean windows, boolean isolated, String packagedAppPath) {
        return windows && !isolated && packagedAppPath != null && !packagedAppPath.isBlank();
    }

    /** Best effort: false only means the installer cannot reopen GameOrbit after an update. */
    static boolean register(boolean isolated) {
        if (!shouldRegister(com.sun.jna.Platform.isWindows(), isolated, System.getProperty("jpackage.app-path"))) return false;
        try {
            Kernel32 k = Native.load("kernel32", Kernel32.class);
            // No arguments: reopened with its window, like a normal start.
            return k.RegisterApplicationRestart(null, FLAGS) == 0;
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }
}
