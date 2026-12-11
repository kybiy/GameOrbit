package br.com.gameorbit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** The development build identifier (R1, R2, R3...) shown in the title and banner. */
class DevBuildTest {
    @TempDir Path dir;

    @Test
    void aDevelopmentPackageNamesItsBuild() throws Exception {
        Path f = dir.resolve(DevBuild.FILE);
        Files.writeString(f, "id=R3\ncommit=1a2b3c4\nbuilt=2026-12-10 20:15 UTC\n");
        assertEquals(Optional.of("R3 · 1a2b3c4 · 2026-12-10 20:15 UTC"), DevBuild.label(f));
    }

    @Test
    void releasesAndBrokenFilesShowNothing() throws Exception {
        assertEquals(Optional.empty(), DevBuild.label(dir.resolve("missing.properties")));
        Path empty = dir.resolve("empty.properties");
        Files.writeString(empty, "commit=x\n");
        assertEquals(Optional.empty(), DevBuild.label(empty), "no id: not a development package");
        Path huge = dir.resolve("huge.properties");
        Files.writeString(huge, "id=" + "x".repeat(200) + "\n");
        assertEquals(Optional.empty(), DevBuild.label(huge));
        assertEquals(Optional.empty(), DevBuild.label(), "a run from the IDE or tests has no jpackage launcher");
    }
}
