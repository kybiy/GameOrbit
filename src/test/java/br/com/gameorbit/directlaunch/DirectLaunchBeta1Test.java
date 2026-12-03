package br.com.gameorbit.directlaunch;

import br.com.gameorbit.directlaunch.DirectLaunchService.DirectLaunchResult;
import br.com.gameorbit.directlaunch.MinecraftLauncherSettings.Owner;
import br.com.gameorbit.directlaunch.MinecraftLauncherSettings.Removal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import static br.com.gameorbit.directlaunch.AccessibleNode.*;
import static br.com.gameorbit.directlaunch.DirectLaunchService.Outcome.*;
import static org.junit.jupiter.api.Assertions.*;

/** Beta 1: structural settings edit, option ownership, native failures, flow and language. Temporary files only. */
class DirectLaunchBeta1Test {
    private static final String OPT = MinecraftLauncherSettings.OPTION;

    // ---- settings: structural edit ----

    private static MinecraftLauncherSettings settings(Path dir, Path file) {
        return MinecraftLauncherSettings.forDataDir(file, dir.resolve("data"), () -> false);
    }

    private static Path write(Path dir, String text) throws IOException {
        Path file = dir.resolve("launcher_settings.json");
        Files.writeString(file, text, StandardCharsets.UTF_8);
        return file;
    }

    @Test
    void stringsWithCommasQuotesAndEscapesAreKeptExactly(@TempDir Path dir) throws IOException {
        String original = "{\"additionalCEFOptions\": [\"lang=pt-BR,en\", \"x=\\\"q\\\"\", \"path=C:\\\\a\\\\b\", \"u=\\u00e9\"], \"k\": 1}";
        Path file = write(dir, original);
        var s = settings(dir, file);
        s.enable();
        String enabled = Files.readString(file);
        assertEquals(List.of("lang=pt-BR,en", "x=\"q\"", "path=C:\\a\\b", "u=\u00e9", OPT), MinecraftLauncherSettings.options(enabled));
        assertEquals(original.replace("\"u=\\u00e9\"]", "\"u=\\u00e9\", \"" + OPT + "\"]"), enabled, "only the new element was inserted");
        assertEquals(Removal.REMOVED, s.disable());
        assertEquals(original, Files.readString(file), "byte-identical after the round trip");
    }

    @Test
    void onlyTheRootKeyCountsAndNestedOrQuotedLookalikesAreIgnored(@TempDir Path dir) throws IOException {
        String original = "{\n  \"profiles\": {\"additionalCEFOptions\": [\"nested\"]},\n  \"note\": \"\\\"additionalCEFOptions\\\": []\",\n  \"locale\": \"pt-BR\"\n}\n";
        Path file = write(dir, original);
        var s = settings(dir, file);
        assertFalse(s.enabled());
        assertEquals("pt-BR", s.locale());
        s.enable();
        String text = Files.readString(file);
        assertTrue(text.startsWith("{\n  \"additionalCEFOptions\": [\"" + OPT + "\"],\n  \"profiles\""), text);
        assertTrue(text.contains("{\"additionalCEFOptions\": [\"nested\"]}"), "nested key untouched");
        assertEquals(Removal.REMOVED, s.disable());
        assertEquals(original.replace("{\n", "{\n  \"additionalCEFOptions\": [],\n"), Files.readString(file),
                "the member GameOrbit inserted stays as an empty array; everything else identical");
    }

    @Test
    void bomAndCrlfArePreserved(@TempDir Path dir) throws IOException {
        byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        String body = "{\r\n\t\"additionalCEFOptions\": [\r\n\t\t\"disable-gpu\"\r\n\t],\r\n\t\"locale\": \"en-US\"\r\n}\r\n";
        Path file = dir.resolve("launcher_settings.json");
        Files.write(file, concat(bom, body.getBytes(StandardCharsets.UTF_8)));
        var s = settings(dir, file);
        s.enable();
        byte[] after = Files.readAllBytes(file);
        assertArrayEquals(bom, java.util.Arrays.copyOf(after, 3), "BOM kept");
        assertEquals(List.of("disable-gpu", OPT), MinecraftLauncherSettings.options(new String(after, 3, after.length - 3, StandardCharsets.UTF_8)));
        s.disable();
        assertArrayEquals(concat(bom, body.getBytes(StandardCharsets.UTF_8)), Files.readAllBytes(file));
    }

    @Test
    void everyJsonValueKindElsewhereInTheFileIsKeptByteForByte(@TempDir Path dir) throws IOException {
        // Shape of a real launcher file: numbers, booleans, null, nested objects/arrays, every escape.
        String original = "{\n\t\"formatVersion\": 3, \"window\": {\"x\": -12, \"scale\": 1.25, \"big\": 2E+10, \"tiny\": 5e-3, \"z\": 0},\n"
                + "\t\"flags\": [true, false, null, [], {}, [[1], {\"k\": [0.5]}]],\n"
                + "\t\"text\": \"\\b\\f\\n\\r\\t\\/\\\\\\\"\\u00C9\",\n"
                + "\t\"additionalCEFOptions\": [],\n\t\"locale\": \"pt-BR\"\n}\n";
        Path file = write(dir, original);
        var s = settings(dir, file);
        assertEquals("pt-BR", s.locale());
        s.enable();
        assertEquals(original.replace("[],\n\t\"locale\"", "[\"" + OPT + "\"],\n\t\"locale\""), Files.readString(file));
        assertEquals(Removal.REMOVED, s.disable());
        assertEquals(original, Files.readString(file));
    }

    @Test
    void invalidOrAmbiguousFilesAreNeverModified(@TempDir Path dir) throws IOException {
        List<String> bad = List.of(
                "{\"additionalCEFOptions\": [\"a\"], \"additionalCEFOptions\": [\"b\"]}",   // duplicate root key
                "{\"additionalCEFOptions\": \"force-renderer-accessibility\"}",              // not an array
                "{\"additionalCEFOptions\": [\"a\", 1]}",                                     // non-string element
                "{\"additionalCEFOptions\": [\"a\",]}",                                       // trailing comma
                "{\"a\": 1,}",
                "{\"a\": \"unterminated}",
                "{\"a\": 01}",
                "{\"a\": \"bad \\x escape\"}",
                "{} {}",
                "[\"additionalCEFOptions\"]",
                "{\"a\": -}", "{\"a\": 1.}", "{\"a\": 1e}", "{\"a\": 1e+}", "{\"a\": .5}", "{\"a\": tru}",
                "{\"a\": [1 2]}", "{\"a\" 1}", "{\"a\": {\"b\": 1 \"c\": 2}}", "{\"a\": [1,",
                "{\"a\": \"\\u12G4\"}", "{\"a\": \"\\u12\"}", "{\"a\": \"ctl\u0001\"}", "{\"a\": \"end\\",
                "{\"a\": " + "[".repeat(100) + "]".repeat(100) + "}",                         // nesting limit
                "");
        for (String text : bad) {
            Path file = write(dir, text);
            var s = settings(dir, file);
            assertThrows(IOException.class, s::enable, text);
            assertEquals(text, Files.readString(file), "never modified: " + text);
        }
        Path file = dir.resolve("launcher_settings.json");
        Files.write(file, new byte[] {'{', '"', 'a', '"', ':', '"', (byte) 0xC3, '"', '}'}); // invalid UTF-8
        assertThrows(IOException.class, settings(dir, file)::enable);
    }

    @Test
    void aPreexistingOptionIsRecordedAsTheUsersAndNeverRemoved(@TempDir Path dir) throws IOException {
        String original = "{\"additionalCEFOptions\": [\"" + OPT + "\", \"disable-gpu\"]}";
        Path file = write(dir, original);
        var s = settings(dir, file);
        s.enable();
        assertEquals(Owner.USER, s.owner());
        assertEquals(original, Files.readString(file));
        assertEquals(Removal.KEPT_PREEXISTING, s.disable());
        assertEquals(original, Files.readString(file));
        // Later the user turns it on again: still theirs, still kept.
        s.enable();
        assertEquals(Removal.KEPT_PREEXISTING, s.disable());
        assertEquals(original, Files.readString(file));
    }

    @Test
    void anOptionAddedByHandAfterDisablingIsNotClaimed(@TempDir Path dir) throws IOException {
        Path file = write(dir, "{\"additionalCEFOptions\": []}");
        var s = settings(dir, file);
        s.enable();
        assertEquals(Owner.GAMEORBIT, s.owner());
        assertEquals(Removal.REMOVED, s.disable());
        String manual = "{\"additionalCEFOptions\": [\"" + OPT + "\"]}";
        Files.writeString(file, manual);
        assertEquals(Removal.KEPT_UNKNOWN_OWNER, s.disable());
        assertEquals(manual, Files.readString(file));
    }

    @Test
    void noWriteWhileTheLauncherRunsAndConcurrentChangesWin(@TempDir Path dir) throws IOException {
        String original = "{\"additionalCEFOptions\": [\"disable-gpu\"]}";
        Path file = write(dir, original);
        var open = MinecraftLauncherSettings.forDataDir(file, dir.resolve("data"), () -> true);
        assertThrows(MinecraftLauncherSettings.LauncherOpenException.class, open::enable);
        assertEquals(original, Files.readString(file));

        // The launcher (or the user) writes the file after GameOrbit read it: GameOrbit's edit is dropped.
        String theirs = "{\"additionalCEFOptions\": [\"disable-gpu\"], \"locale\": \"en-US\"}";
        AtomicInteger checks = new AtomicInteger();
        var racing = MinecraftLauncherSettings.forDataDir(file, dir.resolve("data"), () -> {
            if (checks.incrementAndGet() == 2) {
                try { Files.writeString(file, theirs); } catch (IOException e) { throw new IllegalStateException(e); }
            }
            return false;
        });
        assertThrows(MinecraftLauncherSettings.ConcurrentChangeException.class, racing::enable);
        assertEquals(theirs, Files.readString(file), "the concurrent change is kept");
        assertEquals(Owner.UNKNOWN, racing.owner(), "nothing recorded for a write that did not happen");
        try (var leftovers = Files.list(dir)) {
            assertEquals(0, leftovers.filter(p -> p.getFileName().toString().endsWith(".tmp")).count());
        }

        // Removal waits for the launcher to close.
        var s = settings(dir, file);
        s.enable();
        var removing = MinecraftLauncherSettings.forDataDir(file, dir.resolve("data"), () -> true);
        assertThrows(MinecraftLauncherSettings.LauncherOpenException.class, removing::disable);
        assertTrue(s.enabled());
    }

    @Test
    void alpha5SettingsGetTheirOwnerFromTheOriginalCopy(@TempDir Path dir) throws IOException {
        Path data = dir.resolve("data");
        Path backup = data.resolve("backups").resolve("minecraft-launcher_settings.original.json");
        Files.createDirectories(backup.getParent());
        Path file = write(dir, "{\"additionalCEFOptions\": [\"disable-gpu\", \"" + OPT + "\"]}");

        Files.writeString(backup, "{\"additionalCEFOptions\": [\"disable-gpu\"]}"); // Alpha 5 added it
        var s = MinecraftLauncherSettings.forDataDir(file, data, () -> false);
        s.migrateLegacyOwner(true);
        assertEquals(Owner.GAMEORBIT, s.owner());
        s.migrateLegacyOwner(true); // once only
        assertEquals(Removal.REMOVED, s.disable());

        Path data2 = dir.resolve("data2");
        Path file2 = write(dir, "{\"additionalCEFOptions\": [\"" + OPT + "\"]}");
        var noCopy = MinecraftLauncherSettings.forDataDir(file2, data2, () -> false);
        noCopy.migrateLegacyOwner(true); // Alpha 5 found it and wrote nothing
        assertEquals(Owner.USER, noCopy.owner());

        Path data3 = dir.resolve("data3");
        var unused = MinecraftLauncherSettings.forDataDir(file2, data3, () -> false);
        unused.migrateLegacyOwner(false);
        assertEquals(Owner.UNKNOWN, unused.owner());
        assertEquals(Removal.KEPT_UNKNOWN_OWNER, unused.disable());
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] r = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    // ---- service: native failures ----

    private final Set<String> running = new HashSet<>();
    private final AtomicLong clock = new AtomicLong();
    private final List<DirectLaunchResult> results = new ArrayList<>();
    private final List<String> steps = new ArrayList<>();

    private DirectLaunchService service(MinecraftLauncherAutomation automation, Supplier<AccessibilityBridge> bridges) {
        return new DirectLaunchService(List.of(automation), bridges, () -> Set.copyOf(running), Runnable::run,
                clock::get, ms -> clock.addAndGet(Duration.ofMillis(ms).toNanos()),
                Duration.ofSeconds(30), Duration.ofSeconds(120), Duration.ofMillis(750)).log(steps::add);
    }

    private final DirectLaunchService.Listener listener = r -> results.add(r);

    private static AccessibleNode node(int role, String name, int state, AccessibleNode... children) {
        return new AccessibleNode(role, name, state, role == ROLE_BUTTON ? "press" : "", List.of(children), null);
    }

    private static AccessibleNode tab(String name, boolean selected) { return node(ROLE_TAB, name, selected ? STATE_SELECTED : 0); }

    /** Bridge that returns one tree, presses start the game. */
    private AccessibilityBridge bridge(AccessibleNode tree, AtomicInteger closes) {
        return new AccessibilityBridge() {
            @Override public AccessibleNode read(WindowQuery q) { return tree; }
            @Override public void press(AccessibleNode n) { running.add(MinecraftLauncherAutomation.GAME_ID); }
            @Override public void close() { closes.incrementAndGet(); }
        };
    }

    @Test
    void nativeLoadFailuresEndTheAttemptOnceAndTheNextOneWorks() {
        var automation = new MinecraftLauncherAutomation();
        AtomicBoolean broken = new AtomicBoolean(true);
        AtomicInteger closes = new AtomicInteger();
        AccessibleNode ready = node(0, "", 0, tab("MINECRAFT: JAVA EDITION", true), tab("Jogar", true), node(ROLE_BUTTON, "JOGAR", 0));
        var s = service(automation, () -> {
            if (broken.get()) throw new UnsatisfiedLinkError("oleacc");
            return bridge(ready, closes);
        });
        assertNotNull(s.start(automation, listener));
        assertEquals(List.of(new DirectLaunchResult(MANUAL, "native_unavailable")), results);
        assertFalse(s.busy(), "attempt state cleared");
        assertTrue(steps.stream().anyMatch(l -> l.contains("native integration unavailable: UnsatisfiedLinkError")), steps.toString());

        results.clear();
        var s2 = service(automation, () -> { throw new NoClassDefFoundError("com/sun/jna/platform/win32/Ole32"); });
        s2.start(automation, listener);
        assertEquals(List.of(new DirectLaunchResult(MANUAL, "native_unavailable")), results);

        results.clear();
        broken.set(false);
        s.start(automation, listener);
        assertEquals(List.of(new DirectLaunchResult(STARTED, "confirmed")), results, "a later attempt works normally");
        assertEquals(1, closes.get());
    }

    @Test
    void failuresWhileReadingOrClosingStillFinishExactlyOnce() {
        var automation = new MinecraftLauncherAutomation();
        AccessibleNode ready = node(0, "", 0, tab("MINECRAFT: JAVA EDITION", true), tab("Jogar", true), node(ROLE_BUTTON, "JOGAR", 0));
        var linkageOnRead = service(automation, () -> new AccessibilityBridge() {
            @Override public AccessibleNode read(WindowQuery q) { throw new ExceptionInInitializerError("jna"); }
            @Override public void press(AccessibleNode n) {}
            @Override public void close() {}
        });
        linkageOnRead.start(automation, listener);
        assertEquals(List.of(new DirectLaunchResult(MANUAL, "native_unavailable")), results);

        results.clear();
        var closeFails = service(automation, () -> new AccessibilityBridge() {
            @Override public AccessibleNode read(WindowQuery q) { return ready; }
            @Override public void press(AccessibleNode n) { running.add(MinecraftLauncherAutomation.GAME_ID); }
            @Override public void close() { throw new IllegalStateException("CoUninitialize"); }
        });
        closeFails.start(automation, listener);
        assertEquals(List.of(new DirectLaunchResult(STARTED, "confirmed")), results, "a close failure does not change the outcome");

        results.clear();
        running.clear();
        AtomicInteger calls = new AtomicInteger();
        var throwingListener = new DirectLaunchService.Listener() {
            @Override public void pressed() { throw new IllegalStateException("ui"); }
            @Override public void finished(DirectLaunchResult r) { calls.incrementAndGet(); throw new IllegalStateException("ui"); }
        };
        var s = service(automation, () -> bridge(ready, new AtomicInteger()));
        assertDoesNotThrow(() -> s.start(automation, throwingListener));
        assertEquals(1, calls.get());
        assertFalse(s.busy());
    }

    // ---- flow (what GameActions runs) ----

    @Test
    void flowFinishesOnceAndNeverAfterAFailedOpen() {
        var automation = new MinecraftLauncherAutomation();
        AccessibleNode ready = node(0, "", 0, tab("MINECRAFT: JAVA EDITION", true), tab("Jogar", true), node(ROLE_BUTTON, "JOGAR", 0));
        List<String> warnings = new ArrayList<>();
        var flow = new DirectLaunchFlow(service(automation, () -> bridge(ready, new AtomicInteger())), warnings::add);
        List<DirectLaunchResult> seen = new ArrayList<>();
        DirectLaunchFlow.Ui ui = seen::add;

        flow.run(automation, new DirectLaunchFlow.Handle(), () -> { throw new IOException("locked"); }, () -> true, ui);
        assertEquals(List.of(new DirectLaunchResult(STARTED, "confirmed")), seen, "a settings failure is logged, the launch continues");
        assertEquals(List.of("Launcher settings not updated: IOException"), warnings);

        seen.clear();
        flow.run(automation, new DirectLaunchFlow.Handle(), () -> {}, () -> false, ui);
        assertEquals(List.of(), seen, "open failure is reported by the opener only");

        seen.clear();
        var early = new DirectLaunchFlow.Handle();
        early.cancel();
        flow.run(automation, early, () -> {}, () -> true, ui);
        assertEquals(List.of(new DirectLaunchResult(CANCELLED, "cancelled")), seen);

        seen.clear();
        flow.run(automation, new DirectLaunchFlow.Handle(), () -> {}, () -> { throw new NoClassDefFoundError("x"); }, ui);
        assertEquals(List.of(new DirectLaunchResult(MANUAL, "native_unavailable")), seen);
    }

    // ---- language ----

    @Test
    void unsupportedLauncherLanguageStopsAtOnceWithoutPressing() {
        var german = new MinecraftLauncherAutomation(() -> "de-DE");
        AccessibleNode page = node(0, "", 0, tab("MINECRAFT: JAVA EDITION", true), tab("Spielen", true), node(ROLE_BUTTON, "SPIELEN", 0));
        assertEquals(new LauncherAutomation.Decision.Stop("unsupported_language"), german.inspect(page));
        assertEquals(new LauncherAutomation.Decision.Stop("unsupported_language"), german.inspect(null));
        assertTrue(MinecraftLauncherAutomation.supportedLocale("pt-br"));
        assertTrue(MinecraftLauncherAutomation.supportedLocale("en-us"));
        assertTrue(MinecraftLauncherAutomation.supportedLocale(""));

        AtomicInteger presses = new AtomicInteger();
        var s = service(german, () -> new AccessibilityBridge() {
            @Override public AccessibleNode read(WindowQuery q) { return page; }
            @Override public void press(AccessibleNode n) { presses.incrementAndGet(); }
            @Override public void close() {}
        });
        s.start(german, listener);
        assertEquals(List.of(new DirectLaunchResult(MANUAL, "unsupported_language")), results);
        assertEquals(0, presses.get());
        assertTrue(clock.get() < Duration.ofSeconds(1).toNanos(), "no waiting for the timeout");
    }

    @Test
    void unknownNamesOnAShownPageStopAfterAFewReadsButLoadingKeepsWaiting() {
        var unknownLocale = new MinecraftLauncherAutomation(() -> "");
        AccessibleNode shown = node(0, "", 0, tab("MINECRAFT: JAVA EDITION", true), tab("Spielen", true), tab("Installationen", false),
                node(ROLE_BUTTON, "SPIELEN", 0));
        assertEquals(new LauncherAutomation.Decision.Wait("unrecognized_page", MinecraftLauncherAutomation.UNRECOGNIZED_READS), unknownLocale.inspect(shown));
        AccessibleNode loading = node(0, "", 0, tab("MINECRAFT: JAVA EDITION", true));
        assertEquals(new LauncherAutomation.Decision.Wait("no_play_button"), unknownLocale.inspect(loading), "no page tab selected yet: still loading");

        AtomicInteger reads = new AtomicInteger(), presses = new AtomicInteger();
        var s = service(unknownLocale, () -> new AccessibilityBridge() {
            @Override public AccessibleNode read(WindowQuery q) { return reads.getAndIncrement() < 4 ? loading : shown; }
            @Override public void press(AccessibleNode n) { presses.incrementAndGet(); }
            @Override public void close() {}
        });
        s.start(unknownLocale, listener);
        assertEquals(List.of(new DirectLaunchResult(MANUAL, "unrecognized_page")), results);
        assertEquals(4 + MinecraftLauncherAutomation.UNRECOGNIZED_READS, reads.get(), "loading reads did not count");
        assertEquals(0, presses.get());
        assertTrue(clock.get() < Duration.ofSeconds(10).toNanos(), "well before the 30 s timeout");
    }
}
