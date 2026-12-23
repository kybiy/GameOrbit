package br.com.gameorbit;

import br.com.gameorbit.service.update.ReleaseInfo;
import br.com.gameorbit.service.update.UpdateChannel;
import br.com.gameorbit.service.update.UpdateService;
import br.com.gameorbit.service.update.VersionComparator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

final class UpdateServiceTest {
    @TempDir Path dir;

    private static final String SAMPLE_RELEASES = """
            [
              {
                "tag_name": "v0.1.0-alpha.1",
                "name": "GameShelf v0.1.0 — Alpha 1",
                "prerelease": true,
                "draft": false,
                "published_at": "2026-11-26T13:34:11Z",
                "html_url": "https://github.com/kybiy/GameShelf/releases/tag/v0.1.0-alpha.1",
                "body": "Initial alpha",
                "assets": []
              },
              {
                "tag_name": "v0.1.0-alpha.2",
                "name": "GameOrbit v0.1.0 — Alpha 2",
                "prerelease": true,
                "draft": false,
                "published_at": "2026-11-28T10:00:00Z",
                "html_url": "https://github.com/kybiy/GameOrbit/releases/tag/v0.1.0-alpha.2",
                "body": "- Better detection",
                "assets": [
                  {
                    "name": "GameOrbit-0.1.0-alpha.2-win-x64.exe",
                    "size": 62000000,
                    "browser_download_url": "https://github.com/kybiy/GameOrbit/releases/download/v0.1.0-alpha.2/GameOrbit-0.1.0-alpha.2-win-x64.exe"
                  },
                  {
                    "name": "GameOrbit-0.1.0-alpha.2-portable-win-x64.zip",
                    "size": 60000000,
                    "browser_download_url": "https://github.com/kybiy/GameOrbit/releases/download/v0.1.0-alpha.2/GameOrbit-0.1.0-alpha.2-portable-win-x64.zip"
                  }
                ]
              },
              {
                "tag_name": "v0.2.0-beta.1",
                "name": "Draft Release",
                "prerelease": true,
                "draft": true,
                "published_at": "2026-11-28T10:00:00Z",
                "html_url": "https://github.com/kybiy/GameShelf/releases/tag/v0.2.0-beta.1",
                "body": "Draft should be ignored",
                "assets": []
              },
              {
                "tag_name": "v0.0.9",
                "name": "Old Stable",
                "prerelease": false,
                "draft": false,
                "published_at": "2026-10-01T10:00:00Z",
                "html_url": "https://github.com/kybiy/GameShelf/releases/tag/v0.0.9",
                "body": "Older release",
                "assets": []
              }
            ]
            """;

    @Test
    void comparesStableAlphaAndBetaVersionsCorrectly() {
        assertTrue(VersionComparator.compare("0.1.0-alpha.2", "0.1.0-alpha.1") > 0);
        assertTrue(VersionComparator.compare("0.1.0-alpha.10", "0.1.0-alpha.2") > 0);
        assertTrue(VersionComparator.compare("0.1.0-beta.1", "0.1.0-alpha.99") > 0);
        assertTrue(VersionComparator.compare("0.1.0-beta.2", "0.1.0-beta.1") > 0, "Beta 2 is offered to Beta 1 users");
        assertTrue(VersionComparator.compare("0.1.0", "0.1.0-beta.5") > 0);
        assertTrue(VersionComparator.compare("0.1.0", "0.0.9") > 0);
        assertEquals(0, VersionComparator.compare("v0.1.0-alpha.1", "0.1.0-alpha.1"));
        assertEquals(VersionComparator.Stage.ALPHA, VersionComparator.stage("0.1.0-alpha.1"));
        assertEquals(VersionComparator.Stage.BETA, VersionComparator.stage("0.1.0-beta.2"));
        assertEquals(VersionComparator.Stage.STABLE, VersionComparator.stage("0.1.0"));
    }

    @Test
    void selectsNewerReleaseByChannelAndIgnoresDraftsAndOlderVersions() {
        Clock fixed = Clock.fixed(Instant.parse("2026-11-27T12:00:00Z"), ZoneOffset.UTC);
        UpdateService service = new UpdateService("0.1.0-alpha.1",
                (url, etag) -> new UpdateService.TransportResponse(200, SAMPLE_RELEASES, "\"etag1\""), fixed);

        var experimental = service.check(UpdateChannel.EXPERIMENTAL, "", true);
        assertEquals(UpdateService.Status.UPDATE_AVAILABLE, experimental.status());
        ReleaseInfo info = experimental.update().orElseThrow();
        assertEquals("0.1.0-alpha.2", info.version());
        assertEquals("GameOrbit-0.1.0-alpha.2-win-x64.exe", info.preferredInstaller().orElseThrow().name());

        // Legacy GameShelf release URL compatibility
        String legacyPayload = """
                [{
                  "tag_name": "v0.1.0-alpha.2",
                  "name": "GameOrbit Alpha 2",
                  "prerelease": true,
                  "draft": false,
                  "html_url": "https://github.com/kybiy/GameShelf/releases/tag/v0.1.0-alpha.2",
                  "assets": [{
                    "name": "GameOrbit-0.1.0-alpha.2-portable-win-x64.zip",
                    "size": 1000,
                    "browser_download_url": "https://github.com/kybiy/GameShelf/releases/download/v0.1.0-alpha.2/GameOrbit-0.1.0-alpha.2-portable-win-x64.zip"
                  }]
                }]
                """;
        UpdateService legacyCompat = new UpdateService("0.1.0-alpha.1",
                (url, etag) -> new UpdateService.TransportResponse(200, legacyPayload, ""), fixed);
        assertEquals(UpdateService.Status.UPDATE_AVAILABLE, legacyCompat.check(UpdateChannel.EXPERIMENTAL, "", true).status());

        // Stable channel skips alpha.2 and does not treat old v0.0.9 as an update
        var stable = service.check(UpdateChannel.STABLE, "", true);
        assertEquals(UpdateService.Status.UP_TO_DATE, stable.status());
        assertTrue(stable.update().isEmpty());
    }

    @Test
    void beta2IsOfferedBeta3OnTheExperimentalChannelOnly() {
        assertTrue(VersionComparator.compare("0.1.0-beta.3", "0.1.0-beta.2") > 0);
        String payload = """
                [{
                  "tag_name": "v0.1.0-beta.3",
                  "name": "GameOrbit v0.1.0-beta.3",
                  "prerelease": true,
                  "draft": false,
                  "html_url": "https://github.com/kybiy/GameOrbit/releases/tag/v0.1.0-beta.3",
                  "assets": [
                    {"name": "GameOrbit-0.1.0-beta.3-win-x64.exe", "size": 1000,
                     "browser_download_url": "https://github.com/kybiy/GameOrbit/releases/download/v0.1.0-beta.3/GameOrbit-0.1.0-beta.3-win-x64.exe"},
                    {"name": "GameOrbit-0.1.0-beta.3-portable-win-x64.zip", "size": 1000,
                     "browser_download_url": "https://github.com/kybiy/GameOrbit/releases/download/v0.1.0-beta.3/GameOrbit-0.1.0-beta.3-portable-win-x64.zip"},
                    {"name": "SHA256SUMS.txt", "size": 200,
                     "browser_download_url": "https://github.com/kybiy/GameOrbit/releases/download/v0.1.0-beta.3/SHA256SUMS.txt"}
                  ]
                }, {
                  "tag_name": "v0.1.0-beta.2",
                  "name": "GameOrbit v0.1.0-beta.2",
                  "prerelease": true,
                  "draft": false,
                  "html_url": "https://github.com/kybiy/GameOrbit/releases/tag/v0.1.0-beta.2",
                  "assets": []
                }]
                """;
        Clock fixed = Clock.fixed(Instant.parse("2026-12-05T12:00:00Z"), ZoneOffset.UTC);
        UpdateService beta2 = new UpdateService("0.1.0-beta.2", (url, etag) -> new UpdateService.TransportResponse(200, payload, ""), fixed);
        var experimental = beta2.check(UpdateChannel.EXPERIMENTAL, "", true);
        assertEquals(UpdateService.Status.UPDATE_AVAILABLE, experimental.status());
        assertEquals("0.1.0-beta.3", experimental.update().orElseThrow().version());
        assertEquals("GameOrbit-0.1.0-beta.3-win-x64.exe", experimental.update().orElseThrow().preferredInstaller().orElseThrow().name());
        assertEquals(UpdateService.Status.UP_TO_DATE, beta2.check(UpdateChannel.STABLE, "", true).status(), "a pre-release is never offered on stable");
        UpdateService beta3 = new UpdateService("0.1.0-beta.3", (url, etag) -> new UpdateService.TransportResponse(200, payload, ""), fixed);
        assertEquals(UpdateService.Status.UP_TO_DATE, beta3.check(UpdateChannel.EXPERIMENTAL, "", true).status());
    }

    @Test
    void beta4IsOfferedBeta5OnTheExperimentalChannelOnly() {
        assertTrue(VersionComparator.compare("0.1.0-beta.5", "0.1.0-beta.4") > 0);
        String base = "https://github.com/kybiy/GameOrbit/releases/download/v0.1.0-beta.5/";
        String payload = """
                [{
                  "tag_name": "v0.1.0-beta.5",
                  "name": "GameOrbit v0.1.0-beta.5",
                  "prerelease": true,
                  "draft": false,
                  "html_url": "https://github.com/kybiy/GameOrbit/releases/tag/v0.1.0-beta.5",
                  "assets": [
                    {"name": "GameOrbit-0.1.0-beta.5-win-x64.exe", "size": 1000, "browser_download_url": "%1$sGameOrbit-0.1.0-beta.5-win-x64.exe"},
                    {"name": "GameOrbit-0.1.0-beta.5-portable-win-x64.zip", "size": 1000, "browser_download_url": "%1$sGameOrbit-0.1.0-beta.5-portable-win-x64.zip"},
                    {"name": "SHA256SUMS.txt", "size": 200, "browser_download_url": "%1$sSHA256SUMS.txt"}
                  ]
                }, {
                  "tag_name": "v0.1.0-beta.4",
                  "name": "GameOrbit v0.1.0-beta.4",
                  "prerelease": true,
                  "draft": false,
                  "html_url": "https://github.com/kybiy/GameOrbit/releases/tag/v0.1.0-beta.4",
                  "assets": []
                }]
                """.formatted(base);
        Clock fixed = Clock.fixed(Instant.parse("2026-12-08T12:00:00Z"), ZoneOffset.UTC);
        UpdateService beta3 = new UpdateService("0.1.0-beta.4", (url, etag) -> new UpdateService.TransportResponse(200, payload, ""), fixed);
        var experimental = beta3.check(UpdateChannel.EXPERIMENTAL, "", true);
        assertEquals(UpdateService.Status.UPDATE_AVAILABLE, experimental.status());
        assertEquals("0.1.0-beta.5", experimental.update().orElseThrow().version());
        var installer = experimental.update().orElseThrow().preferredInstaller().orElseThrow();
        assertEquals("GameOrbit-0.1.0-beta.5-win-x64.exe", installer.name());
        assertEquals(UpdateService.Status.UP_TO_DATE, beta3.check(UpdateChannel.STABLE, "", true).status(), "a pre-release is never offered on stable");
        UpdateService beta4 = new UpdateService("0.1.0-beta.5", (url, etag) -> new UpdateService.TransportResponse(200, payload, ""), fixed);
        assertEquals(UpdateService.Status.UP_TO_DATE, beta4.check(UpdateChannel.EXPERIMENTAL, "", true).status());
        assertEquals(UpdateService.Status.UP_TO_DATE, beta4.check(UpdateChannel.STABLE, "", true).status());
    }

    @Test
    void beta5IsOfferedBeta6OnTheExperimentalChannelOnlyAndBeta6IsCurrent() {
        String current = br.com.gameorbit.service.update.AppVersion.CURRENT;
        assertEquals("0.1.0-beta.6", current);
        assertTrue(VersionComparator.compare("0.1.0-beta.6", "0.1.0-beta.5") > 0);
        String base = "https://github.com/kybiy/GameOrbit/releases/download/v0.1.0-beta.6/";
        String payload = """
                [{
                  "tag_name": "v0.1.0-beta.6",
                  "name": "GameOrbit v0.1.0-beta.6",
                  "prerelease": true,
                  "draft": false,
                  "html_url": "https://github.com/kybiy/GameOrbit/releases/tag/v0.1.0-beta.6",
                  "assets": [
                    {"name": "GameOrbit-0.1.0-beta.6-win-x64.exe", "size": 1000, "browser_download_url": "%1$sGameOrbit-0.1.0-beta.6-win-x64.exe"},
                    {"name": "GameOrbit-0.1.0-beta.6-portable-win-x64.zip", "size": 1000, "browser_download_url": "%1$sGameOrbit-0.1.0-beta.6-portable-win-x64.zip"},
                    {"name": "SHA256SUMS.txt", "size": 200, "browser_download_url": "%1$sSHA256SUMS.txt"}
                  ]
                }, {
                  "tag_name": "v0.1.0-beta.5",
                  "name": "GameOrbit v0.1.0-beta.5",
                  "prerelease": true,
                  "draft": false,
                  "html_url": "https://github.com/kybiy/GameOrbit/releases/tag/v0.1.0-beta.5",
                  "assets": []
                }]
                """.formatted(base);
        Clock fixed = Clock.fixed(Instant.parse("2026-12-23T12:00:00Z"), ZoneOffset.UTC);
        UpdateService beta5 = new UpdateService("0.1.0-beta.5", (url, etag) -> new UpdateService.TransportResponse(200, payload, ""), fixed);
        var experimental = beta5.check(UpdateChannel.EXPERIMENTAL, "", true);
        assertEquals(UpdateService.Status.UPDATE_AVAILABLE, experimental.status());
        assertEquals("0.1.0-beta.6", experimental.update().orElseThrow().version());
        assertEquals("GameOrbit-0.1.0-beta.6-win-x64.exe", experimental.update().orElseThrow().preferredInstaller().orElseThrow().name());
        assertEquals(UpdateService.Status.UP_TO_DATE, beta5.check(UpdateChannel.STABLE, "", true).status(), "a pre-release is never offered on stable");
        UpdateService beta6 = new UpdateService(current, (url, etag) -> new UpdateService.TransportResponse(200, payload, ""), fixed);
        assertEquals(UpdateService.Status.UP_TO_DATE, beta6.check(UpdateChannel.EXPERIMENTAL, "", true).status());
        assertEquals(UpdateService.Status.UP_TO_DATE, beta6.check(UpdateChannel.STABLE, "", true).status());
    }

    /** release.yml refuses a tag when these differ; this finds it before the tag exists. */
    @Test
    void pomAndAppVersionAgree() throws Exception {
        String pom = java.nio.file.Files.readString(Path.of("pom.xml"));
        var version = java.util.regex.Pattern.compile("<artifactId>gameorbit</artifactId>\\s*<version>([^<]+)</version>").matcher(pom);
        assertTrue(version.find(), "project version in pom.xml");
        assertEquals(version.group(1).strip(), br.com.gameorbit.service.update.AppVersion.CURRENT);
    }

    @Test
    void respectsIgnoredVersionOnAutoCheckAndPersistsPreferences() throws Exception {
        Clock fixed = Clock.fixed(Instant.parse("2026-11-27T12:00:00Z"), ZoneOffset.UTC);
        UpdateService service = new UpdateService("0.1.0-alpha.1",
                (url, etag) -> new UpdateService.TransportResponse(200, SAMPLE_RELEASES, ""), fixed);

        assertEquals(UpdateService.Status.UP_TO_DATE,
                service.check(UpdateChannel.EXPERIMENTAL, "0.1.0-alpha.2", false).status());
        assertEquals(UpdateService.Status.UPDATE_AVAILABLE,
                service.check(UpdateChannel.EXPERIMENTAL, "0.1.0-alpha.2", true).status());

        Path legacy = dir.resolve("library.properties");
        Library lib = new Library(legacy);
        lib.settingValue("update.channel", UpdateChannel.STABLE.code());
        lib.settingValue("update.auto", "false");
        lib.settingValue("update.ignored", "0.1.0-alpha.2");
        lib.save();

        Library reopened = new Library(legacy);
        assertEquals(UpdateChannel.STABLE, UpdateChannel.fromCode(reopened.setting("update.channel", ""), "0.1.0-alpha.1"));
        assertEquals("false", reopened.setting("update.auto", "true"));
        assertEquals("0.1.0-alpha.2", reopened.setting("update.ignored", ""));
    }

    @Test
    void handlesConnectionFailuresRateLimitsAndMalformedPayloadsGracefully() {
        Clock fixed = Clock.fixed(Instant.parse("2026-11-27T12:00:00Z"), ZoneOffset.UTC);

        UpdateService offline = new UpdateService("0.1.0-alpha.1", (url, etag) -> {
            throw new IOException("Timed out");
        }, fixed);
        assertEquals(UpdateService.Status.OFFLINE_OR_ERROR, offline.check(UpdateChannel.EXPERIMENTAL, "", true).status());

        UpdateService rateLimited = new UpdateService("0.1.0-alpha.1",
                (url, etag) -> new UpdateService.TransportResponse(403, "rate limit exceeded", ""), fixed);
        assertEquals(UpdateService.Status.RATE_LIMITED, rateLimited.check(UpdateChannel.EXPERIMENTAL, "", true).status());

        UpdateService invalidJson = new UpdateService("0.1.0-alpha.1",
                (url, etag) -> new UpdateService.TransportResponse(200, "{not-an-array", ""), fixed);
        assertEquals(UpdateService.Status.OFFLINE_OR_ERROR, invalidJson.check(UpdateChannel.EXPERIMENTAL, "", true).status());
    }

    @Test
    void rejectsUnofficialDownloadOrHtmlUrls() {
        String spoofed = """
                [
                  {
                    "tag_name": "v9.9.9",
                    "name": "Fake",
                    "prerelease": false,
                    "draft": false,
                    "html_url": "https://evil.example.com/release",
                    "assets": [
                      {
                        "name": "GameShelf.exe",
                        "size": 123,
                        "browser_download_url": "https://evil.example.com/GameShelf.exe"
                      }
                    ]
                  }
                ]
                """;
        Clock fixed = Clock.fixed(Instant.parse("2026-11-27T12:00:00Z"), ZoneOffset.UTC);
        UpdateService service = new UpdateService("0.1.0-alpha.1",
                (url, etag) -> new UpdateService.TransportResponse(200, spoofed, ""), fixed);
        assertEquals(UpdateService.Status.UP_TO_DATE, service.check(UpdateChannel.EXPERIMENTAL, "", true).status());
    }
}
