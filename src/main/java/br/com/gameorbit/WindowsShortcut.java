package br.com.gameorbit;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.COM.COMUtils;
import com.sun.jna.platform.win32.COM.Unknown;
import com.sun.jna.platform.win32.Guid;
import com.sun.jna.platform.win32.Ole32;
import com.sun.jna.platform.win32.WTypes;
import com.sun.jna.platform.win32.WinNT;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Reads where a Windows shortcut (.lnk) points, with the shell's own {@code IShellLinkW} (load read-only,
 * {@code GetPath}, {@code GetArguments}, and for shortcuts without a file path the item's parsing name).
 * It never calls {@code Resolve}, so Windows does not search for a moved target, show a dialog or rewrite
 * the shortcut: the file is only read. A shortcut alone is never proof that a game is installed: see
 * {@link InstallAvailability} and {@link LauncherLink}.
 */
final class WindowsShortcut {
    private WindowsShortcut() {}

    enum Kind {
        /** Points to a file or folder path ({@link Target#path}). */
        FILE,
        /** Valid shortcut without a file path: a Store app, launcher URI or other shell item ({@link Target#location}). */
        NO_PATH,
        /** Could not be read (damaged file, COM unavailable, not Windows). */
        UNREADABLE
    }

    /**
     * @param arguments command-line arguments stored in the shortcut ("" when none)
     * @param location  for {@link Kind#NO_PATH}: the URI or shell parsing name ("shell:AppsFolder\..."), else ""
     */
    record Target(Kind kind, Path path, String arguments, String location) {
        static final Target NO_PATH = new Target(Kind.NO_PATH, null);
        static final Target UNREADABLE = new Target(Kind.UNREADABLE, null);

        Target {
            arguments = arguments == null ? "" : arguments.strip();
            location = location == null ? "" : location.strip();
        }

        Target(Kind kind, Path path) {
            this(kind, path, "", "");
        }
    }

    /** Resolves shortcut targets; replaced by a fake in tests. */
    interface Resolver {
        Target resolve(Path shortcut);
    }

    static boolean isShortcut(String path) {
        return path != null && path.strip().toLowerCase(Locale.ROOT).endsWith(".lnk");
    }

    /** The shell implementation (Windows only; elsewhere every shortcut is {@link Kind#UNREADABLE}). */
    static final Resolver SHELL = WindowsShortcut::readWithShell;

    private static final Guid.CLSID CLSID_SHELL_LINK = new Guid.CLSID("{00021401-0000-0000-C000-000000000046}");
    private static final Guid.IID IID_SHELL_LINK_W = new Guid.IID("{000214F9-0000-0000-C000-000000000046}");
    private static final Guid.IID IID_PERSIST_FILE = new Guid.IID("{0000010b-0000-0000-C000-000000000046}");
    private static final int STGM_READ = 0;
    private static final int MAX_CHARS = 32_768;
    /** SIGDN_DESKTOPABSOLUTEPARSING: "shell:AppsFolder" items come back as "...\PackageFamily!App", URLs as the URL. */
    private static final int SIGDN_DESKTOPABSOLUTEPARSING = 0x80028000;

    private interface Shell32Names extends StdCallLibrary {
        WinNT.HRESULT SHGetNameFromIDList(Pointer pidl, int sigdn, PointerByReference name);
    }

    private static final class Names {
        static final Shell32Names SHELL = Native.load("shell32", Shell32Names.class);
    }

    /** Exposes vtable calls on a COM interface pointer. */
    private static final class ComObject extends Unknown {
        ComObject(Pointer p) {
            super(p);
        }

        int call(int vtableIndex, Object... args) {
            Object[] all = new Object[args.length + 1];
            all[0] = getPointer();
            System.arraycopy(args, 0, all, 1, args.length);
            return _invokeNativeInt(vtableIndex, all);
        }

        /** Calls a {@code (LPWSTR buffer, int size, ...)} getter; null when it fails. */
        String text(int vtableIndex, Object... extra) {
            Memory buffer = new Memory((long) MAX_CHARS * Native.WCHAR_SIZE);
            buffer.clear();
            Object[] args = new Object[extra.length + 2];
            args[0] = buffer;
            args[1] = MAX_CHARS;
            System.arraycopy(extra, 0, args, 2, extra.length);
            int hr = call(vtableIndex, args);
            if (hr < 0) return null;
            return hr == 1 ? "" : buffer.getWideString(0).strip(); // S_FALSE: nothing of this kind
        }
    }

    private static Target readWithShell(Path shortcut) {
        if (shortcut == null || !System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) return Target.UNREADABLE;
        boolean initialized;
        try {
            WinNT.HRESULT init = Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_APARTMENTTHREADED);
            // S_OK / S_FALSE must be balanced; RPC_E_CHANGED_MODE means COM is already usable on this thread.
            initialized = COMUtils.SUCCEEDED(init);
        } catch (LinkageError | RuntimeException e) {
            return Target.UNREADABLE;
        }
        ComObject link = null, file = null;
        try {
            PointerByReference p = new PointerByReference();
            if (COMUtils.FAILED(Ole32.INSTANCE.CoCreateInstance(CLSID_SHELL_LINK, null, WTypes.CLSCTX_INPROC_SERVER, IID_SHELL_LINK_W, p)))
                return Target.UNREADABLE;
            link = new ComObject(p.getValue());
            PointerByReference q = new PointerByReference();
            if (COMUtils.FAILED(link.QueryInterface(new Guid.REFIID(IID_PERSIST_FILE), q))) return Target.UNREADABLE;
            file = new ComObject(q.getValue());
            // IPersistFile::Load (vtable 5): read-only, the shortcut is never written.
            if (file.call(5, new WString(shortcut.toAbsolutePath().toString()), STGM_READ) < 0) return Target.UNREADABLE;
            // IShellLinkW::GetPath (3) and GetArguments (10).
            String raw = link.text(3, Pointer.NULL, 0);
            if (raw == null) return Target.UNREADABLE;
            String args = link.text(10);
            if (!raw.isEmpty()) return target(raw, args);
            return new Target(Kind.NO_PATH, null, args, parsingName(link));
        } catch (LinkageError | RuntimeException e) {
            return Target.UNREADABLE;
        } finally {
            if (file != null) file.Release();
            if (link != null) link.Release();
            if (initialized) Ole32.INSTANCE.CoUninitialize();
        }
    }

    /** IShellLinkW::GetIDList (vtable 4) + SHGetNameFromIDList; "" when the shell cannot name the item. */
    private static String parsingName(ComObject link) {
        PointerByReference pidl = new PointerByReference();
        if (link.call(4, pidl) < 0 || pidl.getValue() == null) return "";
        try {
            PointerByReference name = new PointerByReference();
            if (COMUtils.FAILED(Names.SHELL.SHGetNameFromIDList(pidl.getValue(), SIGDN_DESKTOPABSOLUTEPARSING, name)) || name.getValue() == null) return "";
            try {
                return name.getValue().getWideString(0);
            } finally {
                Ole32.INSTANCE.CoTaskMemFree(name.getValue());
            }
        } finally {
            Ole32.INSTANCE.CoTaskMemFree(pidl.getValue());
        }
    }

    /** A path read from a shortcut; a URI or anything that is not an absolute file path counts as "no path". */
    static Target target(String raw) {
        return target(raw, "");
    }

    static Target target(String raw, String arguments) {
        if (raw == null || raw.isBlank()) return new Target(Kind.NO_PATH, null, arguments, "");
        String value = raw.strip();
        if (value.contains("://") || value.regionMatches(true, 0, "shell:", 0, 6)) return new Target(Kind.NO_PATH, null, arguments, value);
        try {
            Path p = Path.of(value);
            return p.isAbsolute() ? new Target(Kind.FILE, p.normalize(), arguments, "") : new Target(Kind.NO_PATH, null, arguments, value);
        } catch (InvalidPathException e) {
            return new Target(Kind.NO_PATH, null, arguments, value);
        }
    }
}
