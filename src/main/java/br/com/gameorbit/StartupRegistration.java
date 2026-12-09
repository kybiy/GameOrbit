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

    /**
     * Windows' own on/off switch for Run entries (Task Manager → Startup apps, Settings → Apps → Startup):
     * {@code HKCU\...\Explorer\StartupApproved\Run}, a REG_BINARY value with the same name as the Run
     * value. Turning an app off there keeps the Run value and only changes this one.
     * Format observed on Windows 11 (2026-12-02, 11 real entries): 12 bytes; {@code 02 00 00 00} + 8 zero
     * bytes = enabled; {@code 03 00 00 00} + FILETIME of when it was turned off = disabled. No value =
     * enabled (the state of a Run entry Windows has never toggled). Any other leading byte is reported
     * as unrecognized; no parity rule is assumed.
     */
    interface ApprovalKey {
        /** The binary data, or {@code null} when the value does not exist. */
        byte[] read(String name) throws IOException;
        void write(String name, byte[] data) throws IOException;
        void delete(String name) throws IOException;
    }

    static final String APPROVED_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Explorer\\StartupApproved\\Run";
    /** What Windows writes when an entry is turned on in Task Manager: 02 followed by 11 zero bytes. */
    static final byte[] APPROVED_ENABLED = {2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};

    enum Approval { NONE, ENABLED, DISABLED, UNKNOWN }

    static Approval approvalOf(byte[] data) {
        if (data == null) return Approval.NONE;
        if (data.length == 0) return Approval.UNKNOWN;
        return switch (data[0]) {
            case 2 -> Approval.ENABLED;
            case 3 -> Approval.DISABLED;
            default -> Approval.UNKNOWN;
        };
    }

    enum State {
        /** Registered for this executable. */
        ENABLED,
        /** Registered for this executable but turned off in Task Manager / Windows Settings. */
        DISABLED_BY_WINDOWS,
        /** Registered for this executable; Windows' switch holds a value in an unrecognized format. */
        ENABLED_UNVERIFIED,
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

    /** {@link #enable()} refused: the entry belongs to another GameOrbit copy that still exists. */
    static final class OtherCopyException extends IOException {
        OtherCopyException() { super("Start with Windows belongs to another GameOrbit copy"); }
    }

    /** What {@link #repair()} did at startup. */
    enum Repair { NONE, REWRITTEN }

    private final RunKey key;
    private final ApprovalKey approval;
    private final Path executable;

    /** Without Windows' switch (it reads as "never toggled"); used by tests that only exercise the Run value. */
    StartupRegistration(RunKey key, Path executable) {
        this(key, new ApprovalKey() {
            @Override public byte[] read(String name) { return null; }
            @Override public void write(String name, byte[] data) {}
            @Override public void delete(String name) {}
        }, executable);
    }

    StartupRegistration(RunKey key, ApprovalKey approval, Path executable) {
        this.key = key;
        this.approval = approval;
        this.executable = executable == null ? null : executable.toAbsolutePath().normalize();
    }

    /** No executable: every query answers UNSUPPORTED and nothing is read or written (isolated test copies). */
    static StartupRegistration disabled() {
        return new StartupRegistration(new WindowsRunKey(RUN_KEY), new WindowsApprovalKey(APPROVED_KEY), null);
    }

    static StartupRegistration forCurrentProcess() {
        return new StartupRegistration(new WindowsRunKey(RUN_KEY), new WindowsApprovalKey(APPROVED_KEY),
                packagedExecutable(System.getProperty("jpackage.app-path")).orElse(null));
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
        if (target.isPresent() && samePath(target.get(), executable)) {
            try {
                return switch (approvalOf(approval.read(VALUE_NAME))) {
                    case NONE, ENABLED -> State.ENABLED;
                    case DISABLED -> State.DISABLED_BY_WINDOWS;
                    case UNKNOWN -> State.ENABLED_UNVERIFIED;
                };
            } catch (IOException e) {
                return State.ERROR;
            }
        }
        return target.isPresent() && Files.isRegularFile(target.get()) ? State.OTHER_COPY : State.STALE;
    }

    private boolean ownsEntry(State s) {
        return s == State.ENABLED || s == State.DISABLED_BY_WINDOWS || s == State.ENABLED_UNVERIFIED;
    }

    /** Path registered by another copy, for the Settings note. */
    Optional<Path> registeredExecutable() {
        try {
            return executableOf(key.read(VALUE_NAME));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /**
     * The user turned the option on in GameOrbit: writes the Run value and, when Windows' switch is
     * off (or unrecognized), turns it back on exactly as Task Manager does. Only the GameOrbit value is touched.
     */
    void enable() throws IOException {
        if (!supported()) throw new IOException("Not running from the packaged GameOrbit executable");
        State s = state();
        if (s == State.ERROR) throw new IOException("Cannot read the Windows startup entry");
        // A portable test copy must never take over the entry of the installed app (or vice versa):
        // the user turns it off in that copy first. A missing copy (STALE) may be replaced.
        if (s == State.OTHER_COPY) throw new OtherCopyException();
        key.write(VALUE_NAME, command(executable));
        Approval current = approvalOf(approval.read(VALUE_NAME));
        if (current == Approval.DISABLED || current == Approval.UNKNOWN) approval.write(VALUE_NAME, APPROVED_ENABLED.clone());
    }

    /**
     * Removes the Run value (and Windows' switch for it) only when it belongs to this copy or points
     * to a missing executable. Another existing copy keeps both.
     */
    void disable() throws IOException {
        State s = state();
        if (s == State.ERROR) throw new IOException("Cannot read the Windows startup entry");
        if (ownsEntry(s) || s == State.STALE) {
            key.delete(VALUE_NAME);
            approval.delete(VALUE_NAME);
        }
    }

    /**
     * Called once per start. A value pointing to a missing executable (the app moved, an update was
     * installed elsewhere, or a copy was deleted) is redirected to this copy, since the user asked
     * GameOrbit to start with Windows. A value of another copy that still exists is left alone.
     * Also refreshes a value of this copy written in another format. A development run (Maven, IDE,
     * tests) never touches the Registry. Windows' on/off switch is never touched here, so an entry the
     * user turned off in Task Manager stays off.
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

    /**
     * Run by the installer right after the previous version was removed. Rewrites the Run value only
     * when it pointed to that previous installation (an executable directly in {@code previousInstallDir},
     * which may still exist until reboot when files were in use) or to a missing executable. Another
     * existing copy (a portable folder) keeps its entry; Windows' on/off switch is never touched, so an
     * entry turned off in Task Manager stays off, and no entry is ever created.
     */
    Repair repairAfterInstall(Path previousInstallDir) throws IOException {
        if (!supported()) return Repair.NONE;
        String value = key.read(VALUE_NAME);
        if (value == null) return Repair.NONE;
        Optional<Path> target = executableOf(value);
        if (target.isEmpty()) return Repair.NONE;
        boolean ours = samePath(target.get(), executable);
        if (ours && value.equals(command(executable))) return Repair.NONE;
        Path parent = target.get().toAbsolutePath().normalize().getParent();
        boolean previous = parent != null && previousInstallDir != null
                && samePath(parent, previousInstallDir.toAbsolutePath().normalize());
        if (!ours && !previous && Files.isRegularFile(target.get())) return Repair.NONE;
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

    /** HKCU StartupApproved\Run through JNA; only the GameOrbit value is ever read, written or removed. */
    static final class WindowsApprovalKey implements ApprovalKey {
        private final String path;

        WindowsApprovalKey(String path) {
            this.path = path;
        }

        @Override
        public byte[] read(String name) throws IOException {
            try {
                if (!Advapi32Util.registryKeyExists(WinReg.HKEY_CURRENT_USER, path)
                        || !Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, path, name)) return null;
                Object value = Advapi32Util.registryGetValue(WinReg.HKEY_CURRENT_USER, path, name);
                return value instanceof byte[] bytes ? bytes : new byte[0];
            } catch (Win32Exception | UnsatisfiedLinkError | NoClassDefFoundError e) {
                throw new IOException("Registry read failed: " + e.getMessage(), e);
            }
        }

        @Override
        public void write(String name, byte[] data) throws IOException {
            try {
                if (!Advapi32Util.registryKeyExists(WinReg.HKEY_CURRENT_USER, path))
                    Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, path);
                Advapi32Util.registrySetBinaryValue(WinReg.HKEY_CURRENT_USER, path, name, data);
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
