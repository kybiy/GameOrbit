package br.com.gameorbit;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Shared rule for executables that are never the game itself (crash handlers, installers,
 * updaters, anti-cheat services, mod tools...). Used by detection (choosing a game executable)
 * and by playtime (folder fallback). Terms are specific on purpose: a bare "crash" or "setup"
 * substring would hide legitimate games such as CrashBandicootNSaneTrilogy.exe.
 *
 * <p>An executable confirmed by a manifest or by the user is always accepted, even if it matches
 * this rule: the rule only filters the folder fallback.
 */
public final class ExecutableRules {
    private ExecutableRules() {}

    private static final Pattern HELPER = Pattern.compile(String.join("|",
            "crash(?:handler|pad|report|sender|dump|upload|_|-)", "bugsplat", "bugreport", "errorreport",
            "unins\\d*\\.exe$", "uninstall", "(?:^|[_\\-. ])setup(?:[_\\-. \\d]|$)", "installer", "redist", "prereq", "dxsetup", "dotnetfx",
            "launcher", "bootstrap", "updater", "(?:^|[_\\-. ])update\\.exe$", "patcher",
            "anticheat", "anti-cheat", "easyanticheat", "battleye", "beservice", "eac_",
            "cefsubprocess", "cefprocess", "webhelper", "overlay",
            "modmanager", "mod_manager", "modtool", "modkit", "creationkit", "redmod", "benchmark", "configtool",
            "(?:^|[_\\-. ])config\\.exe$", "(?:^|[_\\-. ])settings\\.exe$"));

    /** @param fileName executable file name (any case) */
    public static boolean isHelper(String fileName) {
        return fileName != null && HELPER.matcher(fileName.toLowerCase(Locale.ROOT)).find();
    }
}
