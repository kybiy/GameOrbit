package br.com.gameorbit;

import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.Win32Exception;
import com.sun.jna.platform.win32.WinReg;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * "Start with Windows": one value named {@value #VALUE_NAME} under
 * {@code HKCU\Software\Microsoft\Windows\CurrentVersion\Run} (per user, no administrator rights).
 * The value is always {@code "<absolute GameOrbit.exe>" --startup}; a single named value cannot be
 * duplicated, and no other value of the key is ever read for writing or removed.
 *
 * <p>Only the packaged app (installer or portable app image) can register itself: jpackage
 * launchers expose their own path as {@code jpackage.app-path}. A run from Maven/IDE has no
 * executable to register, so the option is shown as unavailable.
 */
final class StartupRegistration {
    static final String RUN_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run";
    static final String VALUE_NAME = "GameOrbit";
    static final String STARTUP_ARG = "--startup";

    /** Access to the Run key, replaceable in tests (no test touches the real Run key). */
    interface RunKey {
        /** The value's data, or {@code null} when it does not exist. */
        String read(String name) throws IOException;
        void write(String name, String data) throws IOException;
        void delete(String name) throws IOException;
    }

    enum State {
        /** Registered for this executable. */
        ENABLED,
        /** No GameOrbit value. */
        DISABLED,
        /** Registered for another copy that still exists (another installation or portable folder). */
        OTHER_COPY,
        /** Registered for an executable that no longer exists (moved, updated to another folder or uninstalled). */
        STALE,
        /** This process is not the packaged app (development run). */
        UNSUPPORTED,
        /** The Registry could not be read. */
        ERROR
    }

    /** What {@link #repair()} did at startup. */
    enum Repair { NONE, REWRITTEN }

    private final RunKey key;
    private final Path executable;

    StartupRegistration(RunKey key, Path executable) {
        this.key = key;
        this.executable = executable == null ? null : executable.toAbsolutePath().normalize();
    }

    static StartupRegistration forCurrentProcess() {
        return new StartupRegistration(new WindowsRunKey(RUN_KEY), packagedExecutable(System.getProperty("jpackage.app-path"))
                .orElse(null));
    }

    /** The jpackage launcher path when it is a real {@code .exe} (installed or portable), else empty. */
    static Optional<Path> packagedExecutable(String appPath) {
        if (appPath == null || appPath.isBlank()) return Optional.empty();
        try {
            Path p = Path.of(appPath.strip()).toAbsolutePath().normalize();
            String name = p.getFileName() == null ? "" : p.getFileName().toString().toLowerCase(Locale.ROOT);
            if (!name.endsWith(".exe") || name.equals("java.exe") || name.equals("javaw.exe")) return Optional.empty();
            return Optional.of(p);
        } catch (InvalidPathException e) {
            return Optional.empty();
        }
    }

    boolean supported() {
        return executable != null;
    }

    Path executable() {
        return executable;
    }

    /** Command line stored in the Run value. Windows paths cannot contain quotes, so quoting the whole path is enough. */
    static String command(Path exe) {
        String path = exe.toAbsolutePath().normalize().toString();
        if (path.indexOf('"') >= 0) throw new IllegalArgumentException("Executable path contains a quote");
        return "\"" + path + "\" " + STARTUP_ARG;
    }

    /** Executable named by a Run command line (quoted or not), or empty when it cannot be parsed. */
    static Optional<Path> executableOf(String command) {
        if (command == null) return Optional.empty();
        String c = command.strip();
        String path;
        if (c.startsWith("\"")) {
            int end = c.indexOf('"', 1);
            if (end < 0) return Optional.empty();
            path = c.substring(1, end);
        } else {
            int exe = c.toLowerCase(Locale.ROOT).indexOf(".exe");
            path = exe < 0 ? c : c.substring(0, exe + 4);
        }
        if (path.isBlank()) return Optional.empty();
        try {
            return Optional.of(Path.of(path).toAbsolutePath().normalize());
        } catch (InvalidPathException e) {
            return Optional.empty();
        }
    }

    State state() {
        if (!supported()) return State.UNSUPPORTED;
        String value;
        try {
            value = key.read(VALUE_NAME);
        } catch (IOException e) {
            return State.ERROR;
        }
        if (value == null) return State.DISABLED;
        Optional<Path> target = executableOf(value);
        if (target.isPresent() && samePath(target.get(), executable)) return State.ENABLED;
        return target.isPresent() && Files.isRegularFile(target.get()) ? State.OTHER_COPY : State.STALE;
    }

    /** Path registered by another copy, for the Settings note. */
    Optional<Path> registeredExecutable() {
        try {
            return executableOf(key.read(VALUE_NAME));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    void enable() throws IOException {
        if (!supported()) throw new IOException("Not running from the packaged GameOrbit executable");
        key.write(VALUE_NAME, command(executable));
    }

    /** Removes the value only when it belongs to this copy or points to a missing executable. */
    void disable() throws IOException {
        State s = state();
        if (s == State.ERROR) throw new IOException("Cannot read the Windows startup entry");
        if (s == State.ENABLED || s == State.STALE) key.delete(VALUE_NAME);
    }

    /**
     * Called once per start. A value pointing to a missing executable (the app moved, an update was
     * installed elsewhere, or a copy was deleted) is redirected to this copy, since the user asked
     * GameOrbit to start with Windows. A value of another copy that still exists is left alone.
     * Also refreshes a value of this copy written in another format. A development run (Maven, IDE,
     * tests) never touches the Registry.
     */
    Repair repair() throws IOException {
        if (!supported()) return Repair.NONE;
        String value = key.read(VALUE_NAME);
        if (value == null) return Repair.NONE;
        Optional<Path> target = executableOf(value);
        boolean ours = target.isPresent() && samePath(target.get(), executable);
        if (ours && value.equals(command(executable))) return Repair.NONE;
        if (!ours && target.isPresent() && Files.isRegularFile(target.get())) return Repair.NONE;
        key.write(VALUE_NAME, command(executable));
        return Repair.REWRITTEN;
    }

    private static boolean samePath(Path a, Path b) {
        return a.toString().equalsIgnoreCase(b.toString());
    }

    /** True when the arguments mark an automatic start at Windows sign-in. */
    static boolean isStartupLaunch(List<String> args) {
        return args != null && args.stream().anyMatch(a -> STARTUP_ARG.equalsIgnoreCase(a.strip()));
    }

    /**
     * Launch decision: an automatic start with "start minimized" stays in the tray (or minimized
     * to the taskbar when there is no tray) and never shows the splash. A manual start always opens
     * the window normally.
     */
    record Launch(boolean automatic, boolean hidden, boolean splash) {
        static Launch of(List<String> args, boolean startMinimized) {
            boolean automatic = isStartupLaunch(args);
            boolean hidden = automatic && startMinimized;
            return new Launch(automatic, hidden, !automatic);
        }
    }

    /** HKCU Run key through JNA (no {@code reg.exe}, so no quoting issues). */
    static final class WindowsRunKey implements RunKey {
        private final String path;

        WindowsRunKey(String path) {
            this.path = path;
        }

        @Override
        public String read(String name) throws IOException {
            try {
                if (!Advapi32Util.registryKeyExists(WinReg.HKEY_CURRENT_USER, path)
                        || !Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, path, name)) return null;
                Object value = Advapi32Util.registryGetValue(WinReg.HKEY_CURRENT_USER, path, name);
                return value == null ? null : value.toString();
            } catch (Win32Exception | UnsatisfiedLinkError | NoClassDefFoundError e) {
                throw new IOException("Registry read failed: " + e.getMessage(), e);
            }
        }

        @Override
        public void write(String name, String data) throws IOException {
            try {
                if (!Advapi32Util.registryKeyExists(WinReg.HKEY_CURRENT_USER, path))
                    Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, path);
                Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, path, name, data);
            } catch (Win32Exception | UnsatisfiedLinkError | NoClassDefFoundError e) {
                throw new IOException("Registry write failed: " + e.getMessage(), e);
            }
        }

        @Override
        public void delete(String name) throws IOException {
            try {
                if (Advapi32Util.registryKeyExists(WinReg.HKEY_CURRENT_USER, path)
                        && Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, path, name))
                    Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, path, name);
            } catch (Win32Exception | UnsatisfiedLinkError | NoClassDefFoundError e) {
                throw new IOException("Registry delete failed: " + e.getMessage(), e);
            }
        }
    }
}
