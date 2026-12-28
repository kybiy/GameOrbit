package br.com.gameorbit;

import br.com.gameorbit.localgames.GameIdentity;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

import static br.com.gameorbit.ProcessMatcher.*;

/**
 * Games that run inside another program (a compatibility layer or a runner): the process in the list is the
 * host, kept in any folder, and the game's own executable only appears as one of its arguments, for example
 * {@code host.exe run "D:\Games\X\x.exe" ...}.
 *
 * <p>Only manual games are matched this way, and only when the executable is one of the first two arguments
 * (alone or after a verb such as {@code run}), so tools that merely receive a file further on do not count.
 * Launchers, helpers, shells and Windows' own programs are never hosts.
 *
 * <p>Privacy: the arguments are reduced at once to the path of the matched executable, or to nothing when no
 * library game matches. Every other argument is discarded and never cached, logged or shown.
 */
final class HostedGameRules {
    static final String EVIDENCE = "evidence:hosted;exe=";

    private HostedGameRules() {}

    /** True when the arguments of this program may be looked at. Java has its own rules ({@link JavaProcessRules}). */
    static boolean mayHost(String hostPath) {
        String path = normalize(hostPath), name = extractFileName(path);
        if (!name.endsWith(".exe") || LAUNCHER_EXES.contains(name) || GENERIC_EXE_NAMES.contains(name)
                || isHelperExecutablePattern(name) || name.equals("gameorbit.exe")) return false;
        String windows = normalize(System.getenv("SystemRoot"));
        return windows.isEmpty() || !path.startsWith(windows + "/");
    }

    /** Evidence to keep for a process, or "" when its arguments do not name an executable of a library game. */
    static String evidence(String commandLine, String hostPath, Collection<Game> games) {
        if (commandLine == null || commandLine.isBlank() || !mayHost(hostPath)) return "";
        List<String> args = firstTokens(commandLine, 3);
        for (int i = 1; i < args.size(); i++) {
            String exe = normalize(args.get(i));
            if (!isAbsoluteExe(exe) || exe.equals(normalize(hostPath))) continue;
            return games(EVIDENCE + exe, games).isEmpty() ? "" : EVIDENCE + exe;
        }
        return "";
    }

    /** Manual games the evidence belongs to: the exact executable first, otherwise the deepest install folder. */
    static List<Game> games(String evidence, Collection<Game> games) {
        if (evidence == null || !evidence.startsWith(EVIDENCE)) return List.of();
        String exe = evidence.substring(EVIDENCE.length());
        List<Game> exact = new ArrayList<>(), inFolder = new ArrayList<>();
        int deepest = 0;
        for (Game g : games) {
            if (!g.installed() || !g.manual()) continue;
            String monitored = normalize(g.monitorOverride());
            if (exe.equals(monitored.isEmpty() ? normalize(g.executable()) : monitored)) {
                exact.add(g);
                continue;
            }
            // A monitored executable chosen by the user is exact: nothing else of the folder counts.
            String root = trimSlash(normalize(g.folder()));
            if (!monitored.isEmpty() || root.isEmpty() || !exe.startsWith(root + "/")
                    || GameIdentity.broad(root.replace('/', '\\')) || isHelperExecutablePattern(extractFileName(exe))) continue;
            if (root.length() > deepest) {
                deepest = root.length();
                inFolder.clear();
            }
            if (root.length() == deepest) inFolder.add(g);
        }
        return exact.isEmpty() ? inFolder : exact;
    }

    private static String trimSlash(String path) {
        return path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
    }

    private static boolean isAbsoluteExe(String path) {
        return path.endsWith(".exe") && !path.contains("/../") && (path.startsWith("//") || path.matches("^[a-z]:/.*"));
    }

    /** The first tokens of a Windows command line; quotes group words and are removed. */
    static List<String> firstTokens(String commandLine, int max) {
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false, any = false;
        for (int i = 0; i < commandLine.length() && out.size() < max; i++) {
            char c = commandLine.charAt(i);
            if (c == '"') {
                quoted = !quoted;
                any = true;
            } else if (Character.isWhitespace(c) && !quoted) {
                if (any) out.add(current.toString());
                current.setLength(0);
                any = false;
            } else {
                current.append(c);
                any = true;
            }
        }
        if (any && out.size() < max) out.add(current.toString());
        return out;
    }
}
