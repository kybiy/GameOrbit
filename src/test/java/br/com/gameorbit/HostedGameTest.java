package br.com.gameorbit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Games that run inside a compatibility layer or runner kept in another folder. */
class HostedGameTest {
    @TempDir Path dir;

    private static final String HOST = "C:\\Tools\\runner\\runner.exe";
    private static final String GAME = "D:\\Games\\Big Game\\game\\big_master.exe";

    private static Game local(String id, String folder, String exe, String monitored) {
        return new Game("local:" + id, id, "Local", folder, exe, "", true, monitored, 0, false);
    }

    private static final Game BIG = local("big", "D:\\Games\\Big Game", GAME, "");

    private static String evidence(String args, Game... games) {
        return HostedGameRules.evidence("\"" + HOST + "\" " + args, HOST, List.of(games));
    }

    private static Playtime.ObservedProcess host(String evidence) {
        return new Playtime.ObservedProcess(7, Optional.empty(), HOST, "runner.exe", evidence, "ProcessHandle", true);
    }

    @Test
    void theHostIsCountedAsTheGameAndOtherArgumentsAreDropped() {
        String e = evidence("run \"" + GAME + "\" --execute --token secret", BIG);
        assertEquals(HostedGameRules.EVIDENCE + "d:/games/big game/game/big_master.exe", e);
        assertEquals(BIG, ProcessMatcher.evaluateProcess(List.of(BIG), host(e)).matched());
        assertEquals(e, evidence("\"" + GAME + "\"", BIG), "without a verb too");
    }

    @Test
    void argumentsThatNameNoLibraryGameLeaveNoTrace() {
        assertEquals("", evidence("run \"D:\\Games\\Other\\other.exe\"", BIG));
        assertEquals("", evidence("run \"D:\\Games\\Big Game Two\\big.exe\"", BIG), "folder with a common prefix");
        assertEquals("", evidence("--user someone --token secret", BIG));
        assertEquals("", evidence("a archive.7z \"" + GAME + "\"", BIG), "a tool that receives the file further on");
        assertEquals("", HostedGameRules.evidence(null, HOST, List.of(BIG)));
    }

    @Test
    void shellsLaunchersHelpersAndWindowsProgramsAreNeverHosts() {
        for (String name : List.of("cmd.exe", "powershell.exe", "steam.exe", "runner-launcher.exe", "CrashHandler64.exe", "GameOrbit.exe", "java.exe")) {
            assertFalse(HostedGameRules.mayHost("C:\\Tools\\" + name), name);
        }
        String windows = System.getenv("SystemRoot");
        if (windows != null) assertFalse(HostedGameRules.mayHost(windows + "\\System32\\tool.exe"));
        assertTrue(HostedGameRules.mayHost(HOST));
    }

    @Test
    void aGameAddedThroughItsLauncherIsRecognisedByItsFolder() {
        Game viaLauncher = local("launcher", "D:\\Games\\Big Game", "D:\\Games\\Big Game\\BigLauncher.exe", "");
        assertFalse(evidence("run \"" + GAME + "\"", viaLauncher).isEmpty());
        Game monitored = local("monitored", "D:\\Games\\Big Game", "D:\\Games\\Big Game\\BigLauncher.exe", GAME);
        assertFalse(evidence("run \"" + GAME + "\"", monitored).isEmpty(), "the monitored executable");
        Game other = local("other", "D:\\Games\\Big Game", "D:\\Games\\Big Game\\BigLauncher.exe", "D:\\Games\\Big Game\\else.exe");
        assertEquals("", evidence("run \"" + GAME + "\"", other), "a chosen executable is exact");
        Game broad = local("broad", "D:\\Games", "D:\\Games\\x.exe", "");
        assertEquals("", evidence("run \"" + GAME + "\"", broad), "a folder of many games says nothing");
    }

    @Test
    void onlyManualInstalledGamesAreMatchedAndADirectMatchWins() {
        Game steam = new Game("steam:1", "S", "Steam", "D:\\Games\\Big Game", GAME, "steam://rungameid/1", true, "", 0, false);
        assertEquals("", evidence("run \"" + GAME + "\"", steam));
        assertEquals("", evidence("run \"" + GAME + "\"", BIG.withInstalled(false)));
        Game direct = local("direct", "C:\\Tools\\runner", "C:\\Tools\\runner\\runner-launcher.exe", HOST);
        String e = evidence("run \"" + GAME + "\"", BIG);
        assertEquals(direct, ProcessMatcher.evaluateProcess(List.of(BIG, direct), host(e)).matched(), "no conflict between both entries");
    }

    /** Real Windows enumeration: a copied system program plays the host, with the game only in its arguments. */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aRealHostProcessIsCountedAndItsOtherArgumentsAreNotKept() throws Exception {
        Path root = Files.createDirectories(dir.resolve("Big Game/game"));
        Path game = Files.createFile(root.resolve("big_master.exe"));
        Path runner = Files.createDirectories(dir.resolve("elsewhere")).resolve("runner.exe");
        Files.copy(Path.of(System.getenv("SystemRoot"), "System32", "cmd.exe"), runner);
        Library lib = new Library(dir.resolve("library.properties"));
        lib.add(local("big", dir.resolve("Big Game").toString(), game.toString(), ""));
        // cmd ignores what comes before /k, then waits on its open input pipe.
        Process child = new ProcessBuilder(runner.toString(), "run", game.toString(), "--token=test-secret", "/k").start();
        try {
            Playtime tracker = new Playtime(lib);
            boolean seen = false;
            for (int i = 0; i < 20 && !seen; i++) {
                tracker.poll();
                seen = tracker.matchedPids().getOrDefault("local:big", List.of()).contains(child.pid());
                if (!seen) Thread.sleep(150);
            }
            assertTrue(child.isAlive(), "the host is still running");
            assertTrue(seen, "the host counts as the game");
            tracker.poll();
            assertTrue(tracker.sessions().containsKey("local:big"), "still counted from the process cache");
            assertTrue(tracker.cachedCommandLines().stream().noneMatch(c -> c.contains("secret")), "other arguments are not kept");
            assertTrue(tracker.lastInspections().stream().noneMatch(i -> i.toString().contains("secret")));
        } finally {
            child.destroyForcibly();
            child.waitFor(10, TimeUnit.SECONDS);
        }
    }
}
