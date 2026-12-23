package br.com.gameorbit.appearance;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.win32.StdCallLibrary;

/**
 * Whether the Windows session is locked (or on the secure desktop): the input desktop cannot be opened then.
 * Asked only while an animated wallpaper would play, from the existing 2 s monitor tick — no extra thread.
 */
public final class SessionLock {
    private SessionLock() {}

    private interface User32 extends StdCallLibrary {
        Pointer OpenInputDesktop(int flags, boolean inherit, int access);
        boolean CloseDesktop(Pointer desktop);
    }

    private static final int DESKTOP_SWITCHDESKTOP = 0x0100;
    private static volatile User32 user32;
    private static volatile boolean unavailable = !com.sun.jna.Platform.isWindows();

    public static boolean locked() {
        if (unavailable) return false;
        try {
            User32 u = user32;
            if (u == null) user32 = u = Native.load("user32", User32.class);
            Pointer desktop = u.OpenInputDesktop(0, false, DESKTOP_SWITCHDESKTOP);
            if (desktop == null) return true;
            u.CloseDesktop(desktop);
            return false;
        } catch (Throwable e) { // LinkageError or JNA failures: never break the monitor
            unavailable = true;
            return false;
        }
    }
}
