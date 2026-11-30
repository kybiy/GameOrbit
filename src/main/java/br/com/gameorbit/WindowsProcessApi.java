package br.com.gameorbit;

import com.sun.jna.Native;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.Tlhelp32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinNT;
import com.sun.jna.ptr.IntByReference;

import java.time.Instant;
import java.util.*;
import java.util.stream.Stream;

import br.com.gameorbit.Playtime.*;

import static br.com.gameorbit.ProcessMatcher.*;

/**
 * Native Windows calls (JNA) used by the monitor: a Toolhelp32 snapshot of process names and the
 * limited-access query of an executable path and start time ({@code QueryFullProcessImageName},
 * {@code GetProcessTimes}). Read-only; no process memory is read and nothing is injected.
 * The command line of Java processes is read separately by {@link ProcessCommandLine}.
 */
final class WindowsProcessApi {
    private WindowsProcessApi() {}

    static Map<Long, String> snapshotWindowsProcessNames() {
        Map<Long, String> names = new HashMap<>();
        try {
            WinNT.HANDLE snap = Kernel32.INSTANCE.CreateToolhelp32Snapshot(Tlhelp32.TH32CS_SNAPPROCESS, new WinDef.DWORD(0));
            if (snap == null || WinBase.INVALID_HANDLE_VALUE.equals(snap)) {
                return names;
            }
            try {
                Tlhelp32.PROCESSENTRY32 entry = new Tlhelp32.PROCESSENTRY32();
                if (Kernel32.INSTANCE.Process32First(snap, entry)) {
                    do {
                        long pid = entry.th32ProcessID.longValue();
                        String exe = Native.toString(entry.szExeFile).strip();
                        if (pid > 4 && !exe.isEmpty()) {
                            names.put(pid, exe);
                        }
                    } while (Kernel32.INSTANCE.Process32Next(snap, entry));
                }
            } finally {
                Kernel32.INSTANCE.CloseHandle(snap);
            }
        } catch (LinkageError | RuntimeException ignored) {
        }
        return names;
    }

    static ObservedProcess queryWindowsLimitedOrToolhelp(long pid, String toolhelpExeName) {
        try {
            WinNT.HANDLE h = Kernel32.INSTANCE.OpenProcess(WinNT.PROCESS_QUERY_LIMITED_INFORMATION, false, (int) pid);
            if (h != null && !WinBase.INVALID_HANDLE_VALUE.equals(h)) {
                try {
                    char[] buf = new char[1024];
                    IntByReference size = new IntByReference(buf.length);
                    String path = "";
                    if (Kernel32.INSTANCE.QueryFullProcessImageName(h, 0, buf, size) && size.getValue() > 0) {
                        path = new String(buf, 0, size.getValue());
                    }
                    Optional<Instant> start = Optional.empty();
                    WinBase.FILETIME creation = new WinBase.FILETIME();
                    WinBase.FILETIME exit = new WinBase.FILETIME();
                    WinBase.FILETIME kernel = new WinBase.FILETIME();
                    WinBase.FILETIME user = new WinBase.FILETIME();
                    if (Kernel32.INSTANCE.GetProcessTimes(h, creation, exit, kernel, user)) {
                        long ms = creation.toTime();
                        if (ms > 0) start = Optional.of(Instant.ofEpochMilli(ms));
                    }
                    if (!path.isBlank()) {
                        return new ObservedProcess(
                                pid,
                                start,
                                path,
                                extractFileName(path),
                                "",
                                "QueryFullProcessImageName",
                                true
                        );
                    }
                } finally {
                    Kernel32.INSTANCE.CloseHandle(h);
                }
            }
        } catch (LinkageError | RuntimeException ignored) {
        }

        if (toolhelpExeName != null && !toolhelpExeName.isBlank()) {
            return new ObservedProcess(
                    pid,
                    Optional.empty(),
                    "",
                    toolhelpExeName,
                    "",
                    "Toolhelp32NameOnly",
                    false
            );
        }
        return null;
    }
}
