package br.com.gameorbit;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Decides whether a running RobloxPlayerBeta.exe is inside an experience, using only the
 * client's own local logs (%LOCALAPPDATA%\Roblox\logs\*_Player_*.log), the same markers
 * community tools rely on. The process alone means nothing: since 2023 the same executable
 * hosts the home menu and keeps running in the tray.
 *
 * <p>Only the in-experience state is kept; log lines (which contain server addresses and
 * IDs) are never stored or exposed. Files are tailed incrementally. When no log is
 * readable the answer is conservative: not in an experience, so no time is counted.
 */
final class RobloxActivity {
    enum State { IN_EXPERIENCE, NO_EXPERIENCE, LOG_UNAVAILABLE }

    static final String JOINING = "! Joining game";
    static final String JOINED = "[FLog::Network] serverId:";
    static final String DISCONNECTED = "Time to disconnect replication data";
    static final String LEFT = "leaveUGCGameInternal";

    private static final long START_SLACK_MS = 10_000;
    private static final long RELIST_MS = 10_000;
    private static final int CHUNK = 512 * 1024;

    private record Tail(long offset, boolean inExperience) {}

    private final Path logs;
    private final Map<Path, Tail> tails = new HashMap<>();
    private List<Path> files = List.of();
    private long listedAt;
    private volatile State lastState = State.NO_EXPERIENCE;

    RobloxActivity(Path logs) { this.logs = logs; }

    static RobloxActivity system() {
        return new RobloxActivity(Path.of(Detector.env("LOCALAPPDATA", "Roblox/logs")));
    }

    State lastState() { return lastState; }

    synchronized boolean inExperience(Optional<Instant> processStart) {
        State state = evaluate(processStart.orElse(null));
        lastState = state;
        return state == State.IN_EXPERIENCE;
    }

    private State evaluate(Instant start) {
        long now = System.currentTimeMillis();
        if (now - listedAt > RELIST_MS || files.isEmpty()) {
            files = list();
            listedAt = now;
            tails.keySet().retainAll(files);
        }
        List<Path> mine = owned(start);
        if (mine.isEmpty()) { // a new process may have just created its log (one cheap listing per poll)
            files = list();
            listedAt = now;
            mine = owned(start);
        }
        if (mine.isEmpty()) return State.LOG_UNAVAILABLE;
        boolean any = false, readable = false;
        for (Path file : mine) {
            Tail tail = advance(file, tails.getOrDefault(file, new Tail(0, false)));
            if (tail == null) continue;
            readable = true;
            tails.put(file, tail);
            any |= tail.inExperience();
        }
        if (!readable) return State.LOG_UNAVAILABLE;
        return any ? State.IN_EXPERIENCE : State.NO_EXPERIENCE;
    }

    /** Logs written since the process started; without a known start only the newest ones can be its own. */
    private List<Path> owned(Instant start) {
        long since = start == null ? Long.MIN_VALUE : start.toEpochMilli() - START_SLACK_MS;
        return files.stream().filter(p -> modified(p) >= since).limit(start == null ? 3 : files.size()).toList();
    }

    private List<Path> list() {
        if (!Files.isDirectory(logs)) return List.of();
        try (Stream<Path> s = Files.list(logs)) {
            return s.filter(p -> {
                String n = p.getFileName().toString();
                return n.contains("_Player_") && n.endsWith(".log");
            }).sorted((a, b) -> Long.compare(modified(b), modified(a)))
              .limit(8)
              .toList();
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }

    private static long modified(Path p) {
        try { return Files.getLastModifiedTime(p).toMillis(); } catch (IOException e) { return Long.MIN_VALUE; }
    }

    /** Reads only complete new lines; returns null when the file cannot be read. */
    private static Tail advance(Path file, Tail tail) {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            long length = in.length();
            long offset = length < tail.offset() ? 0 : tail.offset(); // rotated/truncated
            boolean state = length < tail.offset() ? false : tail.inExperience();
            // Chunked so a large first read keeps memory bounded without skipping any marker.
            while (length - offset > 0) {
                byte[] buf = new byte[(int) Math.min(CHUNK, length - offset)];
                in.seek(offset);
                in.readFully(buf);
                int end = lastNewline(buf);
                if (end < 0) {
                    if (buf.length < CHUNK) break; // incomplete line: wait for the rest
                    offset += buf.length;          // absurdly long line: skip it
                    continue;
                }
                state = scan(new String(buf, 0, end + 1, StandardCharsets.ISO_8859_1), state);
                offset += end + 1;
            }
            return new Tail(offset, state);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static int lastNewline(byte[] buf) {
        for (int i = buf.length - 1; i >= 0; i--) if (buf[i] == '\n') return i;
        return -1;
    }

    /** Last marker wins; a teleport logs a disconnect immediately followed by a new join. */
    static boolean scan(String text, boolean state) {
        for (String line : text.split("\n")) {
            if (line.contains(JOINING) || line.contains(JOINED)) state = true;
            else if (line.contains(DISCONNECTED) || line.contains(LEFT)) state = false;
        }
        return state;
    }
}
