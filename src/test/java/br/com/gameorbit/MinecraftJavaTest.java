package br.com.gameorbit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Minecraft Java from every launcher/loader counts on the single "xbox:minecraft_java" entry. */
final class MinecraftJavaTest {
    @TempDir Path dir;

    private static final String CF = "C:/Users/U/curseforge/minecraft";
    private static final String CF_JAVA = CF + "/Install/java/java-runtime-gamma/bin/javaw.exe";
    private static final String STORE_JAVA = "C:/Users/U/AppData/Local/Packages/Microsoft.4297127D64EC6_8wekyb3d8bbwe/LocalCache/Local/runtime/java-runtime-delta/windows-x64/java-runtime-delta/bin/javaw.exe";
    private static final String GAME_ARGS = " --username Player --version %s --gameDir \"%s\" --assetsDir " + CF + "/Install/assets"
            + " --assetIndex 17 --uuid 0123456789abcdef --accessToken eyJ.secret.token --clientId abc --xuid 42 --userType msa";

    private static String cmd(String java, String main, String version, String gameDir) {
        return "\"" + java + "\" -Xmx4G -Djava.library.path=natives -cp libs.jar " + main + GAME_ARGS.formatted(version, gameDir);
    }

    static final List<String> CLIENTS = List.of(
            cmd(STORE_JAVA, "net.minecraft.client.main.Main", "1.21.4", "C:/Users/U/AppData/Roaming/.minecraft"),
            cmd("D:/Games/MC/runtime/bin/javaw.exe", "net.minecraft.client.main.Main", "26.3", "D:/Games/MC/.minecraft"),
            cmd(CF_JAVA, "cpw.mods.bootstraplauncher.BootstrapLauncher", "forge-47.4.10", CF + "/Instances/All the Mods 9")
                    + " --launchTarget forgeclient --fml.forgeVersion 47.4.10",
            cmd(CF_JAVA, "net.minecraftforge.bootstrap.ForgeBootstrap", "forge-52.0.1", CF + "/Instances/Pack"),
            cmd(CF_JAVA, "cpw.mods.modlauncher.Launcher", "1.16.5-forge-36.2.39", CF + "/Instances/Old Pack")
                    + " --launchTarget fmlclient",
            cmd(CF_JAVA, "cpw.mods.bootstraplauncher.BootstrapLauncher", "neoforge-21.1.77", CF + "/Instances/Neo")
                    + " --launchTarget forgeclient --fml.neoForgeVersion 21.1.77",
            cmd(CF_JAVA, "net.neoforged.fml.startup.Client", "neoforge-21.10.1", CF + "/Instances/Neo 2"),
            cmd(CF_JAVA, "net.fabricmc.loader.impl.launch.knot.KnotClient", "fabric-loader-0.19.3-1.21.11", CF + "/Instances/Fabric Pack"),
            cmd(CF_JAVA, "org.quiltmc.loader.impl.launch.knot.KnotClient", "quilt-loader-0.26.0-1.20.1", CF + "/Instances/Quilt"),
            cmd(STORE_JAVA, "net.minecraft.launchwrapper.Launch", "1.12.2-OptiFine_HD_U_G5", "C:/Users/U/AppData/Roaming/.minecraft")
                    + " --tweakClass optifine.OptiFineTweaker",
            cmd("C:/Program Files/Java/jdk-8/bin/javaw.exe", "net.minecraft.launchwrapper.Launch", "1.12.2-forge-14.23.5.2860", "E:/MultiMC/instances/RLCraft/.minecraft")
                    + " --tweakClass net.minecraftforge.fml.common.launcher.FMLTweaker");

    static final List<String> NOT_CLIENTS = List.of(
            "",
            "\"C:/Program Files/GameOrbit/runtime/bin/javaw.exe\" -cp app/gameorbit-0.1.0-alpha.3.jar br.com.gameorbit.Main",
            "\"C:/Program Files/Apache NetBeans/jdk/bin/java.exe\" -Dnetbeans.home=x org.netbeans.Main --version 1",
            "\"C:/Program Files/JetBrains/IntelliJ IDEA/jbr/bin/java.exe\" com.intellij.idea.Main --version 2025",
            "\"C:/eclipse/jre/bin/javaw.exe\" -jar eclipse/plugins/org.eclipse.equinox.launcher.jar --version 4",
            "\"C:/Java/bin/java.exe\" -Xmx4G -jar server.jar net.minecraft.bundler.Main nogui",
            "\"C:/Java/bin/java.exe\" -cp fabric-server-launch.jar net.fabricmc.loader.impl.launch.knot.KnotServer nogui",
            "\"C:/Java/bin/java.exe\" cpw.mods.bootstraplauncher.BootstrapLauncher --launchTarget forgeserver --gameDir . --version 47",
            "\"C:/Java/bin/javaw.exe\" -jar forge-1.20.1-47.4.10-installer.jar net.minecraftforge.installer.SimpleInstaller --installClient",
            "\"C:/Java/bin/javaw.exe\" -jar fabric-installer-1.0.jar net.fabricmc.installer.Main client -dir " + CF,
            "\"C:/Java/bin/javaw.exe\" -jar some-other-app.jar --version 3",
            "\"" + CF_JAVA + "\" -cp tool.jar com.example.ModEditor --gameDir " + CF + "/Instances/Pack");

    @Test void identifiesEveryLauncherAndLoaderButNothingElse() {
        Game java = new Game("xbox:minecraft_java", "Minecraft: Java Edition", "Xbox", "C:/Users/U/AppData/Roaming/.minecraft", "", "", true, "", 0, false);
        for (String c : CLIENTS) {
            String exe = c.substring(1, c.indexOf('"', 1));
            assertTrue(JavaProcessRules.isMinecraftJavaCommandLine(c), c);
            assertTrue(ProcessMatcher.matches(java, exe, c), "matches(): " + c);
        }
        for (String c : NOT_CLIENTS) {
            assertFalse(JavaProcessRules.isMinecraftJavaCommandLine(c), c);
        }
        assertEquals("Fabric", JavaProcessRules.minecraftLoader(CLIENTS.get(7)));
        assertEquals("NeoForge", JavaProcessRules.minecraftLoader(CLIENTS.get(5)));
        assertEquals("Forge", JavaProcessRules.minecraftLoader(CLIENTS.get(2)));
        assertEquals("Vanilla", JavaProcessRules.minecraftLoader(CLIENTS.get(0)));
        // Evidence reduction keeps identification and drops every argument.
        for (String c : CLIENTS) {
            String evidence = JavaProcessRules.javaEvidence(c);
            assertTrue(evidence.startsWith(JavaProcessRules.MINECRAFT_EVIDENCE) && !evidence.contains("token") && !evidence.contains("--"), evidence);
            assertTrue(ProcessMatcher.matches(java, c.substring(1, c.indexOf('"', 1)), evidence));
        }
        for (String c : NOT_CLIENTS) if (!c.isEmpty()) {
            assertEquals(JavaProcessRules.OTHER_JAVA_EVIDENCE, JavaProcessRules.javaEvidence(c));
            assertFalse(ProcessMatcher.matches(java, "C:/Java/bin/javaw.exe", JavaProcessRules.javaEvidence(c)));
        }
        assertEquals("", JavaProcessRules.javaEvidence(""), "Unreadable stays retryable");
    }

    /** Folder names never exclude a client: only the main class, the -jar name and server arguments do. */
    static final List<String> CLIENTS_IN_MISLEADING_FOLDERS = List.of(
            cmd("C:/Users/U/.jdks/jetbrains/intellij-jbr-21/bin/javaw.exe", "net.minecraft.client.main.Main", "1.21.4",
                    "D:/Projetos/NetBeansProjects/mods/.minecraft"),
            cmd(CF_JAVA, "cpw.mods.bootstraplauncher.BootstrapLauncher", "forge-47.4.10", "E:/Downloads/installer.jar/Instances/Pack")
                    + " --launchTarget forgeclient",
            "\"C:/Program Files/Apache NetBeans/jdk/bin/javaw.exe\" -Xmx4G -cp \"C:/IntelliJ/eclipse/plugins/libs.jar\" "
                    + "net.fabricmc.loader.impl.launch.knot.KnotClient" + GAME_ARGS.formatted("fabric-loader-0.19.3-1.21.11", "D:/gameorbit-tests/nogui-pack"),
            cmd(STORE_JAVA, "org.example.Wrapper", "1.21.4", "C:/Users/U/AppData/Roaming/.minecraft")
                    + " --mainClass=net.minecraft.client.main.Main");

    static final List<String> SERVERS_AND_TOOLS_BY_MEANING = List.of(
            "\"C:/Java/bin/java.exe\" -Xmx4G -jar minecraft_server.1.12.2.jar --version 1.12.2 --gameDir D:/srv --assetsDir x",
            "\"C:/Java/bin/java.exe\" -cp x.jar org.example.Wrapper net.minecraft.server.Main --version 1 --gameDir . --assetsDir a",
            "\"C:/Java/bin/java.exe\" -cp x.jar net.minecraft.client.main.Main --version 1 --gameDir . --assetsDir a NOGUI",
            "\"C:/Java/bin/java.exe\" -jar neoforge-21.1.77-installer.jar --version 1 --gameDir . --assetsDir a");

    @Test void foldersNamedLikeToolsDoNotHideClientsButSemanticsStillExclude() {
        Game java = new Game("xbox:minecraft_java", "Minecraft: Java Edition", "Xbox", "C:/Users/U/AppData/Roaming/.minecraft", "", "", true, "", 0, false);
        for (String c : CLIENTS_IN_MISLEADING_FOLDERS) {
            assertTrue(JavaProcessRules.isMinecraftJavaCommandLine(c), c);
            String evidence = JavaProcessRules.javaEvidence(c);
            assertTrue(evidence.startsWith(JavaProcessRules.MINECRAFT_EVIDENCE) && !evidence.contains("token") && !evidence.contains("/"), evidence);
            assertTrue(ProcessMatcher.matches(java, "C:/Java/bin/javaw.exe", evidence));
        }
        assertEquals("Fabric", JavaProcessRules.minecraftLoader(CLIENTS_IN_MISLEADING_FOLDERS.get(2)));
        for (String c : SERVERS_AND_TOOLS_BY_MEANING) {
            assertFalse(JavaProcessRules.isMinecraftJavaCommandLine(c), c);
            assertEquals(JavaProcessRules.OTHER_JAVA_EVIDENCE, JavaProcessRules.javaEvidence(c));
        }
        var parsed = JavaProcessRules.parse("\"C:/J/bin/javaw.exe\" -Xmx2G -cp \"a b/c.jar\" --add-opens java.base/x=ALL-UNNAMED @args.txt net.minecraft.client.main.Main --version 1");
        assertEquals("net.minecraft.client.main.main", parsed.main());
        assertFalse(parsed.jar());
        assertEquals("minecraft_server.jar", JavaProcessRules.parse("java -jar \"D:/a b/minecraft_server.jar\" nogui").main());
    }

    @Test void launchersAloneDoNotCountAndTwoInstancesShareOneSession() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        Game java = new Game("xbox:minecraft_java", "Minecraft: Java Edition", "Xbox", "C:/Users/U/AppData/Roaming/.minecraft", "", "", true, "", 3600, true);
        Game bedrock = new Game("xbox:minecraft_bedrock", "Minecraft: Bedrock Edition", "Xbox", "C:/XboxGames/Minecraft", "C:/XboxGames/Minecraft/Minecraft.Windows.exe", "", true, "", 10, false);
        lib.add(java);
        lib.add(bedrock);
        AtomicLong wall = new AtomicLong(1_800_000_000L), mono = new AtomicLong();
        Clock clock = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochSecond(wall.get()); }
        };
        AtomicReference<List<Playtime.ObservedProcess>> running = new AtomicReference<>(List.of());
        Playtime tracker = new Playtime(lib, clock, mono::get, running::get, true);
        Runnable step = () -> { wall.addAndGet(2); mono.addAndGet(2_000_000_000L); tracker.poll(); };
        var launcher = new Playtime.ObservedProcess(10, Optional.of(Instant.ofEpochSecond(1_799_999_000L)),
                "C:/Program Files/WindowsApps/Microsoft.4297127D64EC6/Minecraft.exe", "Minecraft.exe", "", "ProcessHandle", true);
        var curseforge = new Playtime.ObservedProcess(11, Optional.of(Instant.ofEpochSecond(1_799_999_000L)),
                "C:/Users/U/AppData/Local/Programs/CurseForge Windows/CurseForge.exe", "CurseForge.exe", "", "ProcessHandle", true);
        var otherJava = new Playtime.ObservedProcess(12, Optional.of(Instant.ofEpochSecond(1_799_999_000L)),
                CF_JAVA, "javaw.exe", NOT_CLIENTS.get(11), "ProcessHandle", true);

        running.set(List.of(launcher, curseforge, otherJava));
        tracker.poll();
        for (int i = 0; i < 3; i++) step.run();
        assertTrue(tracker.sessions().isEmpty(), "Launcher/CurseForge without a game must not count");

        var vanilla = new Playtime.ObservedProcess(20, Optional.of(Instant.ofEpochSecond(wall.get())), STORE_JAVA, "javaw.exe", CLIENTS.get(0), "ProcessHandle", true);
        var modpack = new Playtime.ObservedProcess(21, Optional.of(Instant.ofEpochSecond(wall.get())), CF_JAVA, "javaw.exe", CLIENTS.get(7), "QueryFullProcessImageName", true);
        running.set(List.of(launcher, curseforge, vanilla, modpack));
        step.run();
        for (int i = 0; i < 5; i++) step.run(); // 10 s with two clients open at once
        assertEquals(java.id(), String.join(",", tracker.sessions().keySet()), "Single entry, Bedrock untouched");
        long counted = lib.get(java.id()).seconds() - 3600;
        assertTrue(counted >= 8 && counted <= 12, "No double counting with two instances: " + counted);
        assertEquals(10L, lib.get(bedrock.id()).seconds());
        var inspection = tracker.lastInspections().stream().filter(i -> i.pid() == 21).findFirst().orElseThrow();
        assertEquals("MATCHED", inspection.status());
        assertEquals("Minecraft Java client (Fabric)", inspection.reason());
        assertFalse(inspection.toString().contains("secret"), "Arguments never reach diagnostics");

        running.set(List.of(launcher, curseforge, modpack)); // vanilla closed, modpack continues
        step.run();
        assertTrue(tracker.sessions().containsKey(java.id()));
        running.set(List.of(launcher, curseforge));
        step.run();
        long total = lib.get(java.id()).seconds();
        for (int i = 0; i < 3; i++) step.run();
        assertTrue(tracker.sessions().isEmpty(), "Session ends when the last client closes");
        assertEquals(total, lib.get(java.id()).seconds());
        lib.save();
        assertEquals(total, new Library(dir.resolve("library.properties")).get(java.id()).seconds(), "Persisted");
    }

    @Test void curseForgeOnlyInstallCreatesTheSameJavaEntry() throws Exception {
        Path cfInstall = Files.createDirectories(dir.resolve("curseforge/minecraft/Install/versions/forge-47.4.10"));
        Files.writeString(cfInstall.resolve("forge-47.4.10.json"), "{}");
        var scan = XboxStoreDetector.xboxAndStore(new File[0], List.of(), dir.resolve("no-dot-minecraft"),
                List.of(dir.resolve("curseforge/minecraft/Install")), List.of(), List.of(), List.of());
        var javaEntries = scan.games().stream().filter(g -> g.name().contains("Java")).toList();
        assertEquals(1, javaEntries.size());
        assertEquals("xbox:minecraft_java", javaEntries.getFirst().id());
        assertTrue(XboxStoreDetector.minecraftJavaRoots(List.of(Path.of("E:/Games"))).contains(Path.of("E:/Games/curseforge/minecraft/Install")));
    }

    /** Real Windows enumeration: arguments come from the Win32 command-line query, not ProcessHandle. */
    @Test @EnabledOnOs(OS.WINDOWS)
    void realProcessIsIdentifiedThroughWin32CommandLine() throws Exception {
        Library lib = new Library(dir.resolve("library.properties"));
        lib.add(new Game("xbox:minecraft_java", "Minecraft: Java Edition", "Xbox", dir.toString(), "", "", true, "", 0, false));
        String javaw = Path.of(System.getProperty("java.home"), "bin", "javaw.exe").toString();
        // The stub runs from its own classpath, so the checkout folder name (e.g. "GameOrbit-...") never
        // reaches the child's command line; only the launcher-style arguments below identify it.
        Path stubClasses = dir.resolve("stub-classes");
        Path stub = Files.createDirectories(stubClasses.resolve("net/minecraft/client/main")).resolve("Main.class");
        try (var in = net.minecraft.client.main.Main.class.getResourceAsStream("Main.class")) {
            Files.copy(java.util.Objects.requireNonNull(in, "stub class"), stub);
        }
        // A real Minecraft may already be open on this machine: only the test's own PID decides the result.
        Playtime before = new Playtime(lib);
        before.poll();
        Set<Long> foreign = Set.copyOf(before.matchedPids().getOrDefault("xbox:minecraft_java", List.of()));
        Process child = new ProcessBuilder(javaw, "-cp", stubClasses.toString(), "net.minecraft.client.main.Main",
                "--username", "Player", "--version", "1.21.11", "--gameDir", dir.resolve("Instances/Pack").toString(),
                "--assetsDir", dir.resolve("assets").toString(), "--accessToken", "test-secret-token").start();
        try {
            assertTrue(ProcessCommandLine.query(child.pid()).contains("--accessToken"), "Win32 query returns the arguments");
            Playtime tracker = new Playtime(lib);
            boolean seen = false;
            for (int i = 0; i < 20 && !seen; i++) {
                tracker.poll();
                seen = tracker.matchedPids().getOrDefault("xbox:minecraft_java", List.of()).contains(child.pid());
                if (!seen) Thread.sleep(150);
            }
            assertTrue(seen, () -> "Child client matched through the optimized Toolhelp32 enumeration: "
                    + tracker.lastInspections().stream().filter(i -> i.pid() == child.pid()).toList());
            assertTrue(tracker.sessions().containsKey("xbox:minecraft_java"), "Playing indicator/session active");
            assertTrue(tracker.lastInspections().stream().noneMatch(i -> i.toString().contains("test-secret-token")));
            var cached = tracker.cachedCommandLines();
            assertTrue(cached.contains(JavaProcessRules.MINECRAFT_EVIDENCE + "Vanilla"), "Cache keeps only game + loader evidence: " + cached);
            assertTrue(cached.stream().noneMatch(c -> c.contains("--") || c.contains("token") || c.contains(":\\")),
                    "No arguments, tokens or paths retained after identification");
            assertFalse(foreign.contains(child.pid()));
            child.destroy();
            assertTrue(child.waitFor(10, TimeUnit.SECONDS));
            // Windows may list the exited process for a moment on slow machines: allow a few monitor cycles.
            for (int i = 0; i < 20 && ownPidListed(tracker, child.pid()); i++) {
                tracker.poll();
                if (ownPidListed(tracker, child.pid())) Thread.sleep(250);
            }
            assertFalse(ownPidListed(tracker, child.pid()), "The test's own client is no longer matched after it exits");
            if (foreign.isEmpty()) {
                for (int i = 0; i < 20 && tracker.sessions().containsKey("xbox:minecraft_java"); i++) {
                    tracker.poll();
                    if (tracker.sessions().containsKey("xbox:minecraft_java")) Thread.sleep(250);
                }
                assertFalse(tracker.sessions().containsKey("xbox:minecraft_java"), "Session closes with the game");
            } else {
                // A real client the test did not start is still open: the session follows it, not the stub.
                assertEquals(!tracker.matchedPids().getOrDefault("xbox:minecraft_java", List.of()).isEmpty(),
                        tracker.sessions().containsKey("xbox:minecraft_java"), "Session follows the remaining client");
            }
        } finally {
            child.destroyForcibly();
        }
    }

    private static boolean ownPidListed(Playtime tracker, long pid) {
        return tracker.matchedPids().getOrDefault("xbox:minecraft_java", List.of()).contains(pid);
    }
}
