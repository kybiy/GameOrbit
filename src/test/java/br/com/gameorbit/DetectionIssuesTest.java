package br.com.gameorbit;

import br.com.gameorbit.service.diagnostics.AppLogger;
import br.com.gameorbit.service.diagnostics.DiagnosticsService;
import br.com.gameorbit.service.diagnostics.PlatformDiagnostics;
import br.com.gameorbit.service.diagnostics.PlatformDiagnostics.Health;
import br.com.gameorbit.service.diagnostics.PlatformDiagnostics.PlatformReport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Stage 4: failures swallowed during detection are recorded once, sanitized and shown per platform. */
class DetectionIssuesTest {
    @BeforeEach @AfterEach
    void reset() { DetectionIssues.clearForTests(); }

    @Test
    void repeatedFailureIsCountedNotDuplicatedAndLoggedOnce(@TempDir Path dir) {
        AppLogger logger = new AppLogger(dir);
        for (int i = 0; i < 5; i++) DetectionIssues.record("Steam", "Registry read", new IOException("access denied"));
        DiagnosticsService.logNewDetectionIssues(logger);
        DetectionIssues.record("Steam", "Registry read", new IOException("access denied"));
        DiagnosticsService.logNewDetectionIssues(logger);

        List<DetectionIssues.Issue> all = DetectionIssues.snapshot();
        assertEquals(1, all.size());
        assertEquals(6, all.getFirst().count());
        assertTrue(DetectionIssues.describe(all.getFirst()).endsWith("(6x)"));
        long logged = logger.entries().stream().filter(e -> e.message().contains("Detection issue")).count();
        assertEquals(1, logged, "a repeated failure must not flood the log");
    }

    @Test
    void reasonsAreSanitizedAndBounded() {
        String home = System.getProperty("user.home");
        DetectionIssues.record("Xbox", "MicrosoftGame.Config",
                new IOException(home + "\\secret\\file token=abc123 " + "x".repeat(1000)));
        String reason = DetectionIssues.snapshot().getFirst().reason();
        assertFalse(reason.contains(home), reason);
        assertFalse(reason.contains("abc123"), reason);
        assertTrue(reason.length() <= 301, "reason is truncated");
    }

    @Test
    void memoryIsBounded() {
        for (int i = 0; i < DetectionIssues.MAX_ISSUES + 20; i++) DetectionIssues.record("Local", "op", "reason " + i);
        assertEquals(DetectionIssues.MAX_ISSUES, DetectionIssues.snapshot().size());
        assertTrue(DetectionIssues.drainNew().size() <= DetectionIssues.MAX_ISSUES);
    }

    @Test
    void registryKeysAreAttributedToTheirPlatform() {
        assertEquals("Steam", DetectionIssues.platformForRegistryKey("HKCU\\Software\\Valve\\Steam"));
        assertEquals("Loading Bay", DetectionIssues.platformForRegistryKey("HKCU\\Software\\LoadingBay\\LoadingBayInstaller\\game"));
        assertEquals("Local", DetectionIssues.platformForRegistryKey("HKLM\\SOFTWARE\\Other"));
    }

    @Test
    void issuesAppearInTheMatchingPlatformReport() {
        DetectionIssues.record("Steam", "Registry read", "boom");
        DetectionIssues.record("Unknown", "Executable search", "denied");
        List<PlatformReport> merged = PlatformDiagnostics.withDetectionIssues(
                List.of(report("Steam", Health.SUCCESS), report("Local", Health.INACTIVE), report("Xbox", Health.SUCCESS)),
                DetectionIssues.snapshot());

        PlatformReport steam = merged.get(0), local = merged.get(1), xbox = merged.get(2);
        assertEquals(Health.WARNING, steam.health());
        assertTrue(steam.warnings().stream().anyMatch(w -> w.startsWith("Registry read: boom")));
        assertEquals(Health.INACTIVE, local.health(), "inactive stays inactive");
        assertTrue(local.warnings().stream().anyMatch(w -> w.startsWith("[Unknown] Executable search")));
        assertSame(Health.SUCCESS, xbox.health());
        assertTrue(xbox.warnings().isEmpty());
    }

    private static PlatformReport report(String name, Health h) {
        return new PlatformReport(name, h, PlatformDiagnostics.DetectorKind.IMPLEMENTED, true, true,
                List.of(), List.of(), List.of(), 0, Instant.now(), 0, List.of(), List.of(),
                null, null, null, null, null);
    }
}
