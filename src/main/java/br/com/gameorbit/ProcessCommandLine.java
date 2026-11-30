package br.com.gameorbit;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinNT;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;

/**
 * Reads another process's command line on Windows with the same documented, read-only query
 * Task Manager uses (NtQueryInformationProcess / ProcessCommandLineInformation, Windows 8.1+),
 * opened with PROCESS_QUERY_LIMITED_INFORMATION. ProcessHandle.Info on Windows does not expose
 * arguments of other processes, which Minecraft Java identification depends on.
 *
 * <p>The result can contain secrets (e.g. Minecraft --accessToken); callers must keep it in
 * memory only and never log or display it. See {@link Playtime#redactCommandLine(String)}.
 */
final class ProcessCommandLine {
    private static final int PROCESS_COMMAND_LINE_INFORMATION = 60;
    private static final int STATUS_INFO_LENGTH_MISMATCH = 0xC0000004;
    private static final int MAX_BYTES = 64 * 1024;

    private interface NtDll extends StdCallLibrary {
        NtDll INSTANCE = Native.load("ntdll", NtDll.class);
        int NtQueryInformationProcess(WinNT.HANDLE process, int infoClass, Pointer info, int length, IntByReference returned);
    }

    private ProcessCommandLine() {}

    /** Returns the command line, or "" when unavailable (other user, elevated, exited, non-Windows). */
    static String query(long pid) {
        if (!Platform.isWindows() || pid <= 0) return "";
        WinNT.HANDLE h = null;
        try {
            h = Kernel32.INSTANCE.OpenProcess(WinNT.PROCESS_QUERY_LIMITED_INFORMATION, false, (int) pid);
            if (h == null || WinBase.INVALID_HANDLE_VALUE.equals(h)) return "";
            IntByReference needed = new IntByReference();
            int status = NtDll.INSTANCE.NtQueryInformationProcess(h, PROCESS_COMMAND_LINE_INFORMATION, null, 0, needed);
            int size = needed.getValue();
            if ((status != STATUS_INFO_LENGTH_MISMATCH && status != 0) || size <= 0 || size > MAX_BYTES) return "";
            Memory buffer = new Memory(size);
            if (NtDll.INSTANCE.NtQueryInformationProcess(h, PROCESS_COMMAND_LINE_INFORMATION, buffer, size, needed) != 0) return "";
            // UNICODE_STRING { USHORT Length; USHORT MaximumLength; PWSTR Buffer; } followed by the text.
            int bytes = buffer.getShort(0) & 0xFFFF;
            Pointer text = buffer.getPointer(Native.POINTER_SIZE);
            if (bytes == 0 || text == null) return "";
            return new String(text.getCharArray(0, bytes / 2));
        } catch (LinkageError | RuntimeException e) {
            return "";
        } finally {
            if (h != null && !WinBase.INVALID_HANDLE_VALUE.equals(h)) Kernel32.INSTANCE.CloseHandle(h);
        }
    }
}
