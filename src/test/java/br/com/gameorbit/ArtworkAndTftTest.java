package br.com.gameorbit;

import br.com.gameorbit.service.diagnostics.AppLogger;
import br.com.gameorbit.service.diagnostics.DiagnosticReport;
import br.com.gameorbit.service.diagnostics.DiagnosticsService;
import br.com.gameorbit.service.i18n.LanguagePreference;
import br.com.gameorbit.service.i18n.LocalizationService;
import br.com.gameorbit.ui.Artwork;
import br.com.gameorbit.ui.TitleNormalizer;
import com.sun.jna.Platform;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

final class ArtworkAndTftTest {
    @TempDir Path dir;

    @AfterEach
    void resetNetworkPolicy() {
        NetworkPolicy.offline(false);
    }

    private static byte[] validPng(int w, int h) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    @Test
    void titleNormalizationAliasesAndSpinoffRejection() {
        assertEquals("peak", TitleNormalizer.normalize("PEAK®™"));
        assertEquals("minecraft java edition", TitleNormalizer.normalize("Minecraft: Java Edition"));

        List<String> twoXkoQueries = TitleNormalizer.searchQueries("riot:lion", "2XKO");
        assertTrue(twoXkoQueries.contains("2XKO"));
        assertTrue(twoXkoQueries.contains("Project L"));

        List<String> demoQueries = TitleNormalizer.searchQueries("steam:5208630", "Fart Together Demo");
        assertTrue(demoQueries.contains("Fart Together Demo"));
        assertTrue(demoQueries.contains("Fart Together"));

        assertTrue(TitleNormalizer.isAcceptableMatch("2XKO", "Project L"));
        assertTrue(TitleNormalizer.isAcceptableMatch("Fart Together Demo", "Fart Together"));
        assertTrue(TitleNormalizer.isAcceptableMatch("Grand Theft Auto V Enhanced", "Grand Theft Auto V"));
        assertTrue(TitleNormalizer.scoreMatch("Grand Theft Auto V Enhanced", "Grand Theft Auto V Enhanced")
                > TitleNormalizer.scoreMatch("Grand Theft Auto V Enhanced", "Grand Theft Auto V"));

        assertFalse(TitleNormalizer.isAcceptableMatch("Minecraft: Java Edition", "Minecraft Dungeons"));
        assertFalse(TitleNormalizer.isAcceptableMatch("Minecraft: Java Edition", "Minecraft Legends"));
        assertFalse(TitleNormalizer.isAcceptableMatch("Marvel Rivals", "Marvel Rivals - High-Resolution Pack"));
        assertFalse(TitleNormalizer.isAcceptableMatch("Marvel Rivals", "Marvel Rivals – Enabling In-Game Performance (Experimental)"));
    }

    @Test
    void multiSourceResolutionSteamLocalCacheAndCustomPreservation() throws Exception {
        byte[] png = validPng(200, 300);
        Path steamRoot = Files.createDirectories(dir.resolve("Steam"));
        Path hashedDir = Files.createDirectories(steamRoot.resolve("appcache/librarycache/3527290/abc123"));
        Files.write(hashedDir.resolve("library_600x900.jpg"), png);

        Artwork art = new Artwork(dir.resolve("cacheRoot"), url -> new Artwork.HttpPayload(404, "text/plain", new byte[0]));
        try {
            art.setSteamRootsSupplier(() -> List.of(steamRoot));
            Game peak = new Game("steam:3527290", "PEAK", "Steam", "", "", "", true, "", 0, false);

            NetworkPolicy.offline(true);
            assertNotNull(art.resolveNow(peak, Artwork.Kind.COVER, ""));
            var firstRec = art.diagnosticRecords().stream()
                    .filter(r -> r.gameId().equals("steam:3527290")).findFirst().orElseThrow();
            assertEquals("HIT_LOCAL", firstRec.result());
            assertTrue(art.hasCachedOrCustom(peak, Artwork.Kind.COVER, ""));

            // Second lookup hits persistent disk cache even with steamRoot removed
            art.setSteamRootsSupplier(List::of);
            assertNotNull(art.resolveNow(peak, Artwork.Kind.COVER, ""));
            var cachedRec = art.diagnosticRecords().stream()
                    .filter(r -> r.gameId().equals("steam:3527290")).findFirst().orElseThrow();
            assertEquals("HIT_CACHE", cachedRec.result());
            assertTrue(cachedRec.cacheUsed());

            // Custom file always takes precedence and is preserved
            Path customFile = dir.resolve("custom-cover.png");
            Files.write(customFile, png);
            assertNotNull(art.resolveNow(peak, Artwork.Kind.COVER, customFile.toString()));
            var customRec = art.diagnosticRecords().stream()
                    .filter(r -> r.gameId().equals("steam:3527290")).findFirst().orElseThrow();
            assertEquals("HIT_CUSTOM", customRec.result());
        } finally {
            art.close();
        }
    }

    @Test
    void crossPlatformSteamStoreAndFailureRetryWithoutMissingKeyBreakage() throws Exception {
        byte[] png = validPng(200, 300);
        AtomicInteger transientCalls = new AtomicInteger();

        Artwork art = new Artwork(dir.resolve("cacheNet"), url -> {
            if (url.contains("storesearch")) {
                String json = "{\"total\":1,\"items\":[{\"id\":2767030,\"name\":\"Marvel Rivals\"}]}";
                return new Artwork.HttpPayload(200, "application/json", json.getBytes(StandardCharsets.UTF_8));
            }
            if (url.contains("/2767030/library_600x900.jpg")) {
                // Succeed on retry (attempt 2 after 503) or after clearMissesFor
                if (transientCalls.incrementAndGet() <= 2) {
                    return new Artwork.HttpPayload(503, "text/plain", new byte[0]);
                }
                return new Artwork.HttpPayload(200, "image/png", png);
            }
            if (url.contains("appdetails?appids=2767030")) {
                return new Artwork.HttpPayload(404, "application/json", new byte[0]);
            }
            return new Artwork.HttpPayload(404, "text/plain", new byte[0]);
        });

        try {
            Game rivals = new Game("loadingbay:31", "Marvel Rivals", "Loading Bay", "", "", "", true, "", 0, false);

            // Offline mode skips network cleanly
            NetworkPolicy.offline(true);
            assertNull(art.resolveNow(rivals, Artwork.Kind.COVER, ""));
            assertEquals("Offline mode enabled", art.diagnosticRecords().getFirst().reason());

            // Online without SteamGridDB key still attempts Steam Store; transient 503 fails first pass
            NetworkPolicy.offline(false);
            assertNull(art.resolveNow(rivals, Artwork.Kind.COVER, ""));
            var failRec = art.diagnosticRecords().getFirst();
            assertEquals("GENERIC_FALLBACK", failRec.result());
            assertTrue(failRec.reason().contains("SteamGridDB key not configured"));

            // Clear misses selectively and retry: recovers Marvel Rivals via cross-platform Steam Store lookup
            art.clearMissesFor(List.of(rivals.id()));
            assertNotNull(art.resolveNow(rivals, Artwork.Kind.COVER, ""));
            var hitRec = art.diagnosticRecords().getFirst();
            assertEquals("HIT_STEAM_STORE", hitRec.result());
            assertEquals("steam:2767030", hitRec.identifier());
        } finally {
            art.close();
        }
    }

    @Test
    void detectsAndLaunchesTftWithoutDuplicatingLolPlaytime() throws Exception {
        Path riotProgramData = Files.createDirectories(dir.resolve("ProgramData/Riot Games"));
        Path lolDir = Files.createDirectories(dir.resolve("D_Drive/Riot Games/League of Legends"));
        Path lolExe = Files.createDirectories(lolDir.resolve("Game")).resolve("League of Legends.exe");
        Files.createFile(lolExe);
        Path clientExe = Files.createDirectories(dir.resolve("D_Drive/Riot Games/Riot Client")).resolve("RiotClientServices.exe");
        Files.createFile(clientExe);

        // 1. Metadata with ONLY League of Legends -> must NOT register TFT
        Path lolMeta = Files.createDirectories(riotProgramData.resolve("Metadata/league_of_legends.live"));
        Files.createFile(lolMeta.resolve("league_of_legends.live.ok"));
        Files.writeString(lolMeta.resolve("league_of_legends.live.product_settings.yaml"),
                "product_install_full_path: \"" + lolDir.toString().replace('\\', '/') + "\"\nshortcut_name: \"League of Legends.lnk\"\n");

        List<Game> onlyLol = RiotDetector.riot(riotProgramData, new File[0], List.of(), null);
        assertEquals(1, onlyLol.size());
        assertEquals("riot:league_of_legends", onlyLol.getFirst().id());

        // 2. Add official TFT metadata pointing to LoL via product_dependency (non-existent standalone folder)
        Path tftMeta = Files.createDirectories(riotProgramData.resolve("Metadata/teamfighttactics.live"));
        Files.createFile(tftMeta.resolve("teamfighttactics.live.ok"));
        Files.writeString(tftMeta.resolve("teamfighttactics.live.product_settings.yaml"),
                "product_dependency: \"league_of_legends.live\"\n"
                        + "product_install_full_path: \"" + dir.resolve("D_Drive/Riot Games/Teamfight Tactics/Live").toString().replace('\\', '/') + "\"\n"
                        + "shortcut_name: \"Teamfight Tactics.lnk\"\n");

        List<Game> withTft = RiotDetector.riot(riotProgramData, new File[0], List.of(), null);
        assertEquals(2, withTft.size());
        Game tft = withTft.stream().filter(g -> g.id().equals("riot:teamfighttactics")).findFirst().orElseThrow();
        assertEquals("Teamfight Tactics", tft.name());
        assertEquals("Riot Games", tft.platform());
        assertEquals(lolExe, Path.of(tft.executable()));

        // 3. Official launch plan matches Desktop shortcut arguments
        Launcher.LaunchPlan plan = Launcher.plan(tft, "", "", new LocalizationService(LanguagePreference.EN_US));
        assertEquals(Launcher.LaunchKind.LOCAL_EXECUTABLE, plan.kind());
        assertEquals(List.of(clientExe.toString(), "--launch-product=teamfighttactics", "--launch-patchline=live"), plan.command());

        // 4. Playtime tracks LoL cleanly without collision or double-counting TFT
        Library lib = new Library(dir.resolve("lib/library.properties"));
        for (Game g : withTft) lib.add(g);
        Playtime pt = new Playtime(lib);
        pt.tick(List.of(lolExe.toString()), 1_000_000_000L);
        pt.tick(List.of(lolExe.toString()), 6_000_000_000L);
        assertTrue(pt.sessions().containsKey("riot:league_of_legends"));
        assertFalse(pt.sessions().containsKey("riot:teamfighttactics"));
        assertEquals(5L, lib.get("riot:league_of_legends").seconds());
        assertEquals(0L, lib.get("riot:teamfighttactics").seconds());
    }

    @Test
    void steamGridDbKeyProtectedByDpapiStrippedFromBackupsAndMatchesFiveTargets() throws Exception {
        assertTrue(TitleNormalizer.isAcceptableMatch("League of Legends", "League of Legends"));
        assertTrue(TitleNormalizer.isAcceptableMatch("Teamfight Tactics", "Teamfight Tactics"));
        assertTrue(TitleNormalizer.isAcceptableMatch("2XKO", "Project L"));
        assertTrue(TitleNormalizer.isAcceptableMatch("Minecraft: Java Edition", "Minecraft"));
        assertFalse(TitleNormalizer.isAcceptableMatch("Minecraft: Java Edition", "Minecraft Dungeons"));
        assertTrue(TitleNormalizer.isAcceptableMatch("Roblox", "Roblox"));
        assertTrue(GridDb.isOfficialCdnUrl("https://cdn2.steamgriddb.com/thumb/abc.jpg"));
        assertTrue(GridDb.isOfficialCdnUrl("https://cdn.steamgriddb.com/grid/abc.png"));

        String secret = "sgdb-test-secret-key-98765";
        Path dataDir = Files.createDirectories(dir.resolve("dpapi"));
        Library lib = new Library(dataDir.resolve("library.properties"));
        lib.settingValue("gridDbKey", secret);
        lib.save();

        // Raw SQLite setting must NOT store plaintext key on Windows (protected with dpapi: prefix)
        if (Platform.isWindows()) {
            try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + lib.databaseFile().toAbsolutePath());
                 var st = c.createStatement();
                 var rs = st.executeQuery("SELECT value FROM setting WHERE name='gridDbKey'")) {
                assertTrue(rs.next());
                String stored = rs.getString(1);
                assertFalse(stored.contains(secret));
                assertTrue(stored.startsWith(Credential.PREFIX));
                assertEquals(secret, Credential.unlock(stored));
            }
        }

        // Backups must strip gridDbKey completely
        Path backupDb = dir.resolve("backup.db");
        lib.backup(backupDb);
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + backupDb.toAbsolutePath());
             var st = c.createStatement();
             var rs = st.executeQuery("SELECT count(*) FROM setting WHERE name='gridDbKey'")) {
            assertTrue(rs.next());
            assertEquals(0, rs.getInt(1));
        }

        // Diagnostics export must never expose the secret key
        Artwork art = new Artwork(dataDir);
        Playtime pt = new Playtime(lib);
        AppLogger logger = new AppLogger(dataDir);
        logger.info("SteamGridDB", "Using key " + secret);
        DiagnosticsService svc = new DiagnosticsService(lib, pt, art, logger, MainWindow.PLATFORMS);
        DiagnosticReport report = svc.snapshot(true, "ok");
        LocalizationService i18n = new LocalizationService(LanguagePreference.EN_US);
        String txt = report.toSanitizedText(i18n, List.of(secret));
        String json = report.toSanitizedJson(List.of(secret));
        assertFalse(txt.contains(secret));
        assertFalse(json.contains(secret));
        art.close();

        // Verify GridDb key sanitization, connection test edge cases, and verified catalog IDs
        assertEquals("0123456789abcdef0123456789abcdef",
                GridDb.cleanKey("  \"Bearer 0123456789abcdef0123456789abcdef\"  "));
        assertEquals(GridDb.ConnectionStatus.NOT_CONFIGURED, new GridDb("").testConnection().status());
        NetworkPolicy.offline(true);
        assertEquals(GridDb.ConnectionStatus.OFFLINE,
                new GridDb("0123456789abcdef0123456789abcdef").testConnection().status());
        NetworkPolicy.offline(false);

        var catalog = GridDb.loadVerifiedCatalog();
        assertEquals(1865L, catalog.get("riot:league_of_legends"));
        assertEquals(5461934L, catalog.get("riot:lion"));
        assertEquals(5248835L, catalog.get("xbox:minecraft_java"));
        assertEquals(35464L, catalog.get("roblox:player"));
    }
}
