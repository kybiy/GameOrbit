package br.com.gameorbit;

import br.com.gameorbit.service.diagnostics.DiagnosticSanitizer;

import java.time.Instant;
import java.util.*;

/**
 * Bounded, de-duplicated record of failures that detection used to swallow silently
 * (registry reads, unreadable folders, malformed per-entry data...).
 *
 * <p>Each distinct (platform, operation, reason) is kept once with a counter, so a failure that
 * repeats on every scan neither floods the log nor grows memory. Reasons are sanitized before
 * storage: no credentials, tokens or personal paths leave this class.
 */
public final class DetectionIssues {
    public record Issue(String platform, String operation, String reason,
                        Instant firstSeen, Instant lastSeen, int count) {}

    static final int MAX_ISSUES = 64;
    private static final int MAX_REASON = 300;

    private static final LinkedHashMap<String, Issue> ISSUES = new LinkedHashMap<>();
    private static final Set<String> UNLOGGED = new LinkedHashSet<>();

    private DetectionIssues() {}

    public static void record(String platform, String operation, Throwable error) {
        String reason = error == null ? "unknown"
                : error.getClass().getSimpleName()
                + (error.getMessage() == null || error.getMessage().isBlank() ? "" : ": " + error.getMessage());
        record(platform, operation, reason);
    }

    public static void record(String platform, String operation, String reason) {
        String p = platform == null || platform.isBlank() ? "Local" : platform;
        String op = operation == null ? "" : operation;
        String r = DiagnosticSanitizer.sanitize(Objects.toString(reason, "")).replaceAll("\\s+", " ").strip();
        if (r.length() > MAX_REASON) r = r.substring(0, MAX_REASON) + "…";
        String key = p + '|' + op + '|' + r;
        Instant now = Instant.now();
        synchronized (ISSUES) {
            Issue old = ISSUES.remove(key);
            if (old == null) {
                ISSUES.put(key, new Issue(p, op, r, now, now, 1));
                UNLOGGED.add(key);
                while (ISSUES.size() > MAX_ISSUES) {
                    String eldest = ISSUES.keySet().iterator().next();
                    ISSUES.remove(eldest);
                    UNLOGGED.remove(eldest);
                }
            } else {
                ISSUES.put(key, new Issue(p, op, r, old.firstSeen(), now, old.count() + 1));
            }
        }
    }

    /** All known issues, oldest first. */
    public static List<Issue> snapshot() {
        synchronized (ISSUES) {
            return List.copyOf(ISSUES.values());
        }
    }

    /** Issues seen for the first time since the previous call: log these once, never the repeats. */
    public static List<Issue> drainNew() {
        synchronized (ISSUES) {
            List<Issue> out = new ArrayList<>(UNLOGGED.size());
            for (String k : UNLOGGED) {
                Issue i = ISSUES.get(k);
                if (i != null) out.add(i);
            }
            UNLOGGED.clear();
            return out;
        }
    }

    public static String describe(Issue i) {
        return i.operation() + ": " + i.reason() + (i.count() > 1 ? " (" + i.count() + "x)" : "");
    }

    /** Platform a registry key belongs to, for attribution in the diagnostics panel. */
    static String platformForRegistryKey(String key) {
        String k = key == null ? "" : key.toLowerCase(Locale.ROOT);
        if (k.contains("valve\\steam") || k.contains("\\steam\\")) return "Steam";
        if (k.contains("epicgames")) return "Epic Games";
        if (k.contains("loadingbay")) return "Loading Bay";
        return "Local";
    }

    static void clearForTests() {
        synchronized (ISSUES) {
            ISSUES.clear();
            UNLOGGED.clear();
        }
    }
}
