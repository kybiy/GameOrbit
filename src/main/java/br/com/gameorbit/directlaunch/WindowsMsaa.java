package br.com.gameorbit.directlaunch;

import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.COM.Dispatch;
import com.sun.jna.platform.win32.Guid;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.OaIdl;
import com.sun.jna.platform.win32.Ole32;
import com.sun.jna.platform.win32.OleAuto;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.Variant;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinNT;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;
import com.sun.jna.win32.W32APIOptions;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@link AccessibilityBridge} over Microsoft Active Accessibility (oleacc.dll): the public,
 * documented API that screen readers use. Only the window of the requested process and class is
 * read; nothing is injected, no input is simulated, no window is moved, focused or activated.
 * {@code accDoDefaultAction} asks the launcher itself to perform the element's action.
 *
 * <p>Must be created, used and closed on the same thread (COM apartment). Every COM object
 * obtained in a snapshot is released when the next snapshot replaces it and on {@link #close()}.
 */
final class WindowsMsaa implements AccessibilityBridge {
    private static final int OBJID_CLIENT = -4;
    private static final Guid.GUID IID_IACCESSIBLE = new Guid.GUID("{618736E0-3C3D-11CF-810C-00AA00389B71}");
    private static final int DISPID_CHILDCOUNT = -5001, DISPID_CHILD = -5002, DISPID_NAME = -5003, DISPID_ROLE = -5006,
            DISPID_STATE = -5007, DISPID_DEFAULT_ACTION = -5013, DISPID_DO_DEFAULT_ACTION = -5018;
    private static final int MAX_NODES = 3000, MAX_DEPTH = 60;
    private static final String RENDER_WINDOW_CLASS = "Chrome_RenderWidgetHostHWND";

    interface Oleacc extends StdCallLibrary {
        Oleacc INSTANCE = Platform.isWindows() ? Native.load("oleacc", Oleacc.class, W32APIOptions.DEFAULT_OPTIONS) : null;
        WinNT.HRESULT AccessibleObjectFromWindow(WinDef.HWND hwnd, int objectId, Guid.GUID.ByReference iid, PointerByReference out);
    }

    private final boolean comInitialized;
    private final List<Dispatch> held = new ArrayList<>();
    private int nodes;

    WindowsMsaa() {
        if (!Platform.isWindows()) { comInitialized = false; return; }
        WinNT.HRESULT hr = Ole32.INSTANCE.CoInitializeEx(Pointer.NULL, Ole32.COINIT_APARTMENTTHREADED);
        comInitialized = hr.intValue() == 0 || hr.intValue() == 1; // S_OK or S_FALSE
    }

    @Override
    public AccessibleNode read(WindowQuery query) throws AccessibilityException {
        if (!Platform.isWindows() || Oleacc.INSTANCE == null) throw new AccessibilityException("not_windows");
        releaseHeld();
        WinDef.HWND top = findWindow(query);
        if (top == null) return null;
        WinDef.HWND content = findChild(top, RENDER_WINDOW_CLASS);
        if (content == null) return null;
        PointerByReference out = new PointerByReference();
        WinNT.HRESULT hr = Oleacc.INSTANCE.AccessibleObjectFromWindow(content, OBJID_CLIENT, new Guid.GUID.ByReference(IID_IACCESSIBLE), out);
        if (hr.intValue() != 0 || out.getValue() == null) throw new AccessibilityException("no_accessible_object");
        Dispatch root = keep(new Dispatch(out.getValue()));
        nodes = 0;
        return node(root, 0);
    }

    @Override
    public void press(AccessibleNode node) throws AccessibilityException {
        if (!(node.handle() instanceof Dispatch d) || !held.contains(d)) throw new AccessibilityException("stale_node");
        invoke(d, DISPID_DO_DEFAULT_ACTION, OleAuto.DISPATCH_METHOD, new Variant.VARIANT(0)).clear();
    }

    @Override
    public void close() {
        try {
            releaseHeld();
        } finally {
            // Balanced with the successful CoInitializeEx of this thread only.
            if (comInitialized) Ole32.INSTANCE.CoUninitialize();
        }
    }

    private AccessibleNode node(Dispatch acc, int depth) throws AccessibilityException {
        nodes++;
        int role = intProperty(acc, DISPID_ROLE);
        int state = intProperty(acc, DISPID_STATE);
        String name = stringProperty(acc, DISPID_NAME);
        String action = stringProperty(acc, DISPID_DEFAULT_ACTION);
        List<AccessibleNode> children = new ArrayList<>();
        if (depth < MAX_DEPTH) {
            int count = intProperty(acc, DISPID_CHILDCOUNT, -1);
            for (int i = 1; i <= count && nodes < MAX_NODES; i++) {
                Result child = invokeOrNull(acc, DISPID_CHILD, OleAuto.DISPATCH_PROPERTYGET, new Variant.VARIANT(i));
                if (child == null) continue;
                Object value = child.variant.getVarType().intValue() == Variant.VT_DISPATCH ? child.variant.getValue() : null;
                if (value instanceof Dispatch d && d.getPointer() != null) {
                    keep(d); // owned reference: released with the snapshot, not by VariantClear
                    children.add(node(d, depth + 1));
                } else {
                    child.clear(); // simple child id (text part): not needed
                }
            }
        }
        return new AccessibleNode(role, name, state, action, children, acc);
    }

    private Dispatch keep(Dispatch d) { held.add(d); return d; }

    private void releaseHeld() {
        for (Dispatch d : held) {
            try { d.Release(); } catch (RuntimeException ignored) { /* already gone with the launcher */ }
        }
        held.clear();
    }

    private record Result(Variant.VARIANT.ByReference variant) {
        void clear() { OleAuto.INSTANCE.VariantClear(variant); }
    }

    private int intProperty(Dispatch acc, int dispId) throws AccessibilityException { return intProperty(acc, dispId, 0); }

    private int intProperty(Dispatch acc, int dispId, int fallback) throws AccessibilityException {
        Result r = dispId == DISPID_CHILDCOUNT ? invokeOrNull(acc, dispId, OleAuto.DISPATCH_PROPERTYGET)
                : invokeOrNull(acc, dispId, OleAuto.DISPATCH_PROPERTYGET, new Variant.VARIANT(0));
        if (r == null) return fallback;
        try {
            int vt = r.variant.getVarType().intValue();
            return vt == Variant.VT_I4 || vt == Variant.VT_INT ? r.variant.intValue() : fallback;
        } finally { r.clear(); }
    }

    private String stringProperty(Dispatch acc, int dispId) throws AccessibilityException {
        Result r = invokeOrNull(acc, dispId, OleAuto.DISPATCH_PROPERTYGET, new Variant.VARIANT(0));
        if (r == null) return "";
        try {
            return r.variant.getVarType().intValue() == Variant.VT_BSTR ? r.variant.stringValue() : "";
        } finally { r.clear(); }
    }

    private Result invokeOrNull(Dispatch acc, int dispId, int flags, Variant.VARIANT... args) throws AccessibilityException {
        try { return invoke(acc, dispId, flags, args); }
        catch (AccessibilityException e) {
            if ("disconnected".equals(e.getMessage())) throw e;
            return null; // optional property not implemented by this element
        }
    }

    private Result invoke(Dispatch acc, int dispId, int flags, Variant.VARIANT... args) throws AccessibilityException {
        OleAuto.DISPPARAMS.ByReference params = new OleAuto.DISPPARAMS.ByReference();
        if (args.length > 0) params.setArgs(args);
        Variant.VARIANT.ByReference result = new Variant.VARIANT.ByReference();
        WinNT.HRESULT hr = acc.Invoke(new OaIdl.DISPID(dispId), new Guid.REFIID(Guid.IID_NULL), new WinDef.LCID(0),
                new WinDef.WORD(flags), params, result, null, new IntByReference());
        int code = hr.intValue();
        if (code == 0x80010108 || code == 0x800706BA || code == 0x80010012) throw new AccessibilityException("disconnected");
        if (code != 0) throw new AccessibilityException("hr_0x" + Integer.toHexString(code));
        return new Result(result);
    }

    // ---- windows: only the requested process and class are ever looked at ----

    private static WinDef.HWND findWindow(WindowQuery query) {
        WinDef.HWND[] found = new WinDef.HWND[1];
        char[] cls = new char[256];
        User32.INSTANCE.EnumWindows((hwnd, data) -> {
            int n = User32.INSTANCE.GetClassName(hwnd, cls, cls.length);
            if (n <= 0 || !query.windowClass().equalsIgnoreCase(new String(cls, 0, n))) return true;
            if (!User32.INSTANCE.IsWindowVisible(hwnd)) return true;
            IntByReference pid = new IntByReference();
            User32.INSTANCE.GetWindowThreadProcessId(hwnd, pid);
            if (!query.executableName().equalsIgnoreCase(executableName(pid.getValue()))) return true;
            found[0] = hwnd;
            return false;
        }, null);
        return found[0];
    }

    private static WinDef.HWND findChild(WinDef.HWND parent, String className) {
        WinDef.HWND[] found = new WinDef.HWND[1];
        char[] cls = new char[256];
        User32.INSTANCE.EnumChildWindows(parent, (hwnd, data) -> {
            int n = User32.INSTANCE.GetClassName(hwnd, cls, cls.length);
            if (n > 0 && className.equals(new String(cls, 0, n))) { found[0] = hwnd; return false; }
            return true;
        }, null);
        return found[0];
    }

    private static String executableName(int pid) {
        WinNT.HANDLE process = Kernel32.INSTANCE.OpenProcess(WinNT.PROCESS_QUERY_LIMITED_INFORMATION, false, pid);
        if (process == null) return "";
        try {
            char[] path = new char[1024];
            IntByReference size = new IntByReference(path.length);
            if (!Kernel32.INSTANCE.QueryFullProcessImageName(process, 0, path, size)) return "";
            String full = new String(path, 0, size.getValue());
            return full.substring(full.lastIndexOf('\\') + 1).toLowerCase(Locale.ROOT);
        } finally {
            Kernel32.INSTANCE.CloseHandle(process);
        }
    }
}
