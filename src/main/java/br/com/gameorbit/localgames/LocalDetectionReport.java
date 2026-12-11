package br.com.gameorbit.localgames;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * A text report of one detection run that another person can send back: what was found, how sure the detector
 * was and why. Personal information is removed: the user profile, user name and machine name are replaced by
 * placeholders and known Windows folders are written as environment variables. No game is added and nothing is
 * uploaded; the user decides what to do with the file.
 */
public final class LocalDetectionReport {
    private LocalDetectionReport() {}

    /** Replaces personal path parts. {@code env} is the environment lookup (System::getenv in production). */
    public static Function<String, String> redactor(Function<String, String> env) {
        Map<String, String> roots = new LinkedHashMap<>();
        // Longest first so %LOCALAPPDATA% wins over %USERPROFILE%.
        for (String var : List.of("LOCALAPPDATA", "APPDATA", "ProgramFiles(x86)", "ProgramFiles", "ProgramData", "USERPROFILE", "SystemRoot")) {
            String v = env.apply(var);
            if (v != null && !v.isBlank()) roots.put(v.strip().replace('/', '\\'), "%" + var + "%");
        }
        String user = env.apply("USERNAME");
        String host = env.apply("COMPUTERNAME");
        return text -> {
            if (text == null) return "";
            String out = text.replace('/', '\\');
            List<Map.Entry<String, String>> sorted = new ArrayList<>(roots.entrySet());
            sorted.sort((a, b) -> b.getKey().length() - a.getKey().length());
            for (var e : sorted) out = replaceIgnoreCase(out, e.getKey(), e.getValue());
            if (user != null && user.length() > 2) out = replaceIgnoreCase(out, user, "<user>");
            if (host != null && host.length() > 2) out = replaceIgnoreCase(out, host, "<computer>");
            return out;
        };
    }

    private static String replaceIgnoreCase(String text, String find, String with) {
        if (find.isEmpty()) return text;
        String lower = text.toLowerCase(Locale.ROOT), f = find.toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder();
        int i = 0;
        for (int at; (at = lower.indexOf(f, i)) >= 0; i = at + f.length()) out.append(text, i, at).append(with);
        return out.append(text.substring(i)).toString();
    }

    public static String build(LocalGameDetector.Result result, String appVersion, Function<String, String> redact) {
        StringBuilder s = new StringBuilder();
        var st = result.stats();
        s.append("GameOrbit local game detection report\n");
        s.append("Version: ").append(appVersion).append("\nGenerated: ").append(Instant.now()).append('\n');
        s.append("Personal information is redacted (user profile, user name, computer name). Nothing was added to the library.\n\n");
        s.append(String.format(Locale.ROOT, "Scan: %d ms, %d suggestions, %d evidence items, %d folders examined, %d helpers ignored, %d already in the library, %d excluded, %d rejected%s%n%n",
                st.millis(), result.candidates().size(), st.hints(), st.directories(), st.helpers(), st.known(), st.excluded(), st.rejected(),
                st.cancelled() ? " (stopped early)" : ""));
        Map<LocalCandidate.Confidence, Long> by = result.candidates().stream().collect(Collectors.groupingBy(LocalCandidate::confidence, Collectors.counting()));
        s.append("By confidence: ").append(by).append("\n\n");
        int n = 0;
        for (LocalCandidate c : result.candidates()) {
            s.append(++n).append(". ").append(c.displayName()).append("  [").append(c.confidence()).append(", score ").append(c.score()).append("]\n");
            s.append("   executable: ").append(redact.apply(c.exe().toString())).append('\n');
            s.append("   folder:     ").append(redact.apply(c.installDir().toString())).append('\n');
            s.append("   engine:     ").append(c.engine().map(Enum::name).orElse("-")).append("   sources: ").append(c.sources()).append('\n');
            s.append("   reasons:    ").append(c.reasons()).append('\n');
            if (!c.publisher().isBlank()) s.append("   publisher:  ").append(c.publisher()).append('\n');
            if (!c.relinkGameId().isEmpty()) s.append("   looks like a moved game already in the library\n");
        }
        if (result.candidates().isEmpty()) s.append("No candidates.\n");
        return s.toString();
    }

    /** Convenience for the dialog. */
    public static String build(LocalGameDetector.Result result, String appVersion, Path unused) {
        return build(result, appVersion, redactor(System::getenv));
    }
}
