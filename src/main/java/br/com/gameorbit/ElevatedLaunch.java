package br.com.gameorbit;

import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.platform.win32.Shell32;
import com.sun.jna.platform.win32.ShellAPI;
import com.sun.jna.platform.win32.WinUser;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Starts one program with administrator rights through the standard Windows elevation prompt (UAC):
 * {@code ShellExecuteEx} with the {@code runas} verb. GameOrbit itself is never elevated, UAC is never
 * bypassed or pre-approved, and the user can always decline: that is reported as {@link Status#CANCELLED},
 * not as an error.
 *
 * <p>The request is built from the plan's executable, its arguments (one per line in the game's settings)
 * quoted for Windows, and the working directory, so nothing is interpreted by a shell.
 */
final class ElevatedLaunch {
    private ElevatedLaunch() {}

    /** The user declined the UAC prompt. */
    static final int ERROR_CANCELLED = 1223;

    enum Status { STARTED, CANCELLED, FAILED }

    record Result(Status status, int code) {}

    /** What is handed to Windows: the program, its quoted parameters and the working folder (null = the program's). */
    record Request(String file, String parameters, String directory) {}

    interface Runner {
        Result run(Request request);
    }

    /** @param command executable first, then its arguments */
    static Request request(List<String> command, Path workingDirectory) {
        if (command == null || command.isEmpty()) throw new IllegalArgumentException("no executable");
        List<String> args = command.subList(1, command.size());
        return new Request(command.get(0), join(args), workingDirectory == null ? null : workingDirectory.toString());
    }

    static String join(List<String> args) {
        List<String> quoted = new ArrayList<>(args.size());
        for (String a : args) quoted.add(quote(a));
        return String.join(" ", quoted);
    }

    /**
     * Quotes one argument the way {@code CommandLineToArgvW} and the C runtime read it back: empty or
     * spaced arguments are wrapped in quotes, quotes are escaped, and backslashes are doubled only where
     * they precede a quote.
     */
    static String quote(String arg) {
        if (arg == null || arg.isEmpty()) return "\"\"";
        boolean needs = false;
        for (int i = 0; i < arg.length(); i++) {
            char c = arg.charAt(i);
            if (c == ' ' || c == '\t' || c == '"' || c == '\n' || c == '\u000b') {
                needs = true;
                break;
            }
        }
        if (!needs) return arg;
        StringBuilder out = new StringBuilder("\"");
        int backslashes = 0;
        for (int i = 0; i < arg.length(); i++) {
            char c = arg.charAt(i);
            if (c == '\\') {
                backslashes++;
            } else if (c == '"') {
                out.append("\\".repeat(backslashes * 2 + 1)).append('"');
                backslashes = 0;
            } else {
                out.append("\\".repeat(backslashes)).append(c);
                backslashes = 0;
            }
        }
        out.append("\\".repeat(backslashes * 2)).append('"');
        return out.toString();
    }

    /** The real Windows implementation (the only place that calls the shell). */
    static final Runner SHELL = request -> {
        if (!Platform.isWindows()) return new Result(Status.FAILED, 0);
        try {
            ShellAPI.SHELLEXECUTEINFO info = new ShellAPI.SHELLEXECUTEINFO();
            info.fMask = 0x00000100; // SEE_MASK_NOASYNC: this thread has no message loop
            info.lpVerb = "runas";
            info.lpFile = request.file();
            info.lpParameters = request.parameters().isEmpty() ? null : request.parameters();
            info.lpDirectory = request.directory();
            info.nShow = WinUser.SW_SHOWNORMAL;
            if (Shell32.INSTANCE.ShellExecuteEx(info)) return new Result(Status.STARTED, 0);
            int error = Native.getLastError();
            return new Result(error == ERROR_CANCELLED ? Status.CANCELLED : Status.FAILED, error);
        } catch (LinkageError | RuntimeException e) {
            return new Result(Status.FAILED, 0);
        }
    };
}
