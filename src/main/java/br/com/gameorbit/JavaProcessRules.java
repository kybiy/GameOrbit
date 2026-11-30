package br.com.gameorbit;

import java.time.Instant;
import java.util.*;
import java.util.stream.Stream;

import br.com.gameorbit.Playtime.*;

/**
 * Rules for Java processes, used to recognize Minecraft Java Edition with any launcher or loader.
 *
 * <p>Only {@link #javaEvidence} ever sees a raw Java command line, and it immediately reduces it to
 * {@code evidence:minecraft-java;loader=...} or {@code evidence:java-other}. Sensitive launcher
 * arguments (access token, UUID, xuid, client id, paths) are dropped at that point.
 */
final class JavaProcessRules {
    private JavaProcessRules() {}

    static boolean isJavaExecutable(String lowerName) {
        return lowerName.equals("java.exe") || lowerName.equals("javaw.exe");
    }


    static final String MINECRAFT_EVIDENCE = "evidence:minecraft-java;loader=";
    static final String OTHER_JAVA_EVIDENCE = "evidence:java-other";

    /**
     * Reduces a Java command line to what identification needs, right after it is read. The raw
     * text (with --accessToken, --uuid, --xuid, --clientId, paths) is never kept in the process
     * cache, inspections or diagnostics; "" still means "not readable yet, retry".
     */
    static String javaEvidence(String commandLine) {
        if (commandLine == null || commandLine.isBlank()) return "";
        if (commandLine.startsWith("evidence:")) return commandLine;
        return isMinecraftJavaCommandLine(commandLine) ? MINECRAFT_EVIDENCE + minecraftLoader(commandLine) : OTHER_JAVA_EVIDENCE;
    }


    /** Client entry points: vanilla, legacy LaunchWrapper (old Forge/OptiFine), Forge, NeoForge, Fabric, Quilt. */
    static final List<String> MINECRAFT_CLIENT_MAINS = List.of(
            "net.minecraft.client.main.main",
            "net.minecraft.launchwrapper.launch",
            "cpw.mods.bootstraplauncher.bootstraplauncher",
            "cpw.mods.modlauncher.launcher",
            "net.minecraftforge.bootstrap.forgebootstrap",
            "net.neoforged.fml.startup.client",
            "net.fabricmc.loader.impl.launch.knot.knotclient",
            "net.fabricmc.loader.launch.knot.knotclient",
            "org.quiltmc.loader.impl.launch.knot.knotclient");

    /** Java processes that mention Minecraft but are not the game client. */
    static final List<String> MINECRAFT_NON_CLIENT = List.of(
            "br.com.gameorbit", "br.com.gameshelf", "gameshelf-", "gameorbit-", "gameorbit.exe",
            "netbeans", "com.intellij", "jetbrains", "intellij", "org.eclipse.", "eclipse/plugins",
            "net.minecraft.server.main", "net.minecraft.bundler.main", "knotserver", "nogui",
            "--launchtarget forgeserver", "--launchtarget fmlserver", "--launchtarget neoforgeserver",
            "--launchtarget forge_server", "--launchtarget neoforge_server", "fabric-server-launch",
            "net.fabricmc.installer", "net.minecraftforge.installer", "net.neoforged.installer",
            "installer.jar", "org.quiltmc.installer");

    /**
     * Minecraft Java client from any launcher (official, Store/Xbox, CurseForge, Prism, ...),
     * any loader and any install folder or bundled runtime. Requires a client entry point plus
     * the game arguments every launcher passes; a Java process alone is never Minecraft.
     */
    static boolean isMinecraftJavaCommandLine(String commandLine) {
        if (commandLine == null || commandLine.isBlank()) return false;
        String lower = commandLine.replace('\\', '/').toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        for (String excluded : MINECRAFT_NON_CLIENT) if (lower.contains(excluded)) return false;
        boolean gameArgs = lower.contains("--version ") || lower.contains("--gamedir ") || lower.contains("--assetsdir ");
        if (!gameArgs) return false;
        for (String main : MINECRAFT_CLIENT_MAINS) if (lower.contains(main)) return true;
        // Unknown loader: require several independent game arguments together.
        int evidence = (lower.contains("--version ") ? 1 : 0) + (lower.contains("--gamedir ") ? 1 : 0)
                + (lower.contains("--assetsdir ") ? 1 : 0) + (lower.contains("--assetindex ") ? 1 : 0)
                + (lower.contains("--accesstoken ") ? 1 : 0);
        return evidence >= 3 && lower.contains("minecraft");
    }

    /**
     * Loader label for diagnostics. The command line itself (it carries --accessToken, --uuid,
     * --xuid, --clientId) stays in memory only and is never logged, shown or exported.
     */
    static String minecraftLoader(String commandLine) {
        if (commandLine != null && commandLine.startsWith(MINECRAFT_EVIDENCE)) return commandLine.substring(MINECRAFT_EVIDENCE.length());
        String lower = commandLine == null ? "" : commandLine.toLowerCase(Locale.ROOT);
        if (lower.contains("org.quiltmc.loader")) return "Quilt";
        if (lower.contains("net.fabricmc.loader")) return "Fabric";
        // Specific markers only: install paths such as "curseforge" must not imply a loader.
        if (lower.contains("net.neoforged") || lower.contains("--fml.neoforgeversion")) return "NeoForge";
        if (lower.contains("cpw.mods") || lower.contains("net.minecraftforge") || lower.contains("--fml.forgeversion")) return "Forge";
        if (lower.contains("optifine.optifinetweaker")) return "OptiFine";
        if (lower.contains("net.minecraft.launchwrapper")) return "LaunchWrapper";
        return "Vanilla";
    }
}
