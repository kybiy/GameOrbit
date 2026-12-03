package br.com.gameorbit.directlaunch;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * The one change direct launch needs in the official Minecraft Launcher: the CEF option
 * {@value #OPTION} in {@code additionalCEFOptions} of {@code %APPDATA%\.minecraft\launcher_settings.json}
 * (a list of Chromium switches), so that the launcher page is exposed to accessibility clients. It
 * takes effect the next time the launcher starts.
 *
 * <p>Editing rules (Beta 1):
 * <ul>
 *   <li>the whole file must be valid JSON (UTF-8, with or without BOM) with an object at the root and
 *       {@code additionalCEFOptions} at most once at the root, as an array of strings; anything else
 *       (invalid, ambiguous, other types) is never modified;</li>
 *   <li>only the characters of that array change (or one member is inserted after the opening
 *       brace when the key is missing); every other byte, the BOM and line endings are kept;</li>
 *   <li>who added the option is recorded: an option that existed before GameOrbit turned the feature
 *       on is never removed;</li>
 *   <li>the original file is copied once before the first change; writes are atomic and refused when
 *       the file changed after it was read (the launcher or the user wrote it meanwhile);</li>
 *   <li>nothing is written while the launcher runs: it writes its in-memory options back when it
 *       closes, so an edit made meanwhile would be lost or would overwrite its own changes.</li>
 * </ul>
 */
public final class MinecraftLauncherSettings {
    public static final String OPTION = "force-renderer-accessibility";
    static final String KEY = "additionalCEFOptions";
    private static final byte[] BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    private static final String OWNER_GAMEORBIT = "owner=gameorbit";
    private static final String OWNER_USER = "owner=user";
    private static final String OWNER_NONE = "owner=none";

    /** The file is not touched while the launcher runs (it rewrites its settings when it closes). */
    public static final class LauncherOpenException extends IOException {
        public LauncherOpenException() { super("Minecraft Launcher is running"); }
    }

    /** The file changed between reading and replacing it; nothing was written. */
    public static final class ConcurrentChangeException extends IOException {
        public ConcurrentChangeException() { super("launcher_settings.json changed while it was being edited"); }
    }

    /** Result of turning the option off. */
    public enum Removal { REMOVED, NOT_PRESENT, KEPT_PREEXISTING, KEPT_UNKNOWN_OWNER }

    /** Who put the option in the file, as far as GameOrbit can prove it. */
    public enum Owner { GAMEORBIT, USER, UNKNOWN }

    private final Path file;
    private final Path backup;
    private final Path ownerFile;
    private final BooleanSupplier launcherRunning;

    public MinecraftLauncherSettings(Path file, Path backup) {
        this(file, backup, backup == null ? null : backup.resolveSibling("minecraft-launcher-option.owner"), () -> false);
    }

    public MinecraftLauncherSettings(Path file, Path backup, Path ownerFile, BooleanSupplier launcherRunning) {
        this.file = file;
        this.backup = backup;
        this.ownerFile = ownerFile;
        this.launcherRunning = launcherRunning == null ? () -> false : launcherRunning;
    }

    /**
     * GameOrbit's files for this feature live in its data folder ({@code <data>\backups}): the copy of
     * the original settings and the owner record. Shared by the app and the uninstall cleanup.
     */
    public static MinecraftLauncherSettings forDataDir(Path settingsFile, Path data, BooleanSupplier launcherRunning) {
        Path backup = data.resolve("backups").resolve("minecraft-launcher_settings.original.json");
        return new MinecraftLauncherSettings(settingsFile, backup, backup.resolveSibling("minecraft-launcher-option.owner"), launcherRunning);
    }

    /** Default location of the official launcher's settings (Xbox app and classic installs share it). */
    public static Path defaultFile() {
        String appData = System.getenv("APPDATA");
        return appData == null ? null : Path.of(appData, ".minecraft", "launcher_settings.json");
    }

    public boolean available() { return file != null && Files.isRegularFile(file); }

    /** The launcher's own {@code locale} setting (e.g. "pt-BR"), or "" when absent or unreadable. */
    public String locale() {
        try {
            return available() ? read().locale() : "";
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    public boolean enabled() throws IOException {
        return available() && read().options().contains(OPTION);
    }

    /** Adds the option (no change if present; then it is recorded as the user's own). */
    public void enable() throws IOException {
        if (launcherRunning.getAsBoolean()) throw new LauncherOpenException();
        Snapshot s = read();
        if (s.options().contains(OPTION)) {
            if (owner() == Owner.UNKNOWN) recordOwner(OWNER_USER);
            return;
        }
        copyOriginalOnce(s);
        replace(s, s.withAdded());
        recordOwner(OWNER_GAMEORBIT);
    }

    /**
     * Removes the option only when GameOrbit added it. A pre-existing option (or one whose origin
     * cannot be proven) stays; other CEF options always stay. An array left empty is kept (harmless).
     */
    public Removal disable() throws IOException {
        if (!available()) { forgetOwner(); return Removal.NOT_PRESENT; }
        Snapshot s = read();
        if (!s.options().contains(OPTION)) { forgetOwner(); return Removal.NOT_PRESENT; }
        Owner owner = owner();
        if (owner == Owner.USER) { forgetOwner(); return Removal.KEPT_PREEXISTING; }
        if (owner == Owner.UNKNOWN) return Removal.KEPT_UNKNOWN_OWNER;
        if (launcherRunning.getAsBoolean()) throw new LauncherOpenException();
        replace(s, s.withoutOption());
        forgetOwner();
        return Removal.REMOVED;
    }

    /** Who added the option, as recorded when GameOrbit changed (or found) it. No record = unknown. */
    public Owner owner() {
        try {
            if (ownerFile == null || !Files.isRegularFile(ownerFile)) return Owner.UNKNOWN;
            String v = Files.readString(ownerFile, StandardCharsets.UTF_8).strip();
            if (v.equals(OWNER_GAMEORBIT)) return Owner.GAMEORBIT;
            if (v.equals(OWNER_USER)) return Owner.USER;
        } catch (IOException | RuntimeException e) {
            return Owner.UNKNOWN;
        }
        return Owner.UNKNOWN;
    }

    /**
     * One-time record for settings changed by Alpha 5, which kept no owner. Alpha 5 copied the file
     * before its only write, so: copy without the option = GameOrbit added it; copy with it = it was
     * already there; no copy while the option is present = Alpha 5 found it and wrote nothing. When
     * the feature is not in use ({@code inUse} false), nothing is claimed.
     */
    public void migrateLegacyOwner(boolean inUse) {
        if (ownerFile == null || Files.exists(ownerFile)) return;
        try {
            if (!inUse) { recordOwner(OWNER_NONE); return; }
            if (backup != null && Files.isRegularFile(backup)) {
                recordOwner(parse(Files.readAllBytes(backup)).options().contains(OPTION) ? OWNER_USER : OWNER_GAMEORBIT);
            } else if (available() && read().options().contains(OPTION)) {
                recordOwner(OWNER_USER);
            }
        } catch (IOException | RuntimeException e) {
            // Unreadable evidence: the owner stays unknown, so the option is never removed automatically.
        }
    }

    // ---- reading / writing ----

    private Snapshot read() throws IOException {
        if (!available()) throw new IOException("launcher_settings.json not found");
        return parse(Files.readAllBytes(file));
    }

    private void copyOriginalOnce(Snapshot s) throws IOException {
        if (backup == null || Files.exists(backup)) return;
        Files.createDirectories(backup.toAbsolutePath().getParent());
        Files.write(backup, s.bytes());
    }

    private void replace(Snapshot before, String updatedText) throws IOException {
        byte[] body = updatedText.getBytes(StandardCharsets.UTF_8);
        byte[] out = before.bom() ? concat(BOM, body) : body;
        Path dir = file.toAbsolutePath().getParent();
        Path tmp = Files.createTempFile(dir, "launcher_settings-", ".tmp");
        try {
            Files.write(tmp, out);
            // Last check right before the atomic swap: someone wrote the file after we read it.
            if (launcherRunning.getAsBoolean()) throw new LauncherOpenException();
            if (!Arrays.equals(before.bytes(), Files.readAllBytes(file))) throw new ConcurrentChangeException();
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private void recordOwner(String value) throws IOException {
        if (ownerFile == null) return;
        Files.createDirectories(ownerFile.toAbsolutePath().getParent());
        Path tmp = Files.createTempFile(ownerFile.toAbsolutePath().getParent(), "owner-", ".tmp");
        try {
            Files.writeString(tmp, value + "\n", StandardCharsets.UTF_8);
            Files.move(tmp, ownerFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** "Not ours" from now on: an option added later by someone else is never claimed. */
    private void forgetOwner() throws IOException {
        if (ownerFile != null && owner() != Owner.UNKNOWN) recordOwner(OWNER_NONE);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] r = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    // ---- structural JSON view (positions kept, nothing reformatted) ----

    /** Current options of a document; an invalid or ambiguous document is refused. */
    static List<String> options(String text) throws IOException {
        return parse(text.getBytes(StandardCharsets.UTF_8)).options();
    }

    static Snapshot parse(byte[] bytes) throws IOException {
        boolean bom = bytes.length >= 3 && bytes[0] == BOM[0] && bytes[1] == BOM[1] && bytes[2] == BOM[2];
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, bom ? 3 : 0, bytes.length - (bom ? 3 : 0))).toString();
        } catch (CharacterCodingException e) {
            throw new IOException("launcher_settings.json is not UTF-8");
        }
        try {
            Scanner sc = new Scanner(text);
            Scanner.Array array = sc.document();
            return new Snapshot(bytes, bom, text, sc.rootOpen, sc.rootEmpty, array, sc.locale);
        } catch (IllegalArgumentException e) {
            throw new IOException("launcher_settings.json cannot be edited safely: " + e.getMessage());
        }
    }

    record Snapshot(byte[] bytes, boolean bom, String text, int rootOpen, boolean rootEmpty, Scanner.Array array, String locale) {
        List<String> options() {
            return array == null ? new ArrayList<>() : new ArrayList<>(array.values());
        }

        String withAdded() {
            String item = "\"" + OPTION + "\"";
            if (array == null) {
                String nl = text.contains("\r\n") ? "\r\n" : "\n";
                String member = "\"" + KEY + "\": [" + item + "]";
                return text.substring(0, rootOpen + 1) + nl + "  " + member + (rootEmpty ? nl : ",") + text.substring(rootOpen + 1);
            }
            int n = array.starts().size();
            if (n == 0) return text.substring(0, array.open() + 1) + item + text.substring(array.close());
            String sep = n >= 2 ? text.substring(array.ends().get(n - 2), array.starts().get(n - 1)) : ", ";
            int at = array.ends().get(n - 1);
            return text.substring(0, at) + sep + item + text.substring(at);
        }

        /** Every occurrence of the option goes; the other elements keep their original text and separators. */
        String withoutOption() {
            List<Integer> keep = new ArrayList<>();
            for (int i = 0; i < array.values().size(); i++) if (!array.values().get(i).equals(OPTION)) keep.add(i);
            StringBuilder inner = new StringBuilder();
            int n = array.starts().size();
            if (!keep.isEmpty()) {
                inner.append(text, array.open() + 1, array.starts().get(0));
                for (int k = 0; k < keep.size(); k++) {
                    int i = keep.get(k);
                    inner.append(text, array.starts().get(i), array.ends().get(i));
                    if (k + 1 < keep.size()) inner.append(text, array.ends().get(i), array.starts().get(i + 1));
                }
                inner.append(text, array.ends().get(n - 1), array.close());
            }
            return text.substring(0, array.open() + 1) + inner + text.substring(array.close());
        }
    }

    /** Strict JSON scanner that records where the root {@code additionalCEFOptions} array is. */
    static final class Scanner {
        record Array(int open, int close, List<Integer> starts, List<Integer> ends, List<String> values) {}

        private final String s;
        private int p;
        int rootOpen = -1;
        boolean rootEmpty;
        String locale = "";

        Scanner(String s) { this.s = s; }

        Array document() {
            ws();
            if (p >= s.length() || s.charAt(p) != '{') throw new IllegalArgumentException("root is not an object");
            rootOpen = p++;
            Array found = null;
            boolean seen = false;
            ws();
            if (peek() == '}') { rootEmpty = true; p++; }
            else {
                while (true) {
                    ws();
                    String key = string();
                    ws(); expect(':'); ws();
                    if (key.equals(KEY)) {
                        if (seen) throw new IllegalArgumentException("duplicate " + KEY);
                        seen = true;
                        found = stringArray();
                    } else if (key.equals("locale") && peek() == '"') {
                        locale = string();
                    } else {
                        value(1);
                    }
                    ws();
                    char c = next();
                    if (c == '}') break;
                    if (c != ',') throw new IllegalArgumentException("expected , or }");
                }
            }
            ws();
            if (p != s.length()) throw new IllegalArgumentException("content after the root object");
            return found;
        }

        private Array stringArray() {
            if (peek() != '[') throw new IllegalArgumentException(KEY + " is not an array");
            int open = p++;
            List<Integer> starts = new ArrayList<>(), ends = new ArrayList<>();
            List<String> values = new ArrayList<>();
            ws();
            if (peek() == ']') return new Array(open, p++, starts, ends, values);
            while (true) {
                ws();
                if (peek() != '"') throw new IllegalArgumentException(KEY + " has a non-string element");
                starts.add(p);
                values.add(string());
                ends.add(p);
                ws();
                char c = next();
                if (c == ']') return new Array(open, p - 1, starts, ends, values);
                if (c != ',') throw new IllegalArgumentException("expected , or ]");
            }
        }

        private void value(int depth) {
            if (depth > 96) throw new IllegalArgumentException("nesting limit");
            char c = peek();
            if (c == '"') { string(); return; }
            if (c == '{') {
                p++; ws();
                if (peek() == '}') { p++; return; }
                while (true) {
                    ws(); string(); ws(); expect(':'); ws(); value(depth + 1); ws();
                    char d = next();
                    if (d == '}') return;
                    if (d != ',') throw new IllegalArgumentException("expected , or }");
                }
            }
            if (c == '[') {
                p++; ws();
                if (peek() == ']') { p++; return; }
                while (true) {
                    ws(); value(depth + 1); ws();
                    char d = next();
                    if (d == ']') return;
                    if (d != ',') throw new IllegalArgumentException("expected , or ]");
                }
            }
            if (s.startsWith("true", p)) { p += 4; return; }
            if (s.startsWith("false", p)) { p += 5; return; }
            if (s.startsWith("null", p)) { p += 4; return; }
            number();
        }

        private void number() {
            int start = p;
            if (peek() == '-') p++;
            if (peek() == '0') p++;
            else if (digit() && peek() != '0') { while (digit()) p++; }
            else throw new IllegalArgumentException("invalid value");
            if (peek() == '.') { p++; if (!digit()) throw new IllegalArgumentException("invalid number"); while (digit()) p++; }
            if (peek() == 'e' || peek() == 'E') {
                p++;
                if (peek() == '+' || peek() == '-') p++;
                if (!digit()) throw new IllegalArgumentException("invalid number");
                while (digit()) p++;
            }
            if (p == start) throw new IllegalArgumentException("invalid value");
        }

        private String string() {
            expect('"');
            StringBuilder b = new StringBuilder();
            while (true) {
                if (p >= s.length()) throw new IllegalArgumentException("unterminated string");
                char c = s.charAt(p++);
                if (c == '"') return b.toString();
                if (c < 0x20) throw new IllegalArgumentException("control character in string");
                if (c != '\\') { b.append(c); continue; }
                if (p >= s.length()) throw new IllegalArgumentException("unterminated escape");
                char e = s.charAt(p++);
                switch (e) {
                    case '"', '\\', '/' -> b.append(e);
                    case 'b' -> b.append('\b');
                    case 'f' -> b.append('\f');
                    case 'n' -> b.append('\n');
                    case 'r' -> b.append('\r');
                    case 't' -> b.append('\t');
                    case 'u' -> {
                        if (p + 4 > s.length()) throw new IllegalArgumentException("incomplete unicode escape");
                        try { b.append((char) Integer.parseInt(s.substring(p, p + 4), 16)); }
                        catch (NumberFormatException ex) { throw new IllegalArgumentException("invalid unicode escape"); }
                        p += 4;
                    }
                    default -> throw new IllegalArgumentException("invalid escape");
                }
            }
        }

        private void ws() { while (p < s.length() && " \t\r\n".indexOf(s.charAt(p)) >= 0) p++; }
        private char peek() { return p < s.length() ? s.charAt(p) : '\0'; }
        private boolean digit() { char c = peek(); return c >= '0' && c <= '9'; }
        private char next() { if (p >= s.length()) throw new IllegalArgumentException("unexpected end"); return s.charAt(p++); }
        private void expect(char c) { if (next() != c) throw new IllegalArgumentException("expected " + c); }
    }
}
