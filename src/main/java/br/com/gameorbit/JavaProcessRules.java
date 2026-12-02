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

    /**
     * Java processes that mention Minecraft but are not the game client. Matched only against what
     * is semantically meaningful, never against folder names: the main class (or a class name passed
     * as an argument, as wrappers do), the jar given to {@code -jar}, and server-only arguments.
     * A client whose install, Java runtime or instance folder contains "netbeans", "intellij",
     * "installer.jar" or "gameorbit-" is still a client.
     */
    static final List<String> MINECRAFT_NON_CLIENT = List.of(
            // main-class prefixes: GameOrbit itself, IDEs, dedicated servers, installers
            "br.com.gameorbit.", "br.com.gameshelf.", "org.netbeans.", "com.intellij.", "org.jetbrains.", "org.eclipse.",
            "net.minecraft.server.main", "net.minecraft.bundler.main",
            "net.fabricmc.loader.impl.launch.knot.knotserver", "net.fabricmc.loader.launch.knot.knotserver",
            "org.quiltmc.loader.impl.launch.knot.knotserver",
            "net.fabricmc.installer.", "net.minecraftforge.installer.", "net.neoforged.installer.", "org.quiltmc.installer.");

    /** Jar names given to {@code -jar} that are never the client (file name only, not the folder). */
    private static final java.util.regex.Pattern NON_CLIENT_JAR = java.util.regex.Pattern.compile(
            "(?:.*[-_.])?installer(?:[-_.].*)?\\.jar|fabric-server-launch\\.jar|(?:minecraft_)?server(?:[-_.].*)?\\.jar"
                    + "|(?:gameorbit|gameshelf)-.*\\.jar");

    /** {@code --launchTarget} values of Forge/NeoForge dedicated servers. */
    private static final Set<String> SERVER_LAUNCH_TARGETS = Set.of(
            "forgeserver", "fmlserver", "neoforgeserver", "forge_server", "neoforge_server", "forgeserveruserdev");

    /** JVM options whose value is the next token (so that value is never taken as the main class). */
    private static final Set<String> OPTIONS_WITH_VALUE = Set.of(
            "-cp", "-classpath", "--class-path", "-p", "--module-path", "--upgrade-module-path", "--add-modules",
            "--add-opens", "--add-exports", "--add-reads", "--patch-module", "--limit-modules", "--enable-native-access");

    /** Main class (or {@code -jar} file name) and every token, lower case, quotes removed. */
    record JavaCommand(String main, boolean jar, List<String> tokens) {}

    /**
     * Splits a Windows command line into tokens (double quotes group, as CreateProcess does) and
     * finds the main class after the JVM options. Used inside {@link #javaEvidence} only; the
     * tokens are not kept.
     */
    static JavaCommand parse(String commandLine) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false, any = false;
        for (char c : commandLine.replace('\\', '/').toLowerCase(Locale.ROOT).toCharArray()) {
            if (c == '"') { quoted = !quoted; any = true; }
            else if (Character.isWhitespace(c) && !quoted) {
                if (any) tokens.add(current.toString());
                current.setLength(0);
                any = false;
            } else { current.append(c); any = true; }
        }
        if (any) tokens.add(current.toString());
        int i = 0;
        if (!tokens.isEmpty() && tokens.get(0).matches("(?:.*/)?javaw?(?:\\.exe)?")) i = 1; // the executable
        while (i < tokens.size()) {
            String t = tokens.get(i);
            if (t.equals("-jar") && i + 1 < tokens.size()) return new JavaCommand(leaf(tokens.get(i + 1)), true, tokens);
            if ((t.equals("-m") || t.equals("--module")) && i + 1 < tokens.size()) return new JavaCommand(moduleMain(tokens.get(i + 1)), false, tokens);
            if (t.startsWith("--module=")) return new JavaCommand(moduleMain(t.substring(9)), false, tokens);
            if (OPTIONS_WITH_VALUE.contains(t)) { i += 2; continue; }
            if (t.startsWith("-") || t.startsWith("@")) { i++; continue; } // -D, -X, -XX:, -javaagent:, @argfiles
            return new JavaCommand(t, false, tokens);
        }
        return new JavaCommand("", false, tokens);
    }

    private static String leaf(String path) { return path.substring(path.lastIndexOf('/') + 1); }
    private static String moduleMain(String module) { return module.substring(module.indexOf('/') + 1); }

    /** A bare class name token (not an option, path or value with separators). */
    private static boolean isClassName(String token) {
        return token.indexOf('.') > 0 && token.matches("[a-z_$][a-z0-9_$]*(?:\\.[a-z_$][a-z0-9_$]*)+");
    }

    private static boolean nonClientClass(String className) {
        for (String excluded : MINECRAFT_NON_CLIENT) if (className.startsWith(excluded)) return true;
        return false;
    }

    /**
     * Minecraft Java client from any launcher (official, Store/Xbox, CurseForge, Prism, ...),
     * any loader and any install folder or bundled runtime. Requires a client entry point plus
     * the game arguments every launcher passes; a Java process alone is never Minecraft.
     */
    static boolean isMinecraftJavaCommandLine(String commandLine) {
        if (commandLine == null || commandLine.isBlank()) return false;
        JavaCommand cmd = parse(commandLine);
        List<String> tokens = cmd.tokens();
        if (cmd.jar() ? NON_CLIENT_JAR.matcher(cmd.main()).matches() : nonClientClass(cmd.main())) return false;
        boolean clientMain = MINECRAFT_CLIENT_MAINS.contains(cmd.main());
        for (int i = 0; i < tokens.size(); i++) {
            String t = tokens.get(i);
            if (t.equals("nogui")) return false;                                   // dedicated server argument
            if (t.equals("--launchtarget") && i + 1 < tokens.size() && SERVER_LAUNCH_TARGETS.contains(tokens.get(i + 1))) return false;
            String value = t.substring(t.indexOf('=') + 1);                        // "--mainClass=x" or "-Dx=y" -> value
            if (isClassName(value) && !value.endsWith(".jar")) {
                if (nonClientClass(value)) return false;                           // wrapper starting a server/installer/IDE
                if (MINECRAFT_CLIENT_MAINS.contains(value)) clientMain = true;     // wrapper starting the client
            }
        }
        boolean version = tokens.contains("--version"), gameDir = tokens.contains("--gamedir"), assets = tokens.contains("--assetsdir");
        if (!version && !gameDir && !assets) return false;
        if (clientMain) return true;
        // Unknown loader: require several independent game arguments together.
        int evidence = (version ? 1 : 0) + (gameDir ? 1 : 0) + (assets ? 1 : 0)
                + (tokens.contains("--assetindex") ? 1 : 0) + (tokens.contains("--accesstoken") ? 1 : 0);
        return evidence >= 3 && commandLine.toLowerCase(Locale.ROOT).contains("minecraft");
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
