package br.com.gameorbit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

/** The installer's close request closes only the installation it names, and only while the installer waits. */
final class CloseRequestTest {
    @TempDir Path dir;

    private Path request(String content, Instant written) throws Exception {
        Path r = dir.resolve(InstanceGuard.CLOSE_FOR_UPDATE_REQUEST);
        Files.writeString(r, content);
        Files.setLastModifiedTime(r, FileTime.from(written));
        return r;
    }

    @Test
    void onlyARecentRequestForThisExecutableCloses() throws Exception {
        Instant now = Instant.now();
        String exe = dir.resolve("Programs/GameOrbit/GameOrbit.exe").toString();
        assertTrue(InstanceGuard.takeCloseRequest(request(exe + "\r\n", now), exe, now));
        assertTrue(InstanceGuard.takeCloseRequest(request("\uFEFF" + exe.toUpperCase(), now), exe, now), "Windows paths ignore case");
        assertTrue(InstanceGuard.takeCloseRequest(request(dir.resolve("Programs/GameOrbit/../GameOrbit/GameOrbit.exe").toString(), now), exe, now));
    }

    @Test
    void otherInstallationsEmptyInvalidAndStaleRequestsAreIgnoredAndRemoved() throws Exception {
        Instant now = Instant.now();
        String exe = dir.resolve("Programs/GameOrbit/GameOrbit.exe").toString();
        String[] ignored = { dir.resolve("Portable/GameOrbit/GameOrbit.exe").toString(), "", "   ", "\u0000:*?<>|" };
        for (String content : ignored) {
            Path r = request(content, now);
            assertFalse(InstanceGuard.takeCloseRequest(r, exe, now), "closed by: " + content);
            assertFalse(Files.exists(r), "left behind: " + content);
        }
        Path stale = request(exe, now.minus(InstanceGuard.CLOSE_REQUEST_MAX_AGE).minusSeconds(1));
        assertFalse(InstanceGuard.takeCloseRequest(stale, exe, now), "older than the installer's wait");
        assertFalse(Files.exists(stale));
    }

    @Test
    void aDevelopmentRunOrMissingRequestIsNeverClosed() throws Exception {
        Instant now = Instant.now();
        assertFalse(InstanceGuard.takeCloseRequest(dir.resolve("none"), "C:/x/GameOrbit.exe", now));
        assertFalse(InstanceGuard.takeCloseRequest(request("C:/x/GameOrbit.exe", now), null, now), "no jpackage launcher");
        assertFalse(InstanceGuard.takeCloseRequest(request("C:/x/GameOrbit.exe", now), " ", now));
    }
}
