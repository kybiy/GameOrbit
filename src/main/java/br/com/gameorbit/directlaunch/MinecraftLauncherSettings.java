package br.com.gameorbit.directlaunch;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The one change direct launch needs in the official Minecraft Launcher: the CEF option
 * {@value #OPTION} in {@code additionalCEFOptions} of {@code %APPDATA%\.minecraft\launcher_settings.json}
 * (a list of Chromium switches, documented by the Minecraft Wiki), so that the launcher page is
 * exposed to accessibility clients. It takes effect the next time the launcher starts.
 *
 * <p>Only done when the user turns the experimental option on, and undone when it is turned off.
 * Every other setting and option in the file is kept as is: the file is edited textually (only that
 * array), written atomically, and a copy of the original is kept next to GameOrbit's data before
 * the first change. A file that cannot be understood is never modified.
 */
public final class MinecraftLauncherSettings {
    public static final String OPTION = "force-renderer-accessibility";
    private static final Pattern KEY = Pattern.compile("\"additionalCEFOptions\"\\s*:\\s*\\[([^\\[\\]]*)\\]");
    private static final Pattern STRING = Pattern.compile("\\s*\"((?:[^\"\\\\]|\\\\.)*)\"\\s*");

    private final Path file;
    private final Path backup;

    public MinecraftLauncherSettings(Path file, Path backup) {
        this.file = file;
        this.backup = backup;
    }

    /** Default location of the official launcher's settings (Xbox app and classic installs share it). */
    public static Path defaultFile() {
        String appData = System.getenv("APPDATA");
        return appData == null ? null : Path.of(appData, ".minecraft", "launcher_settings.json");
    }

    public boolean available() { return file != null && Files.isRegularFile(file); }

    public boolean enabled() throws IOException {
        return available() && options(read()).contains(OPTION);
    }

    /** Adds the option (no change if present). */
    public void enable() throws IOException {
        String text = read();
        List<String> options = options(text);
        if (options.contains(OPTION)) return;
        options.add(OPTION);
        write(text, options);
    }

    /** Removes only GameOrbit's option; other CEF options stay. An array left empty is kept (harmless). */
    public void disable() throws IOException {
        if (!available()) return;
        String text = read();
        List<String> options = options(text);
        if (!options.remove(OPTION)) return;
        write(text, options);
    }

    private String read() throws IOException {
        if (!available()) throw new IOException("launcher_settings.json not found");
        String text = Files.readString(file, StandardCharsets.UTF_8);
        String trimmed = text.strip();
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) throw new IOException("launcher_settings.json is not a JSON object");
        return text;
    }

    /** Current options; an array with anything other than plain strings is refused. */
    static List<String> options(String text) throws IOException {
        Matcher m = KEY.matcher(text);
        List<String> out = new ArrayList<>();
        if (!m.find()) return out;
        String body = m.group(1);
        if (body.isBlank()) return out;
        for (String part : body.split(",", -1)) {
            Matcher s = STRING.matcher(part);
            if (!s.matches()) throw new IOException("additionalCEFOptions has an unexpected format");
            out.add(s.group(1).replace("\\\"", "\"").replace("\\\\", "\\"));
        }
        return out;
    }

    static String withOptions(String text, List<String> options) {
        StringBuilder array = new StringBuilder("[");
        for (int i = 0; i < options.size(); i++) {
            if (i > 0) array.append(", ");
            array.append('"').append(options.get(i).replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
        }
        array.append(']');
        Matcher m = KEY.matcher(text);
        if (m.find()) return text.substring(0, m.start()) + "\"additionalCEFOptions\": " + array + text.substring(m.end());
        int open = text.indexOf('{');
        boolean empty = text.substring(open + 1).strip().equals("}");
        return text.substring(0, open + 1) + "\n  \"additionalCEFOptions\": " + array + (empty ? "\n" : ",") + text.substring(open + 1);
    }

    private void write(String original, List<String> options) throws IOException {
        if (backup != null && !Files.exists(backup)) {
            Files.createDirectories(backup.toAbsolutePath().getParent());
            Files.copy(file, backup);
        }
        String updated = withOptions(original, options);
        Path tmp = Files.createTempFile(file.toAbsolutePath().getParent(), "launcher_settings-", ".tmp");
        try {
            Files.writeString(tmp, updated, StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
