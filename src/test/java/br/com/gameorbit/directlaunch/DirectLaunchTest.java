package br.com.gameorbit.directlaunch;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import static br.com.gameorbit.directlaunch.AccessibleNode.*;
import static br.com.gameorbit.directlaunch.DirectLaunchService.Outcome.*;
import static org.junit.jupiter.api.Assertions.*;

/** Synthetic accessibility trees and a fake bridge: no launcher, game or Windows API is touched. */
class DirectLaunchTest {
    private static final String ID = MinecraftLauncherAutomation.GAME_ID;
    private final MinecraftLauncherAutomation minecraft = new MinecraftLauncherAutomation();

    // ---- synthetic trees ----

    private static AccessibleNode node(int role, String name, int state, AccessibleNode... children) {
        return new AccessibleNode(role, name, state, role == ROLE_BUTTON ? "press" : "", List.of(children), null);
    }

    private static AccessibleNode tab(String name, boolean selected) { return node(ROLE_TAB, name, selected ? STATE_SELECTED : 0); }

    private static AccessibleNode button(String name, int state) { return node(ROLE_BUTTON, name, state); }

    /** Launcher page as observed (Portuguese UI), Java Edition and its Play page selected. */
    private static AccessibleNode launcher(String javaTab, String playPage, AccessibleNode... extra) {
        List<AccessibleNode> kids = new ArrayList<>(List.of(
                tab("INÍCIO", false), tab(javaTab, true), tab("MINECRAFT: BEDROCK EDITION", false),
                tab(playPage, true), tab("Instalações", false), button("Ajustes da conta", 0)));
        kids.addAll(Arrays.asList(extra));
        return node(0, "", 0, kids.toArray(AccessibleNode[]::new));
    }

    // ---- MinecraftLauncherAutomation ----

    @Test
    void findsTheEnabledPlayButtonInPortugueseAndEnglish() {
        AccessibleNode jogar = button("JOGAR", 0x100000);
        var pt = minecraft.inspect(launcher("MINECRAFT: JAVA EDITION", "Jogar", jogar, button("Partida Rápida", 0)));
        assertSame(jogar, assertInstanceOf(LauncherAutomation.Decision.Press.class, pt).button());

        AccessibleNode play = button("PLAY", 0);
        var en = minecraft.inspect(launcher("Minecraft: Java  Edition", "Play", play));
        assertSame(play, assertInstanceOf(LauncherAutomation.Decision.Press.class, en).button());
    }

    /** Real launcher 2.6.2.0 while loading: a busy alert "Carregando" with only groupings inside. */
    @Test
    void waitsForTheLoadingSpinnerButStopsOnAPromptWithControls() {
        AccessibleNode spinner = node(ROLE_ALERT, "Carregando", 0x800, node(20, "", 0), node(20, "", 0), node(20, "", 0));
        assertEquals(new LauncherAutomation.Decision.Wait("busy_indicator"),
                minecraft.inspect(launcher("MINECRAFT: JAVA EDITION", "Jogar", button("JOGAR", 0), spinner)));
        assertEquals(new LauncherAutomation.Decision.Wait("busy_indicator"), minecraft.inspect(node(0, "", 0, spinner)));
        AccessibleNode signIn = node(ROLE_DIALOG, "Entrar", 0, node(20, "", 0, node(30, "Esqueci a senha", 0)));
        assertEquals(new LauncherAutomation.Decision.Stop("dialog"),
                minecraft.inspect(launcher("MINECRAFT: JAVA EDITION", "Jogar", button("JOGAR", 0), signIn)));
        AccessibleNode hiddenControls = node(ROLE_ALERT, "", 0, button("OK", STATE_INVISIBLE));
        assertEquals(new LauncherAutomation.Decision.Wait("busy_indicator"),
                minecraft.inspect(launcher("MINECRAFT: JAVA EDITION", "Jogar", button("JOGAR", 0), hiddenControls)));
    }

    @Test
    void stepLogsCarryTimingAndCodesButNoLauncherText() {
        AccessibleNode spinner = node(ROLE_ALERT, "Carregando", 0x800, node(20, "", 0));
        AccessibleNode ready = launcher("MINECRAFT: JAVA EDITION", "Jogar", button("JOGAR", 0), button("perfil-secreto", 0x100400));
        FakeBridge bridge = new FakeBridge(i -> i < 2 ? null : i < 4 ? node(0, "", 0, spinner) : ready);
        bridge.onPress = () -> running.add(ID);
        List<String> lines = new ArrayList<>();
        service(bridge).log(lines::add).start(minecraft, listener);
        assertEquals(new DirectLaunchService.DirectLaunchResult(STARTED, "confirmed"), only());
        String all = String.join("\n", lines);
        assertTrue(all.contains("wait:no_content"), all);
        assertTrue(all.contains("wait:busy_indicator"), all);
        assertTrue(all.contains("press:play_button"), all);
        assertTrue(all.contains("pressed"), all);
        assertTrue(all.contains("confirmed by the monitor"), all);
        assertTrue(all.contains("result STARTED (confirmed)"), all);
        assertTrue(lines.stream().allMatch(l -> l.matches("\\+\\d+ms .*")), all);
        assertFalse(all.contains("perfil-secreto") || all.contains("Carregando") || all.contains("JOGAR"), all);
        assertEquals(1, lines.stream().filter(l -> l.contains("wait:no_content")).count(), "one line per change, not per poll");
    }

    @Test
    void waitsWhileLoadingOrDisabledAndStopsOnAnythingUnexpected() {
        assertEquals(new LauncherAutomation.Decision.Wait("no_content"), minecraft.inspect(null));
        assertEquals(new LauncherAutomation.Decision.Wait("no_content"), minecraft.inspect(node(0, "", 0)));
        assertEquals(new LauncherAutomation.Decision.Wait("loading"), minecraft.inspect(node(0, "", 0, node(42, "", 0))));
        assertEquals(new LauncherAutomation.Decision.Wait("play_disabled"),
                minecraft.inspect(launcher("MINECRAFT: JAVA EDITION", "Jogar", button("JOGAR", STATE_UNAVAILABLE))));
        assertEquals(new LauncherAutomation.Decision.Wait("no_play_button"),
                minecraft.inspect(launcher("MINECRAFT: JAVA EDITION", "Jogar", button("JOGAR", STATE_INVISIBLE))));

        AccessibleNode otherGame = node(0, "", 0, tab("MINECRAFT: JAVA EDITION", false), tab("MINECRAFT: BEDROCK EDITION", true), button("JOGAR", 0));
        assertEquals(new LauncherAutomation.Decision.Stop("not_java_page"), minecraft.inspect(otherGame));
        AccessibleNode installations = node(0, "", 0, tab("MINECRAFT: JAVA EDITION", true), tab("Jogar", false), tab("Instalações", true), button("JOGAR", 0));
        assertEquals(new LauncherAutomation.Decision.Stop("not_play_page"), minecraft.inspect(installations));
        assertEquals(new LauncherAutomation.Decision.Stop("dialog"),
                minecraft.inspect(launcher("MINECRAFT: JAVA EDITION", "Jogar", button("JOGAR", 0), node(ROLE_DIALOG, "Entrar", 0, button("Entrar", 0)))));
        assertEquals(new LauncherAutomation.Decision.Stop("ambiguous_play_button"),
                minecraft.inspect(launcher("MINECRAFT: JAVA EDITION", "Jogar", button("JOGAR", 0), button("Jogar", 0))));
    }

    @Test
    void nodeTextNeverIncludesNames() {
        assertFalse(button("perfil-pessoal", 0).toString().contains("perfil-pessoal"));
    }

    // ---- DirectLaunchService with a fake bridge and a fake clock ----

    /** Fake bridge: returns trees from a script, counts presses; the press makes the game "start". */
    private static final class FakeBridge implements AccessibilityBridge {
        final Function<Integer, AccessibleNode> script;
        final AtomicInteger reads = new AtomicInteger(), presses = new AtomicInteger(), closes = new AtomicInteger();
        Runnable onPress = () -> {};
        boolean failRead, failPress;
        FakeBridge(Function<Integer, AccessibleNode> script) { this.script = script; }
        @Override public AccessibleNode read(WindowQuery q) throws AccessibilityException {
            assertEquals(MinecraftLauncherAutomation.WINDOW, q);
            if (failRead) throw new AccessibilityException("no_accessible_object");
            return script.apply(reads.getAndIncrement());
        }
        @Override public void press(AccessibleNode node) throws AccessibilityException {
            presses.incrementAndGet();
            if (failPress) throw new AccessibilityException("hr_0x80004005");
            onPress.run();
        }
        @Override public void close() { closes.incrementAndGet(); }
    }

    private final Set<String> running = new HashSet<>();
    private final AtomicLong clock = new AtomicLong();
    private final List<DirectLaunchService.DirectLaunchResult> results = new ArrayList<>();
    private final AtomicInteger pressedEvents = new AtomicInteger();
    private Runnable onSleep = () -> {};

    private DirectLaunchService service(FakeBridge bridge) {
        return new DirectLaunchService(List.of(minecraft), () -> bridge, () -> Set.copyOf(running), Runnable::run,
                clock::get, ms -> { clock.addAndGet(Duration.ofMillis(ms).toNanos()); onSleep.run(); },
                Duration.ofSeconds(30), Duration.ofSeconds(120), Duration.ofMillis(750));
    }

    private final DirectLaunchService.Listener listener = new DirectLaunchService.Listener() {
        @Override public void pressed() { pressedEvents.incrementAndGet(); }
        @Override public void finished(DirectLaunchService.DirectLaunchResult r) { results.add(r); }
    };

    private DirectLaunchService.DirectLaunchResult only() {
        assertEquals(1, results.size(), results.toString());
        return results.get(0);
    }

    @Test
    void pressesOnceAfterLoadingAndReportsSuccessOnlyWhenTheGameRuns() {
        AccessibleNode ready = launcher("MINECRAFT: JAVA EDITION", "Jogar", button("JOGAR", 0));
        FakeBridge bridge = new FakeBridge(i -> i < 2 ? null : i < 4 ? node(0, "", 0, node(42, "", 0)) : ready);
        AtomicInteger polls = new AtomicInteger();
        bridge.onPress = () -> onSleep = () -> { if (polls.incrementAndGet() == 3) running.add(ID); };
        DirectLaunchService s = service(bridge);
        assertNotNull(s.start(minecraft, listener));
        assertEquals(new DirectLaunchService.DirectLaunchResult(STARTED, "confirmed"), only());
        assertEquals(1, bridge.presses.get());
        assertEquals(1, pressedEvents.get());
        assertEquals(1, bridge.closes.get(), "bridge (COM) released");
        assertFalse(s.busy());
    }

    @Test
    void timesOutWithoutPressingWhenPlayStaysDisabled() {
        FakeBridge bridge = new FakeBridge(i -> launcher("MINECRAFT: JAVA EDITION", "Jogar", button("JOGAR", STATE_UNAVAILABLE)));
        service(bridge).start(minecraft, listener);
        assertEquals(new DirectLaunchService.DirectLaunchResult(MANUAL, "timeout_play_disabled"), only());
        assertEquals(0, bridge.presses.get());
        assertTrue(bridge.reads.get() <= 41, "bounded by the 30 s timeout: " + bridge.reads.get());
    }

    @Test
    void neverPressesWhenTheLauncherShowsADialogOrCannotBeRead() {
        FakeBridge dialog = new FakeBridge(i -> launcher("MINECRAFT: JAVA EDITION", "Jogar", button("JOGAR", 0), node(ROLE_ALERT, "Atualização", 0, button("Atualizar", 0))));
        service(dialog).start(minecraft, listener);
        assertEquals(new DirectLaunchService.DirectLaunchResult(MANUAL, "dialog"), only());
        assertEquals(0, dialog.presses.get());

        results.clear();
        FakeBridge broken = new FakeBridge(i -> null);
        broken.failRead = true;
        service(broken).start(minecraft, listener);
        assertEquals(new DirectLaunchService.DirectLaunchResult(MANUAL, "accessibility_error"), only());
        assertEquals(1, broken.closes.get());
    }

    @Test
    void aFailedPressIsNotRetried() {
        FakeBridge bridge = new FakeBridge(i -> launcher("MINECRAFT: JAVA EDITION", "Jogar", button("JOGAR", 0)));
        bridge.failPress = true;
        service(bridge).start(minecraft, listener);
        assertEquals(new DirectLaunchService.DirectLaunchResult(MANUAL, "press_failed"), only());
        assertEquals(1, bridge.presses.get());
        assertEquals(0, pressedEvents.get());
    }

    @Test
    void pressWithoutTheGameStartingIsNotReportedAsSuccess() {
        FakeBridge bridge = new FakeBridge(i -> launcher("MINECRAFT: JAVA EDITION", "Jogar", button("JOGAR", 0)));
        service(bridge).start(minecraft, listener);
        assertEquals(new DirectLaunchService.DirectLaunchResult(MANUAL, "not_confirmed"), only());
        assertEquals(1, bridge.presses.get());
    }

    @Test
    void cancelStopsBeforeAndAfterThePress() {
        FakeBridge waiting = new FakeBridge(i -> null);
        DirectLaunchService s = service(waiting);
        DirectLaunchService.Attempt[] attempt = new DirectLaunchService.Attempt[1];
        // Executor that defers, so the attempt can be cancelled before it runs.
        List<Runnable> queued = new ArrayList<>();
        DirectLaunchService deferred = new DirectLaunchService(List.of(minecraft), () -> waiting, () -> Set.copyOf(running), queued::add,
                clock::get, ms -> clock.addAndGet(Duration.ofMillis(ms).toNanos()), Duration.ofSeconds(30), Duration.ofSeconds(120), Duration.ofMillis(750));
        attempt[0] = deferred.start(minecraft, listener);
        attempt[0].cancel();
        queued.forEach(Runnable::run);
        assertEquals(new DirectLaunchService.DirectLaunchResult(CANCELLED, "cancelled"), only());

        results.clear();
        FakeBridge ready = new FakeBridge(i -> launcher("MINECRAFT: JAVA EDITION", "Jogar", button("JOGAR", 0)));
        DirectLaunchService after = service(ready);
        DirectLaunchService.Attempt[] holder = new DirectLaunchService.Attempt[1];
        List<Runnable> later = new ArrayList<>();
        DirectLaunchService two = new DirectLaunchService(List.of(minecraft), () -> ready, () -> Set.copyOf(running), later::add,
                clock::get, ms -> { clock.addAndGet(Duration.ofMillis(ms).toNanos()); holder[0].cancel(); },
                Duration.ofSeconds(30), Duration.ofSeconds(120), Duration.ofMillis(750));
        holder[0] = two.start(minecraft, listener);
        later.forEach(Runnable::run);
        assertEquals(new DirectLaunchService.DirectLaunchResult(CANCELLED, "cancelled_after_press"), only());
        assertEquals(1, ready.presses.get());
        assertFalse(s.busy());
        assertFalse(after.busy());
    }

    @Test
    void doesNotStartWhenTheGameRunsOrAnotherAttemptIsActive() {
        FakeBridge bridge = new FakeBridge(i -> null);
        running.add(ID);
        assertNull(service(bridge).start(minecraft, listener));
        assertEquals(new DirectLaunchService.DirectLaunchResult(ALREADY_RUNNING, "already_running"), only());
        assertEquals(0, bridge.reads.get());

        running.clear();
        results.clear();
        List<Runnable> queued = new ArrayList<>();
        DirectLaunchService s = new DirectLaunchService(List.of(minecraft), () -> bridge, () -> Set.copyOf(running), queued::add,
                clock::get, ms -> clock.addAndGet(Duration.ofMillis(ms).toNanos()), Duration.ofSeconds(30), Duration.ofSeconds(120), Duration.ofMillis(750));
        assertNotNull(s.start(minecraft, listener));
        assertTrue(s.busy());
        assertNull(s.start(minecraft, listener));
        assertEquals(new DirectLaunchService.DirectLaunchResult(BUSY, "attempt_in_progress"), only());
        assertEquals(1, queued.size(), "no second worker");
    }

    @Test
    void aGameStartedByTheUserMeanwhileEndsTheAttemptWithoutPressing() {
        FakeBridge bridge = new FakeBridge(i -> null);
        onSleep = () -> running.add(ID);
        service(bridge).start(minecraft, listener);
        assertEquals(new DirectLaunchService.DirectLaunchResult(STARTED, "started_by_user"), only());
        assertEquals(0, bridge.presses.get());
    }

    @Test
    void onlyMinecraftHasAnAutomation() {
        DirectLaunchService s = service(new FakeBridge(i -> null));
        assertTrue(s.automationFor(ID).isPresent());
        assertTrue(s.automationFor("riot:valorant").isEmpty());
        assertTrue(s.automationFor("loadingbay:marvel_rivals").isEmpty());
        assertTrue(s.automationFor("curseforge:minecraft").isEmpty());
    }

    // ---- MinecraftLauncherSettings (temporary files only) ----

    @Test
    void launcherSettingsAddAndRemoveOnlyTheAccessibilityOption(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("launcher_settings.json");
        Path backup = dir.resolve("backups").resolve("original.json");
        String original = "{\n  \"locale\": \"pt-BR\",\n  \"additionalCEFOptions\": [\"disable-gpu\"],\n  \"keepLauncherOpen\": true\n}\n";
        Files.writeString(file, original, StandardCharsets.UTF_8);
        var settings = new MinecraftLauncherSettings(file, backup);

        assertFalse(settings.enabled());
        settings.enable();
        settings.enable();
        assertTrue(settings.enabled());
        assertEquals(List.of("disable-gpu", MinecraftLauncherSettings.OPTION), MinecraftLauncherSettings.options(Files.readString(file)));
        assertTrue(Files.readString(file).contains("\"keepLauncherOpen\": true"));
        assertEquals(original, Files.readString(backup), "original kept before the first change");

        settings.disable();
        assertEquals(List.of("disable-gpu"), MinecraftLauncherSettings.options(Files.readString(file)));
        assertFalse(settings.enabled());
        try (var leftovers = Files.list(dir)) {
            assertEquals(0, leftovers.filter(p -> p.getFileName().toString().endsWith(".tmp")).count());
        }
    }

    @Test
    void disablingKeepsPreexistingOptionsAndLaterChanges(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("launcher_settings.json");
        Files.writeString(file, "{\n  \"additionalCEFOptions\": [\"disable-gpu\"],\n  \"locale\": \"pt-BR\"\n}");
        var settings = new MinecraftLauncherSettings(file, dir.resolve("backup.json"));
        settings.enable();
        // Later, the user or the launcher itself rewrites the file: new option after ours, other keys changed, other layout.
        String later = "{\r\n\t\"keepLauncherOpen\": false,\r\n\t\"additionalCEFOptions\": [ \"disable-gpu\" ,\"force-renderer-accessibility\", \"lang=pt-BR\" ],\r\n\t\"locale\": \"en-US\",\r\n\t\"profilesWidth\": 1280\r\n}\r\n";
        Files.writeString(file, later);
        settings.disable();
        String after = Files.readString(file);
        assertEquals(List.of("disable-gpu", "lang=pt-BR"), MinecraftLauncherSettings.options(after));
        String outsideArray = "\\[[^\\]]*\\]";
        assertEquals(later.replaceAll(outsideArray, "[]"), after.replaceAll(outsideArray, "[]"), "everything outside the array is byte-identical");
        settings.disable(); // nothing of ours left: file untouched
        assertEquals(after, Files.readString(file));
    }

    @Test
    void launcherSettingsWithoutTheKeyOrInAnUnexpectedFormat(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("launcher_settings.json");
        Files.writeString(file, "{\"locale\": \"en-US\"}");
        var settings = new MinecraftLauncherSettings(file, null);
        settings.enable();
        String text = Files.readString(file);
        assertEquals(List.of(MinecraftLauncherSettings.OPTION), MinecraftLauncherSettings.options(text));
        assertTrue(text.contains("\"locale\": \"en-US\""));

        String odd = "{\"additionalCEFOptions\": [1, true]}";
        Files.writeString(file, odd);
        assertThrows(IOException.class, settings::enable);
        assertEquals(odd, Files.readString(file), "never modified");

        Files.writeString(file, "not json");
        assertThrows(IOException.class, settings::enable);
        assertFalse(new MinecraftLauncherSettings(dir.resolve("missing.json"), null).available());
        new MinecraftLauncherSettings(dir.resolve("missing.json"), null).disable(); // no-op
    }
}
