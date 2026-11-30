package br.com.gameorbit;

import java.nio.file.Path;
import java.util.List;

/**
 * One game platform (Steam, Epic, Riot...) that can list the games installed on this computer.
 *
 * <p>Implementations only read local files, the registry and package lists; they never start games.
 * They report problems as warnings in the returned {@link PlatformScan}. An exception thrown from
 * {@link #scan} is handled in one place, {@link DetectionRunner}, which turns it into a warning and
 * marks the platform as not healthy (so games of that platform are not hidden as "uninstalled").
 */
interface PlatformDetector {
    /** Canonical platform name, as stored in the database ("Steam", "Epic Games"...). */
    String platform();

    /** Prefix used in scan warnings ("Epic: ..."). Kept identical to the Alpha 3 messages. */
    default String warningLabel() {
        return platform();
    }

    PlatformScan scan(Context context) throws Exception;

    /** Inputs shared by every detector. */
    record Context(List<Path> customDirs) {
        public Context {
            customDirs = customDirs == null ? List.of() : List.copyOf(customDirs);
        }
    }
}
