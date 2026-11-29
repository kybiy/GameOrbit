package br.com.gameshelf;

import com.sun.jna.*;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;

/** Applies native Windows 11 DWM title bar colors matching GameOrbit's dark and light themes. */
final class WindowsCaption {
    private static final int DWMWA_USE_IMMERSIVE_DARK_MODE_BEFORE_20H1 = 19;
    private static final int DWMWA_USE_IMMERSIVE_DARK_MODE = 20;
    private static final int DWMWA_BORDER_COLOR = 34;
    private static final int DWMWA_CAPTION_COLOR = 35;
    private static final int DWMWA_TEXT_COLOR = 36;

    public interface Dwm extends StdCallLibrary {
        int DwmSetWindowAttribute(HWND window, int attribute, IntByReference value, int bytes);
    }

    static int toColorRef(String hex) {
        if (hex == null || !hex.matches("#[0-9a-fA-F]{6}")) return 0;
        int rgb = Integer.parseInt(hex.substring(1), 16);
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        return (b << 16) | (g << 8) | r;
    }

    private static void set(Dwm dwm, HWND window, int attr, int value) {
        dwm.DwmSetWindowAttribute(window, attr, new IntByReference(value), 4);
    }

    static void apply(String title, boolean light, String accent) {
        if (!Platform.isWindows() || title == null || title.isBlank()) return;
        try {
            User32 user = User32.INSTANCE;
            Dwm dwm = Native.load("dwmapi", Dwm.class);
            long selfPid = ProcessHandle.current().pid();
            int darkFlag = light ? 0 : 1;
            int captionColor = toColorRef(light ? "#E9ECF5" : "#1C1F2B");
            int textColor = toColorRef(light ? "#23263A" : "#E4E7F2");
            int borderColor = toColorRef(light ? "#CDD2DF" : "#303340");

            user.EnumWindows((window, arg) -> {
                var pid = new IntByReference();
                user.GetWindowThreadProcessId(window, pid);
                if (pid.getValue() != selfPid) return true;
                char[] text = new char[256];
                user.GetWindowText(window, text, text.length);
                if (!title.equals(Native.toString(text))) return true;
                set(dwm, window, DWMWA_USE_IMMERSIVE_DARK_MODE_BEFORE_20H1, darkFlag);
                set(dwm, window, DWMWA_USE_IMMERSIVE_DARK_MODE, darkFlag);
                set(dwm, window, DWMWA_CAPTION_COLOR, captionColor);
                set(dwm, window, DWMWA_TEXT_COLOR, textColor);
                set(dwm, window, DWMWA_BORDER_COLOR, borderColor);
                return true;
            }, null);
        } catch (LinkageError | RuntimeException unavailable) {
            /* Keep system decoration on older Windows versions or restricted hosts. */
        }
    }
}
