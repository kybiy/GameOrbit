package br.com.gameorbit;

import java.util.*;
import java.util.concurrent.TimeUnit;

/** Reads the Windows Registry through {@code reg query} (read-only, 3 s timeout). Failures are recorded in {@link DetectionIssues}. */
public final class WindowsRegistry {
    private WindowsRegistry() {}

    public static String registryValue(String key, String name) {
        if (!System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("windows")) return "";
        try {
            Process p = new ProcessBuilder("reg", "query", key, "/v", name).redirectErrorStream(true).start();
            if (!p.waitFor(3, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return "";
            }
            String output = new String(p.getInputStream().readAllBytes(), java.nio.charset.Charset.defaultCharset());
            for (String line : output.split("\\R")) {
                String[] parts = line.trim().split("\\s{2,}", 3);
                if (parts.length == 3 && parts[0].equalsIgnoreCase(name)) return cleanRegistryText(parts[2]);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            DetectionIssues.record(DetectionIssues.platformForRegistryKey(key), "Registry read", e);
        }
        return "";
    }

    public static Map<String, String> registryValues(String key) {
        if (!System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("windows")) return Map.of();
        Map<String, String> out = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        try {
            Process p = new ProcessBuilder("reg", "query", key).redirectErrorStream(true).start();
            if (!p.waitFor(3, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return Map.of();
            }
            String output = new String(p.getInputStream().readAllBytes(), java.nio.charset.Charset.defaultCharset());
            for (String line : output.split("\\R")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.toLowerCase(Locale.ROOT).startsWith("hkey_")) continue;
                String[] parts = trimmed.split("\\s{2,}", 3);
                if (parts.length == 3 && !parts[0].isBlank()) {
                    out.put(parts[0].trim(), cleanRegistryText(parts[2]));
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            DetectionIssues.record(DetectionIssues.platformForRegistryKey(key), "Registry read", e);
        }
        return out;
    }

    public static List<String> registrySubkeys(String key) {
        if (!System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("windows")) return List.of();
        List<String> out = new ArrayList<>();
        String prefix = key.toLowerCase(Locale.ROOT) + "\\";
        try {
            Process p = new ProcessBuilder("reg", "query", key).redirectErrorStream(true).start();
            if (!p.waitFor(3, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return List.of();
            }
            String output = new String(p.getInputStream().readAllBytes(), java.nio.charset.Charset.defaultCharset());
            for (String line : output.split("\\R")) {
                String trimmed = line.trim();
                if (trimmed.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                    out.add(trimmed);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            DetectionIssues.record(DetectionIssues.platformForRegistryKey(key), "Registry read", e);
        }
        return List.copyOf(out);
    }

    static String cleanRegistryText(String raw) {
        if (raw == null) return "";
        int cut = raw.length();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\0' || (c < 0x20 && c != '\t')) {
                cut = i;
                break;
            }
        }
        return raw.substring(0, cut).strip();
    }
}
