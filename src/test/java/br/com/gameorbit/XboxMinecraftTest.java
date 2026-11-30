package br.com.gameorbit;

import br.com.gameorbit.service.diagnostics.DiagnosticSanitizer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class XboxMinecraftTest {
    @TempDir Path dir;

    @Test
    void detectsMinecraftJavaEditionWithStoreLauncherWithoutDuplicatingLauncher() throws Exception {
        Path dotMinecraft = Files.createDirectories(dir.resolve(".minecraft"));
        Path verDir = Files.createDirectories(dotMinecraft.resolve("versions/1.21.4"));
        Files.writeString(verDir.resolve("1.21.4.json"), "{}");

        List<XboxStoreDetector.StoreApp> storeApps = List.of(
                new XboxStoreDetector.StoreApp("Microsoft.4297127D64EC6", "Microsoft.4297127D64EC6_8wekyb3d8bbwe",
                        "Microsoft.4297127D64EC6_8wekyb3d8bbwe!Minecraft", "C:/XboxGames/Minecraft Launcher/Content"),
                new XboxStoreDetector.StoreApp("Microsoft.WindowsCalculator", "Microsoft.WindowsCalculator_8wekyb3d8bbwe",
                        "Microsoft.WindowsCalculator_8wekyb3d8bbwe!App", "C:/Program Files/WindowsApps/Calc"),
                new XboxStoreDetector.StoreApp("Microsoft.Windows.Photos", "Microsoft.Windows.Photos_8wekyb3d8bbwe",
                        "Microsoft.Windows.Photos_8wekyb3d8bbwe!App", "C:/Program Files/WindowsApps/Photos"),
                new XboxStoreDetector.StoreApp("Microsoft.GamingApp", "Microsoft.GamingApp_8wekyb3d8bbwe",
                        "Microsoft.GamingApp_8wekyb3d8bbwe!Microsoft.Xbox.App", "C:/Program Files/WindowsApps/Xbox"),
                new XboxStoreDetector.StoreApp("Microsoft.GamingServices", "Microsoft.GamingServices_8wekyb3d8bbwe",
                        "", "C:/Program Files/WindowsApps/GamingServices"),
                new XboxStoreDetector.StoreApp("Microsoft.WindowsStore", "Microsoft.WindowsStore_8wekyb3d8bbwe",
                        "Microsoft.WindowsStore_8wekyb3d8bbwe!App", "C:/Program Files/WindowsApps/Store")
        );

        XboxStoreDetector.XboxScanResult scan = XboxStoreDetector.xboxAndStore(new File[0], List.of(), dotMinecraft, List.of(), storeApps, List.of());
        assertEquals(1, scan.games().size());
        Game java = scan.games().getFirst();
        assertEquals("xbox:minecraft_java", java.id());
        assertEquals("Minecraft: Java Edition", java.name());
        assertEquals("Xbox", java.platform());
        assertEquals("shell:AppsFolder\\Microsoft.4297127D64EC6_8wekyb3d8bbwe!Minecraft", java.launchUri());
        assertNull(scan.games().stream().filter(g -> g.id().equals("xbox:minecraft_launcher")).findFirst().orElse(null));
        assertTrue(scan.ignoredApps().stream().anyMatch(i -> i.name().equals("Microsoft.WindowsCalculator")));
        assertTrue(scan.ignoredApps().stream().anyMatch(i -> i.name().equals("Microsoft.GamingApp")));
    }

    @Test
    void doesNotInventJavaEditionWhenOnlyLauncherIsInstalled() throws Exception {
        Path emptyMinecraft = Files.createDirectories(dir.resolve(".minecraft-empty"));
        List<XboxStoreDetector.StoreApp> storeApps = List.of(
                new XboxStoreDetector.StoreApp("Microsoft.4297127D64EC6", "Microsoft.4297127D64EC6_8wekyb3d8bbwe",
                        "Microsoft.4297127D64EC6_8wekyb3d8bbwe!Minecraft", "")
        );

        XboxStoreDetector.XboxScanResult scan = XboxStoreDetector.xboxAndStore(new File[0], List.of(), emptyMinecraft, List.of(), storeApps, List.of());
        assertEquals(1, scan.games().size());
        assertEquals("xbox:minecraft_launcher", scan.games().getFirst().id());
        assertEquals("Minecraft Launcher", scan.games().getFirst().name());
    }

    @Test
    void detectsJavaAndBedrockSeparatelyPlusXboxGamesConfig() throws Exception {
        Path dotMinecraft = Files.createDirectories(dir.resolve(".minecraft"));
        Files.writeString(Files.createDirectories(dotMinecraft.resolve("versions/26.3")).resolve("26.3.json"), "{}");

        Path customRoot = Files.createDirectories(dir.resolve("DDrive/XboxGames"));
        Path gameContent = Files.createDirectories(customRoot.resolve("Forza Horizon 5/Content"));
        Files.createFile(gameContent.resolve("ForzaHorizon5.exe"));
        Files.writeString(gameContent.resolve("MicrosoftGame.Config"),
                "<Game><Identity Name=\"Microsoft.624F8B84B80\"/><ExecutableList><Executable Name=\"ForzaHorizon5.exe\"/></ExecutableList>"
                        + "<ShellVisuals DefaultDisplayName=\"Forza Horizon 5\"/></Game>");

        List<XboxStoreDetector.StoreApp> storeApps = List.of(
                new XboxStoreDetector.StoreApp("Microsoft.4297127D64EC6", "Microsoft.4297127D64EC6_8wekyb3d8bbwe",
                        "Microsoft.4297127D64EC6_8wekyb3d8bbwe!Minecraft", ""),
                new XboxStoreDetector.StoreApp("Microsoft.MinecraftUWP", "Microsoft.MinecraftUWP_8wekyb3d8bbwe",
                        "Microsoft.MinecraftUWP_8wekyb3d8bbwe!App", dir.resolve("Bedrock").toString()),
                new XboxStoreDetector.StoreApp("Microsoft.624F8B84B80", "Microsoft.624F8B84B80_8wekyb3d8bbwe",
                        "Microsoft.624F8B84B80_8wekyb3d8bbwe!AppForza", gameContent.toString())
        );

        XboxStoreDetector.XboxScanResult scan = XboxStoreDetector.xboxAndStore(new File[0], List.of(customRoot), dotMinecraft, List.of(), storeApps, List.of());
        assertEquals(3, scan.games().size());
        assertTrue(scan.games().stream().anyMatch(g -> g.id().equals("xbox:minecraft_java")));
        assertTrue(scan.games().stream().anyMatch(g -> g.id().equals("xbox:minecraft_bedrock")));
        Game forza = scan.games().stream().filter(g -> g.name().equals("Forza Horizon 5")).findFirst().orElseThrow();
        assertEquals("shell:AppsFolder\\Microsoft.624F8B84B80_8wekyb3d8bbwe!AppForza", forza.launchUri());
    }

    @Test
    void playtimeDifferentiatesMinecraftJavaBedrockLauncherGameShelfAndNetBeansAndSanitizesTokens() throws Exception {
        Game java = new Game("xbox:minecraft_java", "Minecraft: Java Edition", "Xbox", dir.toString(), "", "", true, "", 0, false);
        Game bedrock = new Game("xbox:minecraft_bedrock", "Minecraft: Bedrock Edition", "Xbox", dir.toString(), "Minecraft.Windows.exe", "", true, "", 0, false);
        Game launcher = new Game("xbox:minecraft_launcher", "Minecraft Launcher", "Xbox", dir.toString(), "MinecraftLauncher.exe", "", true, "", 0, false);

        String javaw = "C:/Users/TestUser/AppData/Local/Packages/Microsoft.4297127D64EC6_8wekyb3d8bbwe/LocalCache/Local/runtime/java-runtime-delta/bin/javaw.exe";
        String mcCmd = javaw + " -Xmx2G -Djava.library.path=natives net.minecraft.client.main.Main --username Player --version 1.21.4 --gameDir C:/Users/TestUser/AppData/Roaming/.minecraft --accessToken secret-jwt-token-xyz --uuid 1234567890abcdef";
        String gameShelfCmd = javaw + " -jar C:/Program Files/GameShelf/gameshelf-0.1.0.jar br.com.gameshelf.Main";
        String netBeansCmd = javaw + " -Dnetbeans.home=C:/Program Files/Apache NetBeans/netbeans/platform org.netbeans.Main";

        assertTrue(ProcessMatcher.matches(java, javaw, mcCmd));
        assertFalse(ProcessMatcher.matches(java, javaw, gameShelfCmd));
        String gameOrbitDevCmd = javaw + " -cp target/classes br.com.gameorbit.Main --version 1.21 --gameDir C:/x minecraft";
        assertFalse(ProcessMatcher.matches(java, javaw, gameOrbitDevCmd), "GameOrbit itself (renamed package) is never Minecraft");
        assertFalse(ProcessMatcher.matches(java, javaw, netBeansCmd));
        assertFalse(ProcessMatcher.matches(java, javaw, ""));
        assertFalse(ProcessMatcher.matches(java, "C:/XboxGames/Minecraft Launcher/Content/Minecraft.exe", ""));

        assertTrue(ProcessMatcher.matches(bedrock, "C:/Program Files/WindowsApps/Microsoft.MinecraftUWP/Minecraft.Windows.exe", ""));
        assertFalse(ProcessMatcher.matches(bedrock, "C:/XboxGames/Minecraft Launcher/Content/Minecraft.exe", ""));
        assertFalse(ProcessMatcher.matches(launcher, "C:/Program Files (x86)/Minecraft Launcher/MinecraftLauncher.exe", ""));

        String sanitized = DiagnosticSanitizer.sanitize(mcCmd);
        assertFalse(sanitized.contains("secret-jwt-token-xyz"));
        assertFalse(sanitized.contains("1234567890abcdef"));
        assertFalse(sanitized.contains("TestUser"));
    }

    @Test
    void permissionErrorsInUnreadableFoldersDoNotCrashXboxScan() {
        Path unreadable = dir.resolve("ProtectedWindowsApps/Sub");
        XboxStoreDetector.XboxScanResult scan = XboxStoreDetector.xboxAndStore(
                new File[0],
                List.of(unreadable),
                dir.resolve("missing-minecraft"),
                List.of(),
                List.of(new XboxStoreDetector.StoreApp("Microsoft.MinecraftUWP", "Microsoft.MinecraftUWP_8wekyb3d8bbwe",
                        "Microsoft.MinecraftUWP_8wekyb3d8bbwe!App", unreadable.toString())),
                List.of()
        );
        assertEquals(1, scan.games().size());
        assertEquals("xbox:minecraft_bedrock", scan.games().getFirst().id());
    }
}
