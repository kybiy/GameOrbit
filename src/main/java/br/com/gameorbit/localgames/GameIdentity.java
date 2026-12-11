package br.com.gameorbit.localgames;

import br.com.gameorbit.Game;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Who a game is, for deciding whether a local candidate is already in the library. Identity comes from
 * paths and platform ids, never from names: two games called alike (editions, separate installations)
 * stay separate, and a game moved to another drive keeps its history through
 * {@code Library.relinkExecutable} rather than becoming a second entry.
 */
public final class GameIdentity {
    private static final Set<String> BROAD_NAMES = Set.of("games", "jogos", "game", "program files", "program files (x86)",
            "steamlibrary", "apps", "software", "downloads", "desktop", "documents", "users", "programs");

    private GameIdentity() {}

    /** Canonical key of a file or folder: real path when it exists, lower case, backslashes, no trailing separator. */
    public static String key(Path p) {
        if (p == null) return "";
        Path q;
        try {
            q = Files.exists(p) ? p.toRealPath() : p.toAbsolutePath().normalize();
        } catch (IOException | RuntimeException e) {
            q = p.toAbsolutePath().normalize();
        }
        return key(q.toString());
    }

    public static String key(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String s = raw.strip().replace('/', '\\').toLowerCase(Locale.ROOT);
        while (s.length() > 3 && s.endsWith("\\")) s = s.substring(0, s.length() - 1);
        return s;
    }

    /** A folder that holds many games (a drive root, "Games", "Program Files"...): never evidence for a single game. */
    public static boolean broad(String dirKey) {
        if (dirKey.isEmpty()) return true;
        int depth = 0;
        for (String part : dirKey.split("\\\\")) if (!part.isEmpty() && !part.endsWith(":")) depth++;
        if (depth == 0) return true;
        String last = dirKey.substring(dirKey.lastIndexOf('\\') + 1);
        return BROAD_NAMES.contains(last);
    }

    static boolean inside(String outer, String inner) {
        String prefix = outer.endsWith("\\") ? outer : outer + "\\";
        return inner.startsWith(prefix);
    }

    /** The games the library already holds, by executable and by folder. */
    public static final class Index {
        private final Map<String, String> exes = new HashMap<>();
        private final Map<String, String> dirs = new HashMap<>();

        public Index(Collection<Game> games) {
            for (Game g : games) {
                put(exes, g.executable(), g.id());
                put(exes, g.monitorOverride(), g.id());
                put(dirs, g.folder(), g.id());
                if (g.executable() != null && !g.executable().isBlank()) {
                    Path parent = Path.of(g.executable()).getParent();
                    if (parent != null) put(dirs, parent.toString(), g.id());
                }
            }
        }

        private static void put(Map<String, String> map, String raw, String id) {
            if (raw == null || raw.isBlank()) return;
            String k;
            try {
                // Same canonical form as the candidate side (real path: short 8.3 names and spelling resolved).
                k = key(Path.of(raw.strip()));
            } catch (RuntimeException e) {
                k = key(raw);
            }
            if (!k.isEmpty()) map.putIfAbsent(k, id);
        }

        /** Id of the library game this executable or folder already belongs to. */
        public Optional<String> knownGame(Path exe, Path installDir) {
            String e = key(exe);
            if (exes.containsKey(e)) return Optional.of(exes.get(e));
            String d = key(installDir);
            if (d.isEmpty() || broad(d)) return Optional.empty();
            if (dirs.containsKey(d)) return Optional.of(dirs.get(d));
            for (var entry : dirs.entrySet()) {
                String known = entry.getKey();
                if (broad(known)) continue;
                if (inside(known, d) || inside(d, known)) return Optional.of(entry.getValue());
            }
            return Optional.empty();
        }
    }
}
